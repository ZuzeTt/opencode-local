package ai.opencode.app.sync

import ai.opencode.app.R
import ai.opencode.app.local.LocalServerRuntime
import ai.opencode.core.log.AppLog
import ai.opencode.core.strings.localized
import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import android.content.Context

/** What one PC → phone sync copied or changed. */
data class PcSyncResult(
    val configFiles: Int,
    val skills: Int,
    val credentials: Int,
    val skippedExternal: Int,
    val failures: Int,
)

class PcSyncException(message: String) : Exception(message)

enum class PcSyncStage { Connecting, ConfigFiles, Skills, Credentials, Applying }

data class PcSyncProgress(val stage: PcSyncStage, val current: Int = 0, val total: Int = 0)

internal enum class CredentialAction { SkipExternal, Unchanged, Update, Create }

internal data class CredentialPlan(val action: CredentialAction, val activate: Boolean = false)

internal fun planCredential(
    integrationID: String,
    type: String,
    value: JsonObject,
    active: Boolean,
    existing: JsonObject?,
    localActive: Set<String>,
): CredentialPlan {
    if (type == "external") return CredentialPlan(CredentialAction.SkipExternal)
    if (existing != null) {
        if (existing["value"] == value) return CredentialPlan(CredentialAction.Unchanged)
        if (type != "key") return CredentialPlan(CredentialAction.Unchanged)
        val wasActive = existing.bool("active")
        val activate = wasActive || (active && integrationID !in localActive)
        return CredentialPlan(CredentialAction.Update, activate)
    }
    val activate = active && integrationID !in localActive
    return CredentialPlan(CredentialAction.Create, activate)
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.bool(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull == true

/**
 * Pulls the user's OpenCode setup from a paired PC into the local on-device server:
 *
 * - the PC's global config directory (opencode.json, AGENTS.md, agents/, commands/, skills/,
 *   plugins/, …), minus machine-only/sensitive files (`secrets/`, `cli.json`, `service.json`, …),
 * - every user-created skill visible to the PC (global and project-local) via `/api/skill`,
 * - every stored provider credential (API keys and OAuth sign-ins that the PC server returns
 *   from `/api/credential`; external credential-source references are skipped),
 *
 * then asks the local server to reload. Only counts are logged; secrets never reach logs.
 * Blocks, so callers run it on [Dispatchers.IO].
 */
object PcSync {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMediaType = "application/json".toMediaType()

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .build()

    private const val MAX_CONFIG_FILE_BYTES = 1024 * 1024
    private const val MAX_CONFIG_FILES = 1500
    private const val MAX_SKILL_FILES = 300
    private const val MAX_SKILL_FILE_BYTES = 1024 * 1024
    private const val MAX_DEPTH = 12

    /** Top-level entries of the PC's config directory that are machine-specific or private. */
    private val DENIED_TOP_LEVEL = setOf(
        "secrets", "cli.json", "service.json", "state", "cache", "logs", "log",
        ".git", "node_modules", ".ds_store", "opencode.db", "opencode.db-wal", "opencode.db-shm",
    )

    /** Directories never worth copying to the phone: binary asset trees, build output, dependencies. */
    private val DENIED_DIR_NAMES = setOf(
        "visuals", "screenshots", "images", "img", "media", "node_modules", ".git",
        "dist", "build", "target", "__pycache__", ".venv", "venv", "bin",
    )

    /** Large media/archive/binary file types are skipped: the phone needs textual skills/configs. */
    private val DENIED_EXTENSIONS = setOf(
        "webp", "gif", "jpg", "jpeg", "png", "bmp", "tiff", "psd", "ai", "sketch", "fig",
        "pdf", "mp4", "webm", "mov", "avi", "mkv", "ogg", "mp3", "wav", "m4a", "flac",
        "zip", "tar", "gz", "bz2", "xz", "7z", "rar", "tgz", "zst",
        "woff", "woff2", "ttf", "otf", "eot", "ico", "icns",
        "so", "dll", "dylib", "exe", "bin", "class", "jar", "wasm",
        "db", "sqlite", "sqlite3",
    )

    @Volatile
    private var activeSyncs = 0

    fun hasActiveSync(): Boolean = activeSyncs > 0

    suspend fun sync(
        context: Context,
        pc: OpenCodeServer,
        onProgress: (PcSyncProgress) -> Unit = {},
    ): PcSyncResult {
        synchronized(this) { activeSyncs++ }
        return try {
            syncInternal(context, pc, onProgress)
        } finally {
            synchronized(this) { activeSyncs = maxOf(0, activeSyncs - 1) }
        }
    }

    private suspend fun syncInternal(
        context: Context,
        pc: OpenCodeServer,
        onProgress: (PcSyncProgress) -> Unit = {},
    ): PcSyncResult = withContext(Dispatchers.IO) {
        onProgress(PcSyncProgress(PcSyncStage.Connecting))
        val localHandle = try {
            LocalServerRuntime.ensureStarted(context)
        } catch (error: Exception) {
            throw PcSyncException(localized(R.string.sync_error_local))
        }
        val local = ApiClient(localHandle.asServer())
        val remote = ApiClient(pc)

        // A paired PC must answer, and the local location must be booted before we touch credentials.
        try {
            remote.getJson("/api/info")
        } catch (_: Exception) {
            throw PcSyncException(localized(R.string.sync_error_unreachable))
        }
        runCatching { local.getJson("/api/location") }

        val localConfigDir = LocalServerRuntime.localConfigDir(context).apply { mkdirs() }

        // 1. Global config directory trees advertised by the PC's config endpoint.
        val configRoots = (remote.getJsonOrNull("/api/config") as? JsonArray)
            ?.mapNotNull { entry ->
                val obj = entry as? JsonObject ?: return@mapNotNull null
                if (obj.string("type") != "directory") return@mapNotNull null
                obj.string("path")?.trimEnd('/')?.takeIf { it.startsWith("/") }
            }
            ?.distinct()
            .orEmpty()

        val configJobs = ArrayList<Pair<String, String>>() // (root, relative)
        for (root in configRoots) {
            if (configJobs.size >= MAX_CONFIG_FILES) break
            val remaining = MAX_CONFIG_FILES - configJobs.size
            collectFiles(remote, root, remaining)
                .filterNot { isDeniedConfigPath(it) || isDeniedFile(it) }
                .forEach { configJobs += root to it }
        }
        onProgress(PcSyncProgress(PcSyncStage.ConfigFiles, 0, configJobs.size))

        val ioGate = Semaphore(8)
        val configDone = java.util.concurrent.atomic.AtomicInteger(0)
        var syncedConfigFiles = 0
        var changedConfigFiles = 0
        var copiedBytes = 0L
        val configOutcomes = coroutineScope {
            configJobs.map { (root, rel) ->
                async {
                    val outcome = ioGate.withPermit {
                        val destination = safeTarget(localConfigDir, rel) ?: return@withPermit null
                        val bytes = try {
                            remote.getBytesLimited("/api/fs/read/$rel", listOf("location[directory]" to root), MAX_CONFIG_FILE_BYTES)
                        } catch (_: Exception) {
                            null
                        } ?: return@withPermit null
                        val changed = !(destination.isFile && destination.length().toInt() == bytes.size && destination.readBytes().contentEquals(bytes))
                        if (changed) {
                            try {
                                destination.parentFile?.mkdirs()
                                destination.writeBytes(bytes)
                            } catch (_: Exception) {
                                return@withPermit null
                            }
                        }
                        CopyOutcome(bytes.size.toLong(), changed)
                    }
                    onProgress(PcSyncProgress(PcSyncStage.ConfigFiles, configDone.incrementAndGet(), configJobs.size))
                    outcome
                }
            }.awaitAll()
        }
        val doneConfig = configOutcomes.filterNotNull()
        syncedConfigFiles = doneConfig.size
        changedConfigFiles = doneConfig.count { it.changed }
        copiedBytes = doneConfig.sumOf { it.bytes }

        // 2. Skills: ask only the PC's default location for its skill list (global + whichever
        // project that location already has loaded). Querying other project locations boots them
        // on the PC — loading their plugins and MCP servers — which can take minutes on a PC with
        // many projects, so we never do that. Global user skills were already copied with the
        // config directory in step 1; any extra skill reported here is copied as well.
        val skills = LinkedHashMap<String, JsonObject>()
        val skillData = runCatching {
            (remote.getJson("/api/skill") as? JsonObject)?.get("data") as? JsonArray
        }.getOrNull()
        for (entry in skillData.orEmpty()) {
            val skill = entry as? JsonObject ?: continue
            val id = skill.string("id") ?: continue
            val path = skill.string("path") ?: continue
            // Built-in skills ship with the binary on both sides.
            if (!path.startsWith("/")) continue
            skills.putIfAbsent(id, skill)
        }
        val configPrefixes = configRoots.map { it.trimEnd('/') + "/" }
        onProgress(PcSyncProgress(PcSyncStage.Skills, 0, skills.size))
        var syncedSkills = 0
        for ((id, skill) in skills) {
            val path = skill.string("path")
            if (path != null) {
                val skillDir = path.substringBeforeLast('/')
                syncedSkills += 1
                // Already copied as part of a global config directory.
                if (configPrefixes.none { skillDir.startsWith(it) }) {
                    val targetRoot = safeTarget(localConfigDir, "skills/${safeSkillDir(id)}")
                    if (targetRoot != null) {
                        val relFiles = collectFiles(remote, skillDir, MAX_SKILL_FILES).filterNot { isDeniedFile(it) }
                        coroutineScope {
                            relFiles.map { rel ->
                                async {
                                    ioGate.withPermit {
                                        val destination = safeTarget(targetRoot, rel) ?: return@withPermit
                                        val bytes = try {
                                            remote.getBytesLimited("/api/fs/read/$rel", listOf("location[directory]" to skillDir), MAX_SKILL_FILE_BYTES)
                                        } catch (_: Exception) {
                                            null
                                        } ?: return@withPermit
                                        if (destination.isFile && destination.length().toInt() == bytes.size && destination.readBytes().contentEquals(bytes)) return@withPermit
                                        try {
                                            destination.parentFile?.mkdirs()
                                            destination.writeBytes(bytes)
                                        } catch (_: Exception) {
                                            // Keep going with the other files.
                                        }
                                    }
                                }
                            }.awaitAll()
                        }
                    }
                }
            }
            onProgress(PcSyncProgress(PcSyncStage.Skills, syncedSkills, skills.size))
        }

        // 3. Provider credentials (API keys / OAuth sign-ins). The PC's credential API returns
        // values to authenticated paired clients; external credential-source references can't be
        // transferred and are skipped.
        val pcCredentials = (remote.getJsonOrNull("/api/credential") as? JsonObject)?.get("data") as? JsonArray
        val localCredentials = (local.getJsonOrNull("/api/credential") as? JsonObject)?.get("data") as? JsonArray
        val localById = localCredentials.orEmpty().mapNotNull { it as? JsonObject }.associateBy { it.string("id") }.toMutableMap()
        val localActive = localCredentials.orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { it.bool("active") }
            .mapNotNull { it.string("integrationID") }
            .toMutableSet()

        var syncedCredentials = 0
        var changedCredentials = 0
        var skippedExternal = 0
        var failures = 0
        val credentialEntries = pcCredentials.orEmpty().mapNotNull { it as? JsonObject }
        var credentialsSeen = 0
        onProgress(PcSyncProgress(PcSyncStage.Credentials, 0, credentialEntries.size))
        for (credential in credentialEntries) {
            credentialsSeen += 1
            onProgress(PcSyncProgress(PcSyncStage.Credentials, credentialsSeen, credentialEntries.size))
            val id = credential.string("id") ?: continue
            val integrationID = credential.string("integrationID") ?: continue
            val value = credential["value"] as? JsonObject ?: continue
            val type = value.string("type") ?: continue
            val label = credential.string("label")
            val pcActive = credential.bool("active")
            val existing = localById[id]
            val plan = planCredential(
                integrationID = integrationID,
                type = type,
                value = value,
                active = pcActive,
                existing = existing,
                localActive = localActive,
            )
            when (plan.action) {
                CredentialAction.SkipExternal -> {
                    skippedExternal += 1
                    continue
                }
                CredentialAction.Unchanged -> {
                    syncedCredentials += 1
                    continue
                }
                CredentialAction.Update, CredentialAction.Create -> {
                    try {
                        if (plan.action == CredentialAction.Update) {
                            // An API key is updated in place: remove the old local value, then recreate it.
                            local.delete("/api/credential/$id")
                        }
                        local.postJson("/api/credential", credentialBody(id, integrationID, label, value, plan.activate))
                        syncedCredentials += 1
                        changedCredentials += 1
                        localById[id] = credential
                        if (plan.activate) localActive += integrationID
                    } catch (_: Exception) {
                        failures += 1
                        AppLog.app.error { "PcSync credential failed integration=$integrationID type=$type" }
                    }
                }
            }
        }

        // 4. Make the local server re-read config/skills and refresh providers.
        onProgress(PcSyncProgress(PcSyncStage.Applying))
        try {
            local.postEmpty("/api/location/reload")
        } catch (_: Exception) {
            throw PcSyncException(localized(R.string.sync_error_reload))
        }

        val result = PcSyncResult(
            configFiles = syncedConfigFiles,
            skills = syncedSkills,
            credentials = syncedCredentials,
            skippedExternal = skippedExternal,
            failures = failures,
        )
        AppLog.app.notice {
            "PcSync done files=${result.configFiles} (changed=$changedConfigFiles) skills=${result.skills} credentials=${result.credentials} (changed=$changedCredentials) skipped=${result.skippedExternal} failures=${result.failures}"
        }
        result
    }

    private fun credentialBody(
        id: String,
        integrationID: String,
        label: String?,
        value: JsonObject,
        activate: Boolean,
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("integrationID", integrationID)
        if (label != null) put("label", label)
        put("value", value)
        if (activate) put("activate", true)
    }

    internal fun isDeniedConfigPath(relative: String): Boolean {
        val parts = relative.trim('/').split('/').filter { it.isNotEmpty() }
        val first = parts.firstOrNull()?.lowercase() ?: return true
        if (first in DENIED_TOP_LEVEL) return true
        if (parts.any { it.lowercase() in DENIED_DIR_NAMES }) return true
        return isDeniedFile(relative)
    }

    internal fun isDeniedFile(relative: String): Boolean {
        val name = relative.substringAfterLast('/', relative).lowercase()
        if (name == ".ds_store") return true
        val extension = name.substringAfterLast('.', "")
        return extension in DENIED_EXTENSIONS
    }

    internal fun safeSkillDir(id: String): String {
        val cleaned = buildString {
            for (ch in id) append(if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') ch else '_')
        }.take(80)
        return cleaned.ifEmpty { "skill" }
    }

    /** Resolves [relative] under [root], refusing empty names, `..` and anything outside [root]. */
    internal fun safeTarget(root: File, relative: String): File? {
        if (relative.isBlank()) return null
        val parts = relative.trim('/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        val target = File(root, parts.joinToString(File.separator))
        return try {
            val rootPath = root.canonicalPath + File.separator
            if (target.canonicalPath.startsWith(rootPath)) target else null
        } catch (_: Exception) {
            null
        }
    }

    private data class CopyOutcome(val bytes: Long, val changed: Boolean)

    /** Recursively lists file paths (relative to [root]) under a directory on [base]. */
    private suspend fun collectFiles(base: ApiClient, root: String, maxFiles: Int): List<String> = coroutineScope {
        val visited = ConcurrentHashMap.newKeySet<String>()
        val dirGate = Semaphore(6)
        suspend fun visit(relative: String, depth: Int): List<String> {
            if (depth > MAX_DEPTH) return emptyList()
            val query = buildList {
                add("location[directory]" to root)
                if (relative.isNotEmpty()) add("path" to relative)
            }
            val data = dirGate.withPermit {
                runCatching {
                    (base.getJson("/api/fs/list", query) as? JsonObject)?.get("data") as? JsonArray
                }.getOrNull()
            } ?: return emptyList()
            val files = ArrayList<String>()
            val subdirs = ArrayList<String>()
            for (element in data) {
                val entry = element as? JsonObject ?: continue
                val rawPath = entry.string("path")?.trimEnd('/')?.trimStart('/')?.takeIf { it.isNotEmpty() } ?: continue
                when (entry.string("type")) {
                    "directory" -> {
                        val name = rawPath.substringAfterLast('/').lowercase()
                        if (name !in DENIED_DIR_NAMES && visited.add(rawPath)) subdirs += rawPath
                    }
                    "file" -> if (!isDeniedFile(rawPath)) files += rawPath
                }
            }
            val nested = subdirs.map { dir -> async { visit(dir, depth + 1) } }.awaitAll().flatten()
            return files + nested
        }
        visit("", 0).distinct().take(maxFiles)
    }

    private class ApiClient(private val server: OpenCodeServer) {
        fun getJson(path: String, query: List<Pair<String, String>> = emptyList()): JsonElement =
            json.parseToJsonElement(request("GET", path, query, null).toString(Charsets.UTF_8))

        fun getJsonOrNull(path: String, query: List<Pair<String, String>> = emptyList()): JsonElement? =
            try {
                getJson(path, query)
            } catch (_: Exception) {
                null
            }

        fun getBytes(path: String, query: List<Pair<String, String>> = emptyList()): ByteArray =
            request("GET", path, query, null)

        /**
         * Reads at most [maxBytes] of a file: checks Content-Length first and aborts the stream as
         * soon as it exceeds the cap, so a huge binary (e.g. `.opencode/bin/opencode`) is never
         * downloaded over the tunnel. Returns null for non-2xx or oversized responses.
         */
        fun getBytesLimited(path: String, query: List<Pair<String, String>>, maxBytes: Int): ByteArray? {
            val url: HttpUrl = server.endpoint(path, query)
                ?: throw PcSyncException(localized(R.string.sync_error_unreachable))
            val builder = Request.Builder().url(url).get()
            server.authorize(builder)
            val call = http.newCall(builder.build())
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) return null
                    val body = response.body
                    val declared = body.contentLength()
                    if (declared > maxBytes) return null
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    body.byteStream().use { stream ->
                        while (true) {
                            val read = stream.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > maxBytes) {
                                call.cancel()
                                return null
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    return out.toByteArray()
                }
            } catch (_: IOException) {
                throw PcSyncException(localized(R.string.sync_error_unreachable))
            }
        }

        fun postJson(path: String, payload: JsonElement, query: List<Pair<String, String>> = emptyList()): ByteArray =
            request("POST", path, query, payload.toString().toByteArray(Charsets.UTF_8))

        fun postEmpty(path: String, query: List<Pair<String, String>> = emptyList()): ByteArray =
            request("POST", path, query, ByteArray(0))

        fun delete(path: String, query: List<Pair<String, String>> = emptyList()): ByteArray =
            request("DELETE", path, query, null)

        private fun request(
            method: String,
            path: String,
            query: List<Pair<String, String>>,
            payload: ByteArray?,
        ): ByteArray {
            val url: HttpUrl = server.endpoint(path, query)
                ?: throw PcSyncException(localized(R.string.sync_error_unreachable))
            val builder = Request.Builder().url(url)
            when (method) {
                "GET" -> builder.get()
                "DELETE" -> if (payload != null) builder.delete(payload.toRequestBody(jsonMediaType)) else builder.delete()
                else -> builder.method(method, (payload ?: ByteArray(0)).toRequestBody(if (payload != null) jsonMediaType else null))
            }
            server.authorize(builder)
            val response = try {
                http.newCall(builder.build()).execute()
            } catch (_: IOException) {
                throw PcSyncException(localized(R.string.sync_error_unreachable))
            }
            response.use {
                val bytes = it.body.bytes()
                if (!it.isSuccessful) throw PcSyncException(localized(R.string.sync_error_http, it.code))
                return bytes
            }
        }
    }
}
