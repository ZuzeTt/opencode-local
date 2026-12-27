package ai.opencode.feature.settings

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream

/**
 * Optional self-built compiler toolchains downloaded from the project's separate GitHub repository
 * (`ZuzeTt/opencode-local-toolchains`) into app-private storage. The APK keeps only the tiny
 * `libtool_loader.so`; packs are loaded in-process from these files (no exec of app storage).
 */
data class ToolCommand(
    val name: String,
    val binary: String,
    val type: String = "dynamic",
    val interpreter: String = "",
    val preloads: List<String> = emptyList(),
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
)

data class ToolchainPack(
    val id: String,
    val title: String,
    val description: String,
    val version: String,
    val url: String,
    val sha256: String,
    val size: Long,
    val license: String,
    val requires: List<String> = emptyList(),
    val commands: List<ToolCommand>,
    val raw: JsonObject,
    /** Archive format: "zip" (legacy) or "tar.zst". */
    val format: String = "zip",
)

data class ToolchainPackStatus(
    val pack: ToolchainPack,
    val installed: Boolean = false,
    val installedVersion: String? = null,
    val installedBytes: Long = 0L,
    val busy: Boolean = false,
    /** 0..1 while downloading; null while unpacking or idle. */
    val progress: Float? = null,
    val error: String? = null,
)

data class ToolchainState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val packs: List<ToolchainPackStatus> = emptyList(),
    val error: String? = null,
)

data class ToolchainStorageInfo(
    val freeBytes: Long,
    val totalBytes: Long,
    val packsBytes: Long,
    val downloadsBytes: Long,
    val cacheBytes: Long,
)

data class ToolchainVerifyResult(
    val id: String,
    val title: String,
    val ok: Boolean,
    val message: String? = null,
)

data class ToolchainVerifyReport(
    val checked: Int,
    val results: List<ToolchainVerifyResult>,
    val durationMs: Long,
) {
    val ok: Boolean get() = results.all { it.ok }
    val failures: List<ToolchainVerifyResult> get() = results.filter { !it.ok }
}

object ToolchainManager {
    const val MANIFEST_URL = "https://raw.githubusercontent.com/ZuzeTt/opencode-local-toolchains/main/manifest-v2.json"
    private const val USER_AGENT = "OpenCode-Local-Android"
    private const val MIN_PARALLEL_BYTES = 1L * 1024 * 1024
    private const val MIN_CHUNK_BYTES = 512L * 1024
    private const val MAX_PARALLEL_CHUNKS = 8

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val lock = Any()
    private val installScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ToolchainState())
    val state: StateFlow<ToolchainState> = _state.asStateFlow()
    private val jobsLock = Any()
    /** Single-flight install jobs per pack; dependents await the same job instead of failing. */
    private val jobs = HashMap<String, CompletableDeferred<Boolean>>()
    /** Packs the user explicitly tapped/MCP-requested get completion/error notifications. */
    private val explicitNotifications = mutableSetOf<String>()

    fun root(context: Context): File = File(context.filesDir, "toolchains")
    fun packsDir(context: Context): File = File(root(context), "packs")
    fun toolsDir(context: Context): File = File(root(context), "tools")
    private fun metadataDir(context: Context): File = File(root(context), "metadata")
    private fun downloadsDir(context: Context): File = File(root(context), "downloads")

    /** Env for the local server / shell / runtimes so `libtool_loader.so` can find installed packs. */
    fun env(context: Context): Pair<String, String> = "OC_TOOLCHAINS_DIR" to root(context).path

    /** True while any pack download/install job is running (keeps the foreground service alive). */
    fun hasActiveInstall(): Boolean = synchronized(jobsLock) { jobs.values.any { !it.isCompleted } }

    /** Installed pack lib dirs, appended to LD_LIBRARY_PATH so compiled binaries find libc++_shared. */
    fun libraryPath(context: Context): String =
        packsDir(context).listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") && File(it, "lib").isDirectory }
            ?.map { File(it, "lib").path }
            ?.sorted()
            ?.joinToString(":")
            .orEmpty()

    private fun cacheDirs(context: Context): List<File> {
        val home = File(context.filesDir, "local-opencode/home")
        return listOf(
            File(home, ".cache/pip"),
            File(home, ".cache/uv"),
            File(home, ".cargo/registry/cache"),
            File(home, ".cargo/git/checkouts"),
            File(home, "go/pkg/mod/cache/download"),
        )
    }

    private fun sizeOf(dir: File): Long = if (dir.isDirectory) dirSize(dir) else 0L

    fun storageInfo(context: Context): ToolchainStorageInfo {
        val stat = runCatching { StatFs(context.filesDir.path) }.getOrNull()
        val packs = sizeOf(packsDir(context))
        val total = stat?.totalBytes ?: 0L
        val free = stat?.availableBytes ?: 0L
        return ToolchainStorageInfo(
            freeBytes = free,
            totalBytes = total,
            packsBytes = packs.coerceAtLeast(0L),
            downloadsBytes = sizeOf(downloadsDir(context)),
            cacheBytes = cacheDirs(context).sumOf { sizeOf(it) },
        )
    }

    private fun Long?.orZero(): Long = this ?: 0L

    /** Deletes download archives, stale staging directories and pip/cargo/go caches; returns bytes freed. */
    suspend fun clearCaches(context: Context): Long = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        var freed = 0L
        fun removeContents(dir: File) {
            if (!dir.isDirectory) return
            dir.listFiles()?.forEach { child ->
                val size = sizeOf(child)
                if (child.deleteRecursively()) freed += size
            }
        }
        removeContents(downloadsDir(app))
        packsDir(app).listFiles()?.filter { it.isDirectory && it.name.startsWith(".") }?.forEach { child ->
            val size = sizeOf(child)
            if (child.deleteRecursively()) freed += size
        }
        cacheDirs(app).forEach { removeContents(it) }
        freed
    }

    suspend fun loadManifest(context: Context) = withContext(Dispatchers.IO) {
        _state.update { it.copy(loading = true, error = null) }
        try {
            val text = httpGetText(MANIFEST_URL)
            val root = json.parseToJsonElement(text).jsonObject
            val packs = root["packs"]?.jsonArray?.mapNotNull { element ->
                runCatching { parsePack(element.jsonObject) }.getOrNull()
            }.orEmpty()
            val statuses = packs.map { pack ->
                val meta = readMetadata(context, pack.id)
                val dir = File(packsDir(context), pack.id)
                val installed = meta != null && dir.isDirectory
                ToolchainPackStatus(
                    pack = pack,
                    installed = installed,
                    installedVersion = if (installed) meta?.version else null,
                    installedBytes = if (installed) dirSize(dir) else 0L,
                )
            }
            _state.value = ToolchainState(loading = false, loaded = true, packs = statuses, error = null)
        } catch (error: Exception) {
            _state.update {
                it.copy(loading = false, loaded = true, error = error.message ?: error.javaClass.simpleName)
            }
        }
    }

    suspend fun install(context: Context, pack: ToolchainPack) = withContext(Dispatchers.IO) {
        ensureInstall(context.applicationContext, pack.id).await()
        Unit
    }

    /** Starts a background install (used by the UI and MCP bridge); progress is in [state]. */
    fun installAsync(context: Context, pack: ToolchainPack) {
        val appContext = context.applicationContext
        synchronized(jobsLock) { explicitNotifications.add(pack.id) }
        ensureInstall(appContext, pack.id)
    }

    /**
     * Starts updates for every installed pack whose manifest version differs from its installed
     * version. Dependencies are handled by [ensureInstall]; returns the number of packs queued.
     */
    fun updateAllAsync(context: Context): Int {
        val appContext = context.applicationContext
        val outdated = _state.value.packs.filter { status ->
            status.installed && status.installedVersion != status.pack.version && !status.busy
        }
        val started = outdated.count { status ->
            val before = synchronized(jobsLock) { jobs[status.pack.id] }
            if (before != null && !before.isCompleted) false else {
                synchronized(jobsLock) { explicitNotifications.add(status.pack.id) }
                ensureInstall(appContext, status.pack.id)
                true
            }
        }
        return started
    }

    /** Number of installed packs that have a newer manifest version (for the Update all button). */
    fun updateCount(): Int = _state.value.packs.count { it.installed && it.installedVersion != it.pack.version }

    /**
     * Validates every installed pack: metadata, command binaries/preloads, wrapper links and a fast
     * smoke command through the installed wrapper. Runs sequentially off the main thread.
     */
    suspend fun verifyAll(context: Context): ToolchainVerifyReport = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val app = context.applicationContext
        if (!_state.value.loaded) loadManifest(app)
        val results = ArrayList<ToolchainVerifyResult>()
        val installed = _state.value.packs.filter { it.installed }
        for (status in installed) {
            val id = status.pack.id
            val title = status.pack.title
            try {
                val meta = readMetadata(app, id) ?: throw IllegalStateException("Metadata for $id is missing")
                val dir = File(packsDir(app), id)
                if (!dir.isDirectory) throw IllegalStateException("Pack directory for $id is missing")
                validatePackFiles(app, meta, dir)
                val bin = File(app.filesDir, "local-opencode/bin")
                for (cmd in meta.commands) {
                    val link = File(bin, cmd.name)
                    if (!link.exists()) throw IllegalStateException("Command '${cmd.name}' is not linked in PATH")
                }
                val smoke = smokeTest(app, meta)
                if (smoke != null) throw IllegalStateException(smoke)
                results.add(ToolchainVerifyResult(id, title, true))
            } catch (error: Exception) {
                results.add(ToolchainVerifyResult(id, title, false, error.message ?: error.javaClass.simpleName))
            }
        }
        ToolchainVerifyReport(results.size, results, System.currentTimeMillis() - started)
    }

    private fun ensureInstall(context: Context, packId: String): CompletableDeferred<Boolean> {
        synchronized(jobsLock) { jobs[packId]?.let { return it } }
        val packs = _state.value.packs.associate { it.pack.id to it.pack }
        try {
            dependencyOrder(packs, packId)
        } catch (error: Exception) {
            val message = error.message ?: error.javaClass.simpleName
            updatePack(packId) { it.copy(busy = false, progress = null, error = message) }
            val explicit = synchronized(jobsLock) { explicitNotifications.remove(packId) }
            val failedPack = packs[packId]
            if (explicit && failedPack != null) ToolchainNotifier.failed(context, failedPack, message)
            return CompletableDeferred(false)
        }
        val job = CompletableDeferred<Boolean>()
        synchronized(jobsLock) {
            jobs[packId]?.let { return it }
            jobs[packId] = job
        }
        val pack = packs.getValue(packId)
        val current = _state.value.packs.firstOrNull { it.pack.id == packId }
        val installedCurrent = current?.installed == true && current.installedVersion == pack.version
        updatePack(packId) {
            if (installedCurrent) it.copy(error = null)
            else it.copy(busy = true, error = null, progress = null)
        }
        installScope.launch {
            var ok = false
            var failure: String? = null
            var staging: File? = null
            var committed = false
            try {
                // Start dependency jobs first: their downloads and this pack's download run in
                // parallel. Each pack unpacks into its own staging directory and only commits
                // its metadata/pack directory after all of its dependencies succeeded.
                val depJobs = pack.requires.map { req -> ensureInstall(context, req) }
                staging = preparePack(context, pack, installedCurrent)
                val depResults = depJobs.map { it.await() }
                val failedIndex = depResults.indexOfFirst { !it }
                if (failedIndex >= 0) {
                    val depId = pack.requires[failedIndex]
                    val dep = _state.value.packs.firstOrNull { it.pack.id == depId }
                    val detail = dep?.error?.let { ": $it" }.orEmpty()
                    throw IllegalStateException("Could not install required pack ${dep?.pack?.title ?: depId}$detail")
                }
                commitPack(context, pack, staging, installedCurrent)
                committed = true
                ok = true
            } catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
                updatePack(packId) {
                    it.copy(busy = false, progress = null, error = failure)
                }
            } finally {
                if (!committed) staging?.deleteRecursively()
                val explicit = synchronized(jobsLock) {
                    if (jobs[packId] === job) jobs.remove(packId)
                    explicitNotifications.remove(packId)
                }
                job.complete(ok)
                if (ok) {
                    if (explicit) ToolchainNotifier.installed(context, pack)
                    else ToolchainNotifier.cancel(context, pack.id)
                } else {
                    if (explicit) ToolchainNotifier.failed(context, pack, failure ?: "Installation failed")
                    else ToolchainNotifier.cancel(context, pack.id)
                }
            }
        }
        return job
    }

    /** Validates the manifest graph (unknown ids/cycles) and returns dependencies-first order. */
    private fun dependencyOrder(packs: Map<String, ToolchainPack>, rootId: String): List<String> {
        val result = ArrayList<String>()
        val visiting = LinkedHashSet<String>()
        val done = HashSet<String>()
        fun visit(id: String) {
            if (id in done) return
            if (!visiting.add(id)) {
                throw IllegalStateException("Dependency cycle: ${(visiting + id).joinToString(" -> ")}")
            }
            val pack = packs[id] ?: throw IllegalStateException("Unknown required pack: $id")
            for (req in pack.requires) visit(req)
            visiting.remove(id)
            done.add(id)
            result.add(id)
        }
        visit(rootId)
        return result
    }

    /** Downloads (resumable) and unpacks a pack into its private staging directory. */
    private suspend fun preparePack(context: Context, pack: ToolchainPack, alreadyInstalled: Boolean): File? {
        if (alreadyInstalled) return null
        val stat = runCatching { StatFs(context.filesDir.path) }.getOrNull()
        val needed = pack.size * 2 + 32L * 1024 * 1024
        if (stat != null && stat.availableBytes < needed) {
            throw IllegalStateException(
                "Not enough free space for ${pack.title}: need about ${formatSize(needed)}, " +
                    "${formatSize(stat.availableBytes)} available",
            )
        }
        val root = root(context)
        val downloads = downloadsDir(context).apply { mkdirs() }
        val zipFile = File(downloads, "${pack.id}-${pack.version}.zip")
        if (!zipFile.isFile || sha256(zipFile) != pack.sha256) {
            val part = File(downloads, "${pack.id}-${pack.version}.zip.part")
            updatePack(pack.id) { it.copy(progress = 0f) }
            ToolchainNotifier.downloading(context, pack, 0f)
            download(pack.url, part) { fraction ->
                updatePack(pack.id) { it.copy(progress = fraction) }
                ToolchainNotifier.downloading(context, pack, fraction)
            }
            if (sha256(part) != pack.sha256) {
                part.delete()
                throw IllegalStateException("SHA-256 mismatch for ${pack.id}")
            }
            if (zipFile.exists()) zipFile.delete()
            if (!part.renameTo(zipFile)) {
                part.copyTo(zipFile, overwrite = true)
                part.delete()
            }
        }
        updatePack(pack.id) { it.copy(progress = null) }
        ToolchainNotifier.installing(context, pack)
        val packs = packsDir(context).apply { mkdirs() }
        val staging = File(packs, ".${pack.id}.tmp")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            when (pack.format.lowercase(Locale.US)) {
                "zip" -> unzip(zipFile, staging)
                "tar.zst", "tarzst", "zst" -> TarZst.extract(zipFile.absolutePath, staging.absolutePath)
                else -> throw IllegalStateException("Unsupported archive format for ${pack.id}: ${pack.format}")
            }
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
        return staging
    }

    /** Commits a prepared staging directory, metadata and symlinks after dependencies succeeded. */
    private fun commitPack(context: Context, pack: ToolchainPack, staging: File?, alreadyInstalled: Boolean) {
        val root = root(context)
        val packsDir = packsDir(context)
        val dest = File(packsDir, pack.id)
        val backup = File(packsDir, ".${pack.id}.old")
        val metaFile = File(metadataDir(context), "${pack.id}.json")
        val oldMeta = if (metaFile.isFile) runCatching { metaFile.readText() }.getOrNull() else null
        var movedOld = false
        if (!alreadyInstalled) {
            val prepared = staging ?: throw IllegalStateException("Missing staging directory for ${pack.id}")
            backup.deleteRecursively()
            if (dest.exists()) {
                if (!dest.renameTo(backup)) {
                    dest.copyRecursively(backup, overwrite = true)
                    dest.deleteRecursively()
                }
                movedOld = backup.exists()
            }
            if (!prepared.renameTo(dest)) {
                prepared.copyRecursively(dest, overwrite = true)
                prepared.deleteRecursively()
            }
            relocatePlaceholders(dest, root, File(root.parentFile, "local-opencode/bin"))
        }
        try {
            validatePackFiles(context, pack, dest)
            metadataDir(context).apply { mkdirs() }
            metaFile.writeText(pack.raw.toString())
            refreshLinks(context)
            smokeTest(context, pack)?.let { throw IllegalStateException(it) }
        } catch (error: Exception) {
            if (!alreadyInstalled) {
                dest.deleteRecursively()
                if (movedOld && backup.exists()) backup.renameTo(dest)
                if (oldMeta != null) runCatching { metaFile.writeText(oldMeta) } else metaFile.delete()
                refreshLinks(context)
            } else if (oldMeta == null) {
                metaFile.delete()
            }
            throw error
        }
        if (movedOld) backup.deleteRecursively()
        cleanupDownloads(context, pack.id)
        val bytes = dirSize(dest)
        updatePack(pack.id) {
            it.copy(
                installed = true,
                installedVersion = pack.version,
                installedBytes = bytes,
                busy = false,
                progress = null,
                error = null,
            )
        }
    }

    private fun expandPath(value: String, packDir: File, root: File): String {
        val binDir = File(root.parentFile, "local-opencode/bin")
        val expanded = value
            .replace("@ROOT@", root.absolutePath)
            .replace("@PACK@", packDir.absolutePath)
            .replace("@BIN@", binDir.absolutePath)
        return if (expanded.startsWith("/")) expanded else File(packDir, expanded).absolutePath
    }

    private fun validatePackFiles(context: Context, pack: ToolchainPack, packDir: File) {
        val root = root(context)
        for (cmd in pack.commands) {
            val binary = File(expandPath(cmd.binary, packDir, root))
            if (!binary.isFile) throw IllegalStateException("Pack ${pack.id} is missing command '${cmd.name}' (${cmd.binary})")
            for (preload in cmd.preloads) {
                val file = File(expandPath(preload, packDir, root))
                if (!file.isFile) throw IllegalStateException("Pack ${pack.id} is missing preload '${preload}' for '${cmd.name}'")
            }
        }
    }

    private fun smokeEnvironment(context: Context): Map<String, String> {
        val base = File(context.filesDir, "local-opencode")
        val home = File(base, "home").apply { mkdirs() }
        val tmp = File(base, "tmp").apply { mkdirs() }
        val bin = File(base, "bin").apply { mkdirs() }
        val native = File(context.applicationInfo.nativeLibraryDir)
        val root = root(context)
        val libs = listOf(native.path, File(base, "ul-libs").path, libraryPath(context))
            .filter { it.isNotBlank() }
            .joinToString(":")
        val path = listOf(bin.path, File(base, "python/bin").path, native.path, "/system/bin", "/system/xbin", "/vendor/bin", "/product/bin", "/apex/com.android.runtime/bin").joinToString(":")
        val bash = File(bin, "bash")
        val env = linkedMapOf(
            "HOME" to home.path,
            "TMPDIR" to tmp.path,
            "OPENCODE_BIN" to bin.path,
            "OC_TOOLCHAINS_DIR" to root.path,
            "PATH" to path,
            "LD_LIBRARY_PATH" to libs,
            "SHELL" to if (bash.isFile) bash.path else "/system/bin/sh",
            "LANG" to "C.UTF-8",
            "LC_ALL" to "C.UTF-8",
            "TERM" to "dumb",
            "NO_COLOR" to "1",
        )
        val preload = File(native, "liboc_exec_shim.so")
        if (preload.isFile) env["LD_PRELOAD"] = preload.path
        return env
    }

    private val smokeCommands = mapOf(
        "clang" to listOf("clang", "--version"),
        "gcc" to listOf("gcc", "--version"),
        "rust" to listOf("rustc", "--version"),
        "rust-tools" to listOf("rustfmt", "--version"),
        "build-tools" to listOf("cmake", "--version"),
        "go-tools" to listOf("go", "version"),
        "media-tools" to listOf("ffmpeg", "-version"),
        "doc-tools" to listOf("pandoc", "--version"),
        "shell-tools" to listOf("shellcheck", "--version"),
        "nodejs" to listOf("node", "--version"),
    )

    /** Runs a fast `--version` command through the installed wrapper; returns an error message or null. */
    private fun smokeTest(context: Context, pack: ToolchainPack): String? {
        val args = smokeCommands[pack.id] ?: return null
        val bin = File(context.filesDir, "local-opencode/bin")
        val executable = File(bin, args[0])
        if (!executable.exists()) return "Smoke test failed for ${pack.id}: command '${args[0]}' was not linked"
        return try {
            val process = ProcessBuilder(listOf(executable.absolutePath) + args.drop(1))
                .directory(context.filesDir)
                .apply {
                    environment().clear()
                    environment().putAll(smokeEnvironment(context))
                }
                .redirectErrorStream(true)
                .start()
            val output = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { input ->
                        val buf = CharArray(2048)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (output.length < 2048) output.append(buf, 0, n)
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(1000)
                return "Smoke test timed out for ${pack.id}: ${args.joinToString(" ")}"
            }
            reader.join(2000)
            val code = process.exitValue()
            if (code != 0) {
                "Smoke test failed for ${pack.id} (${args.joinToString(" ")} exited $code): " +
                    output.toString().trim().take(300)
            } else null
        } catch (error: Exception) {
            "Smoke test failed for ${pack.id} (${args.joinToString(" ")}): ${error.message ?: error.javaClass.simpleName}"
        }
    }

    /**
     * Removes a pack and, recursively, every installed pack that depends on it. Dependents are
     * deleted first so the dependency graph never keeps an installed pack whose requirement is gone.
     */
    suspend fun remove(context: Context, packId: String) = withContext(Dispatchers.IO) {
        val state = _state.value
        val toRemove = LinkedHashSet<String>()
        toRemove.add(packId)
        val queue = ArrayDeque<String>()
        queue.add(packId)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            for (status in state.packs) {
                if (status.installed && status.pack.requires.contains(id) && toRemove.add(status.pack.id)) {
                    queue.add(status.pack.id)
                }
            }
        }
        val active = synchronized(jobsLock) {
            toRemove.any { id -> jobs[id]?.let { !it.isCompleted } == true }
        }
        if (active) {
            updatePack(packId) { it.copy(error = "Cannot remove while installation is in progress") }
            return@withContext
        }
        val order = toRemove.toList().reversed()
        for (id in order) {
            updatePack(id) { it.copy(busy = true, error = null, progress = null) }
        }
        try {
            for (id in order) {
                File(packsDir(context), id).deleteRecursively()
                File(metadataDir(context), "$id.json").delete()
                cleanupDownloads(context, id)
                ToolchainNotifier.cancel(context, id)
                updatePack(id) {
                    it.copy(
                        installed = false,
                        installedVersion = null,
                        installedBytes = 0L,
                        busy = false,
                        progress = null,
                        error = null,
                    )
                }
            }
            refreshLinks(context)
        } catch (error: Exception) {
            val message = error.message ?: error.javaClass.simpleName
            for (id in order) {
                updatePack(id) { if (it.busy) it.copy(busy = false, error = message) else it }
            }
        }
    }

    /** Removes cached zip/part downloads for a pack after a successful install or removal. */
    private fun cleanupDownloads(context: Context, packId: String) {
        runCatching {
            downloadsDir(context).listFiles()?.forEach { file ->
                when {
                    file.isDirectory && file.name.startsWith("$packId-") && file.name.endsWith(".part.chunks") ->
                        file.deleteRecursively()
                    file.isFile && file.name.startsWith("$packId-") &&
                        (file.name.endsWith(".zip") || file.name.endsWith(".part")) -> file.delete()
                }
            }
        }
    }

    /** Rewrites tool configs and wrapper symlinks from installed pack metadata. */
    fun refreshLinks(context: Context) {
        synchronized(lock) {
            val root = root(context)
            val tools = toolsDir(context).apply { mkdirs() }
            val bin = File(context.filesDir, "local-opencode/bin").apply { mkdirs() }
            val loader = File(context.applicationInfo.nativeLibraryDir, "libtool_loader.so")
            val wanted = LinkedHashMap<String, String>()
            val metaDir = metadataDir(context)
            metaDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }?.sortedBy { it.name }?.forEach { file ->
                val pack = runCatching { parsePack(json.parseToJsonElement(file.readText()).jsonObject) }.getOrNull() ?: return@forEach
                val packDir = File(packsDir(context), pack.id)
                if (!packDir.isDirectory) return@forEach
                for (cmd in pack.commands) wanted[cmd.name] = configText(root, packDir, cmd)
            }
            tools.listFiles()?.forEach { if (it.isFile && it.name.endsWith(".conf")) it.delete() }
            for ((name, content) in wanted) File(tools, "$name.conf").writeText(content)
            bin.listFiles()?.forEach { file ->
                if (Files.isSymbolicLink(file.toPath())) {
                    val target = runCatching { Files.readSymbolicLink(file.toPath()).toString() }.getOrNull().orEmpty()
                    if (target.endsWith("libtool_loader.so")) file.delete()
                }
            }
            if (loader.isFile) {
                for (name in wanted.keys) {
                    val link = File(bin, name)
                    if (link.exists() && !Files.isSymbolicLink(link.toPath())) continue
                    runCatching {
                        Files.deleteIfExists(link.toPath())
                        Files.createSymbolicLink(link.toPath(), loader.toPath())
                    }
                }
            }
            // Expose pack C++ runtime libraries in local-opencode/ul-libs (already first in
            // LD_LIBRARY_PATH for the server and shell), so binaries compiled by clang++ run
            // without a server restart.
            val ulLibs = File(context.filesDir, "local-opencode/ul-libs").apply { mkdirs() }
            ulLibs.listFiles()?.forEach { file ->
                if (Files.isSymbolicLink(file.toPath())) {
                    val target = runCatching { Files.readSymbolicLink(file.toPath()).toString() }.getOrNull().orEmpty()
                    if (target.contains("/toolchains/packs/")) file.delete()
                }
            }
            for (dir in packsDir(context).listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()) {
                val libDir = File(dir, "lib")
                libDir.listFiles()?.filter { it.isFile && it.name.startsWith("libc++") && it.name.endsWith(".so") }?.forEach { lib ->
                    val link = File(ulLibs, lib.name)
                    runCatching {
                        Files.deleteIfExists(link.toPath())
                        Files.createSymbolicLink(link.toPath(), lib.toPath())
                    }
                }
            }
        }
    }

    /** Expands @PACK@/@ROOT@/@BIN@ inside small text files of a freshly unpacked pack. */
    private fun relocatePlaceholders(packDir: File, rootDir: File, binDir: File) {
        val replacements = listOf(
            "@PACK@" to packDir.absolutePath,
            "@ROOT@" to rootDir.absolutePath,
            "@BIN@" to binDir.absolutePath,
        )
        packDir.walkTopDown().forEach { file ->
            if (!file.isFile || Files.isSymbolicLink(file.toPath())) return@forEach
            val size = file.length()
            if (size <= 0 || size > 4 * 1024 * 1024) return@forEach
            val raw = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
            if (raw.size >= 4 && raw[0] == 0x7f.toByte() && raw[1] == 'E'.code.toByte() &&
                raw[2] == 'L'.code.toByte() && raw[3] == 'F'.code.toByte()) return@forEach
            var text = String(raw, Charsets.ISO_8859_1)
            var changed = false
            for ((key, value) in replacements) {
                if (text.contains(key)) {
                    text = text.replace(key, value)
                    changed = true
                }
            }
            if (changed) runCatching { file.writeBytes(text.toByteArray(Charsets.ISO_8859_1)) }
        }
    }

    private fun configText(rootDir: File, packDir: File, cmd: ToolCommand): String {
        val binDir = File(rootDir.parentFile, "local-opencode/bin")
        fun expand(value: String): String = value
            .replace("@ROOT@", rootDir.absolutePath)
            .replace("@PACK@", packDir.absolutePath)
            .replace("@BIN@", binDir.absolutePath)
        fun abs(value: String): String {
            val expanded = expand(value)
            return if (expanded.startsWith("/")) expanded else File(packDir, expanded).absolutePath
        }
        return buildString {
            appendLine("binary=${abs(cmd.binary)}")
            appendLine("type=${cmd.type}")
            if (cmd.interpreter.isNotEmpty()) appendLine("interpreter=${expand(cmd.interpreter)}")
            for (preload in cmd.preloads) appendLine("preload=${abs(preload)}")
            for (arg in cmd.args) appendLine("arg=${expand(arg)}")
            for ((key, value) in cmd.env) appendLine("env=$key=${expand(value)}")
        }
    }

    private fun updatePack(id: String, transform: (ToolchainPackStatus) -> ToolchainPackStatus) {
        _state.update { state ->
            state.copy(packs = state.packs.map { if (it.pack.id == id) transform(it) else it })
        }
    }

    private fun parsePack(obj: JsonObject): ToolchainPack {
        fun str(key: String): String = (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun list(key: String): List<String> = (obj[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val commands = (obj["commands"] as? JsonArray)?.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            fun os(key: String): String = (o[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            fun ol(key: String): List<String> = (o[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val env = (o["env"] as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
            val name = os("name")
            val binary = os("binary")
            if (name.isEmpty() || binary.isEmpty()) null
            else ToolCommand(
                name = name,
                binary = binary,
                type = os("type").ifEmpty { "dynamic" },
                interpreter = os("interpreter"),
                preloads = ol("preloads"),
                args = ol("args"),
                env = env,
            )
        }.orEmpty()
        return ToolchainPack(
            id = str("id"),
            title = str("title"),
            description = str("description"),
            version = str("version"),
            url = str("url"),
            sha256 = str("sha256"),
            size = str("size").toLongOrNull() ?: 0L,
            license = str("license"),
            requires = list("requires"),
            commands = commands,
            raw = obj,
            format = str("format").ifEmpty { "zip" },
        )
    }

    private fun readMetadata(context: Context, id: String): ToolchainPack? {
        val file = File(metadataDir(context), "$id.json")
        if (!file.isFile) return null
        return runCatching { parsePack(json.parseToJsonElement(file.readText()).jsonObject) }.getOrNull()
    }

    private fun httpGetText(url: String): String {
        val connection = openFollowing(url, null, "application/json")
        try {
            if (connection.responseCode != 200) throw IllegalStateException("HTTP ${connection.responseCode} for manifest")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun openFollowing(
        url: String,
        rangeStart: Long?,
        accept: String? = null,
        rangeEnd: Long? = null,
    ): HttpURLConnection {
        var current = URL(url)
        repeat(6) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Cache-Control", "no-cache")
                if (accept != null) setRequestProperty("Accept", accept)
                if (rangeStart != null) {
                    when {
                        rangeEnd != null -> setRequestProperty("Range", "bytes=$rangeStart-$rangeEnd")
                        rangeStart > 0 -> setRequestProperty("Range", "bytes=$rangeStart-")
                    }
                }
                connect()
            }
            val code = connection.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location") ?: throw IllegalStateException("Redirect without Location")
                connection.disconnect()
                current = URL(current, location)
                return@repeat
            }
            return connection
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun probeSize(url: String): Long? {
        val connection = openFollowing(url, 0L, rangeEnd = 0L)
        return try {
            when (connection.responseCode) {
                206 -> {
                    val range = connection.getHeaderField("Content-Range").orEmpty()
                    Regex("/(\\d+)$").find(range)?.groupValues?.get(1)?.toLongOrNull()
                }
                200 -> connection.contentLengthLong.takeIf { it > 0 }
                else -> null
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Downloads [url] to [target]. Large files are fetched with several parallel HTTP Range
     * connections (GitHub's release CDN throttles a single connection heavily); each chunk is
     * resumable and the final file is assembled only after every chunk verified its length.
     * Small or already partially downloaded legacy `.part` files use single-stream resume.
     */
    private fun download(url: String, target: File, onProgress: (Float) -> Unit) {
        target.parentFile?.mkdirs()
        val legacyPartial = target.isFile && target.length() > 0
        val total = if (legacyPartial) null else probeSize(url)
        if (total != null && total >= MIN_PARALLEL_BYTES) {
            try {
                downloadParallel(url, target, total, onProgress)
                return
            } catch (error: Exception) {
                // Fall back to one stream only when parallel ranges are not supported at all.
                if (error.message?.contains("HTTP 200") != true) throw error
            }
        }
        downloadSequential(url, target, onProgress)
    }

    private fun downloadParallel(url: String, target: File, total: Long, onProgress: (Float) -> Unit) {
        val chunkCount = minOf(MAX_PARALLEL_CHUNKS, maxOf(2, ((total + MIN_CHUNK_BYTES - 1) / MIN_CHUNK_BYTES).toInt()))
        val chunkSize = (total + chunkCount - 1) / chunkCount
        val chunkDir = File(target.parentFile, target.name + ".chunks")
        chunkDir.mkdirs()
        // Drop chunks from a different layout (for example if the manifest size changed).
        chunkDir.listFiles()?.forEach { file ->
            val index = file.name.toIntOrNull()
            if (index == null || index >= chunkCount) file.deleteRecursively()
        }
        val aggregate = AtomicLong(0L)
        val progressLock = Any()
        var lastNotify = 0L
        fun record(added: Long) {
            val done = aggregate.addAndGet(added)
            val now = System.currentTimeMillis()
            var emit = false
            synchronized(progressLock) {
                if (now - lastNotify >= 120 || done >= total) {
                    lastNotify = now
                    emit = true
                }
            }
            if (emit) onProgress((done.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f))
        }
        val existingByChunk = LongArray(chunkCount) { index ->
            val file = File(chunkDir, index.toString())
            val expected = minOf(chunkSize, total - index.toLong() * chunkSize)
            if (file.isFile) {
                val len = file.length()
                if (len > expected) { file.delete(); 0L } else len
            } else 0L
        }
        aggregate.addAndGet(existingByChunk.sum())
        onProgress((aggregate.get().toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f))

        val executor = Executors.newFixedThreadPool(chunkCount)
        try {
            val tasks = (0 until chunkCount).map { index ->
                Callable<Void> {
                    val start = index.toLong() * chunkSize
                    val expected = minOf(chunkSize, total - start)
                    val have = existingByChunk[index]
                    if (have >= expected) return@Callable null
                    val file = File(chunkDir, index.toString())
                    val connection = openFollowing(url, start + have, null, start + expected - 1)
                    try {
                        val code = connection.responseCode
                        if (code != 206) throw IllegalStateException("HTTP $code for range download")
                        var left = expected - have
                        BufferedInputStream(connection.inputStream).use { input ->
                            FileOutputStream(file, true).use { output ->
                                val buffer = ByteArray(128 * 1024)
                                while (left > 0) {
                                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    left -= read
                                    record(read.toLong())
                                }
                            }
                        }
                        if (left != 0L) throw IllegalStateException("Connection closed early while downloading chunk $index")
                    } finally {
                        connection.disconnect()
                    }
                    if (file.length() != expected) throw IllegalStateException("Chunk $index has wrong size: ${file.length()} != $expected")
                    null
                }
            }
            val futures = executor.invokeAll(tasks)
            for (future in futures) future.get()
        } finally {
            executor.shutdownNow()
        }
        FileOutputStream(target, false).use { output ->
            val buffer = ByteArray(256 * 1024)
            for (index in 0 until chunkCount) {
                FileInputStream(File(chunkDir, index.toString())).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
        chunkDir.deleteRecursively()
        if (target.length() != total) throw IllegalStateException("Downloaded size ${target.length()} does not match expected $total")
        onProgress(1f)
    }

    private fun downloadSequential(url: String, target: File, onProgress: (Float) -> Unit) {
        var existing = if (target.isFile) target.length() else 0L
        val connection = openFollowing(url, existing.takeIf { it > 0 })
        try {
            val code = connection.responseCode
            if (code !in listOf(200, 206)) throw IllegalStateException("HTTP $code while downloading")
            val append = code == 206 && existing > 0
            if (!append) {
                if (target.exists()) target.delete()
                existing = 0L
            }
            val contentLength = connection.contentLengthLong.takeIf { it > 0 } ?: 0L
            val total = if (contentLength > 0) existing + contentLength else 0L
            var written = existing
            var lastPercent = -1
            var lastUpdate = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(target, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0) {
                            val percent = ((written * 100L) / total).toInt().coerceIn(0, 100)
                            val now = System.currentTimeMillis()
                            if (percent != lastPercent && now - lastUpdate >= 120) {
                                lastPercent = percent
                                lastUpdate = now
                                onProgress(percent / 100f)
                            }
                        }
                    }
                }
            }
            onProgress(1f)
        } finally {
            connection.disconnect()
        }
    }

    private fun unzip(zip: File, destination: File) {
        val root = destination.canonicalFile
        ZipInputStream(BufferedInputStream(FileInputStream(zip))).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val target = File(destination, entry.name).canonicalFile
                val rootPath = root.path + File.separator
                if (target != root && !target.path.startsWith(rootPath)) {
                    throw IllegalStateException("Unsafe path in toolchain archive: ${entry.name}")
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                input.closeEntry()
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Human-readable byte size for the Settings row. */
    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 MB"
        if (bytes < 1024) return "$bytes B"
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1000) String.format(Locale.US, "%.2f GB", mb / 1024.0) else String.format(Locale.US, "%.1f MB", mb)
    }
}
