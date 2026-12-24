package ai.opencode.feature.settings

import android.content.Context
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

object ToolchainManager {
    const val MANIFEST_URL = "https://raw.githubusercontent.com/ZuzeTt/opencode-local-toolchains/main/manifest.json"
    private const val USER_AGENT = "OpenCode-Local-Android"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val lock = Any()
    private val installScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ToolchainState())
    val state: StateFlow<ToolchainState> = _state.asStateFlow()

    fun root(context: Context): File = File(context.filesDir, "toolchains")
    fun packsDir(context: Context): File = File(root(context), "packs")
    fun toolsDir(context: Context): File = File(root(context), "tools")
    private fun metadataDir(context: Context): File = File(root(context), "metadata")
    private fun downloadsDir(context: Context): File = File(root(context), "downloads")

    /** Env for the local server / shell / runtimes so `libtool_loader.so` can find installed packs. */
    fun env(context: Context): Pair<String, String> = "OC_TOOLCHAINS_DIR" to root(context).path

    /** Installed pack lib dirs, appended to LD_LIBRARY_PATH so compiled binaries find libc++_shared. */
    fun libraryPath(context: Context): String =
        packsDir(context).listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") && File(it, "lib").isDirectory }
            ?.map { File(it, "lib").path }
            ?.sorted()
            ?.joinToString(":")
            .orEmpty()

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
        installWithDependencies(context, pack, mutableSetOf())
    }

    /** Starts a background install (used by the MCP toolchain bridge); progress is in [state]. */
    fun installAsync(context: Context, pack: ToolchainPack) {
        val current = _state.value.packs.firstOrNull { it.pack.id == pack.id }
        if (current?.busy == true) return
        updatePack(pack.id) { it.copy(busy = true, error = null, progress = null) }
        val appContext = context.applicationContext
        installScope.launch {
            installWithDependencies(appContext, pack, mutableSetOf(), alreadyMarkedBusy = true)
        }
    }

    private suspend fun installWithDependencies(
        context: Context,
        pack: ToolchainPack,
        chain: MutableSet<String>,
        alreadyMarkedBusy: Boolean = false,
    ) {
        if (!chain.add(pack.id)) {
            if (alreadyMarkedBusy) updatePack(pack.id) { it.copy(busy = false, error = "Dependency cycle") }
            throw IllegalStateException("Dependency cycle: ${chain.joinToString(" -> ")} -> ${pack.id}")
        }
        val current = _state.value.packs.firstOrNull { it.pack.id == pack.id }
        if (current?.busy == true && !alreadyMarkedBusy) return
        if (!alreadyMarkedBusy) updatePack(pack.id) { it.copy(busy = true, error = null, progress = null) }
        try {
            // Missing prerequisites (e.g. Clang for Rust) are downloaded and installed automatically.
            for (req in pack.requires) {
                val dep = _state.value.packs.firstOrNull { it.pack.id == req }
                    ?: throw IllegalStateException("Unknown required pack: $req")
                if (!dep.installed || dep.installedVersion != dep.pack.version) {
                    installWithDependencies(context, dep.pack, chain)
                    val after = _state.value.packs.firstOrNull { it.pack.id == req }
                    if (after?.installed != true || after.installedVersion != dep.pack.version) {
                        val detail = after?.error?.let { ": $it" }.orEmpty()
                        throw IllegalStateException("Could not install required pack ${dep.pack.title}$detail")
                    }
                }
            }
            updatePack(pack.id) { it.copy(progress = 0f) }
            val root = root(context)
            val downloads = downloadsDir(context).apply { mkdirs() }
            val zipFile = File(downloads, "${pack.id}-${pack.version}.zip")
            if (!zipFile.isFile || sha256(zipFile) != pack.sha256) {
                val part = File(downloads, "${pack.id}-${pack.version}.zip.part")
                download(pack.url, part) { fraction ->
                    updatePack(pack.id) { it.copy(progress = fraction) }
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
            val packs = packsDir(context).apply { mkdirs() }
            val staging = File(packs, ".${pack.id}.tmp")
            val dest = File(packs, pack.id)
            staging.deleteRecursively()
            staging.mkdirs()
            try {
                unzip(zipFile, staging)
                if (dest.exists()) dest.deleteRecursively()
                if (!staging.renameTo(dest)) {
                    staging.copyRecursively(dest, overwrite = true)
                    staging.deleteRecursively()
                }
                relocatePlaceholders(dest, root, File(root.parentFile, "local-opencode/bin"))
            } catch (error: Exception) {
                staging.deleteRecursively()
                throw error
            }
            metadataDir(context).apply { mkdirs() }
            File(metadataDir(context), "${pack.id}.json").writeText(pack.raw.toString())
            refreshLinks(context)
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
        } catch (error: Exception) {
            updatePack(pack.id) {
                it.copy(busy = false, progress = null, error = error.message ?: error.javaClass.simpleName)
            }
        } finally {
            chain.remove(pack.id)
        }
    }

    suspend fun remove(context: Context, packId: String) = withContext(Dispatchers.IO) {
        val dependent = _state.value.packs.firstOrNull { status ->
            status.installed && status.pack.requires.contains(packId)
        }
        if (dependent != null) {
            updatePack(packId) { it.copy(error = "Required by installed pack: ${dependent.pack.id}") }
            return@withContext
        }
        updatePack(packId) { it.copy(busy = true, error = null, progress = null) }
        try {
            File(packsDir(context), packId).deleteRecursively()
            File(metadataDir(context), "$packId.json").delete()
            cleanupDownloads(context, packId)
            refreshLinks(context)
            updatePack(packId) {
                it.copy(installed = false, installedVersion = null, installedBytes = 0L, busy = false, progress = null, error = null)
            }
            // A stale "required by installed pack" error on a dependent pack no longer applies.
            _state.update { state ->
                state.copy(packs = state.packs.map { status ->
                    if (status.error?.startsWith("Required by installed pack") == true) status.copy(error = null) else status
                })
            }
        } catch (error: Exception) {
            updatePack(packId) {
                it.copy(busy = false, error = error.message ?: error.javaClass.simpleName)
            }
        }
    }

    /** Removes cached zip/part downloads for a pack after a successful install or removal. */
    private fun cleanupDownloads(context: Context, packId: String) {
        runCatching {
            downloadsDir(context).listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("$packId-") &&
                    (file.name.endsWith(".zip") || file.name.endsWith(".part"))) {
                    file.delete()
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

    private fun openFollowing(url: String, rangeStart: Long?, accept: String? = null): HttpURLConnection {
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
                if (rangeStart != null && rangeStart > 0) setRequestProperty("Range", "bytes=$rangeStart-")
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

    private fun download(url: String, target: File, onProgress: (Float) -> Unit) {
        target.parentFile?.mkdirs()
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
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1000) String.format(Locale.US, "%.2f GB", mb / 1024.0) else String.format(Locale.US, "%.1f MB", mb)
    }
}
