package ai.opencode.app.local

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Environment shared by the local OpenCode server (and therefore its shell tools) and by the
 * embedded Python runtime / its subprocesses. Keeping one source of truth guarantees that
 * `python_run` can call bash, GNU userland programs, qjs, tcc, git, etc. just like the shell tool.
 */
object ToolEnvironment {
    fun baseVariables(context: Context): LinkedHashMap<String, String> {
        val base = File(context.filesDir, "local-opencode")
        val home = File(base, "home").apply { mkdirs() }
        val tmp = File(base, "tmp").apply { mkdirs() }
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val binDir = CliRuntimes.binDir(context)
        val path = listOf(
            binDir,
            File(base, "python/bin").path,
            nativeDir.path,
            "/system/bin",
            "/system/xbin",
            "/vendor/bin",
            "/product/bin",
            "/apex/com.android.runtime/bin",
        ).joinToString(":")
        val bundledBash = File(binDir, "bash")
        val env = linkedMapOf(
            "HOME" to home.path,
            "XDG_CONFIG_HOME" to File(home, ".config").path,
            "XDG_DATA_HOME" to File(home, ".local/share").path,
            "XDG_STATE_HOME" to File(home, ".local/state").path,
            "XDG_CACHE_HOME" to File(home, ".cache").path,
            "TMPDIR" to tmp.path,
            "OPENCODE_RIPGREP_PATH" to File(nativeDir, "librg.so").path,
            "OPENCODE_TCC_RUNTIME" to TccRuntime.runtimeDir(context).path,
            "OPENCODE_TCC_BIN" to TccRuntime.nativeBinary(context).path,
            "OPENCODE_PYTHON_HOME" to File(base, "python").path,
            "OPENCODE_BIN" to binDir,
            "PATH" to path,
            "SHELL" to (if (bundledBash.exists()) bundledBash.path else "/system/bin/sh"),
            "TERM" to "dumb",
            "NO_COLOR" to "1",
            "LANG" to "C.UTF-8",
            "LC_ALL" to "C.UTF-8",
            // Default C/C++ compiler environment for pip source builds and generic builds.
            // Commands come from the optional Clang pack in local-opencode/bin (Settings → Compilers).
            "CC" to "clang",
            "CXX" to "clang++",
            "AR" to "ar",
            "RANLIB" to "ranlib",
            "CFLAGS" to "-O3 -DNDEBUG",
            "CXXFLAGS" to "-O3 -DNDEBUG",
            "LDSHARED" to "clang -shared -L${nativeDir.path}",
            "LDCXXSHARED" to "clang++ -shared -L${nativeDir.path}",
        )
        Userland.applyEnv(context, env)
        val preload = File(nativeDir, "liboc_exec_shim.so")
        if (preload.isFile) {
            val existing = System.getenv("LD_PRELOAD")?.takeIf { it.isNotBlank() }
            env["LD_PRELOAD"] = listOfNotNull(existing, preload.path).joinToString(":")
        }
        val (toolchainsKey, toolchainsValue) = ai.opencode.feature.settings.ToolchainManager.env(context)
        env[toolchainsKey] = toolchainsValue
        val dns = dnsServers(context)
        if (dns.isNotEmpty()) env["OPENCODE_DNS_SERVERS"] = dns.joinToString(",")
        val dnsSearch = dnsSearchDomains(context)
        if (dnsSearch.isNotEmpty()) env["OPENCODE_DNS_SEARCH"] = dnsSearch.joinToString(",")
        return env
    }

    fun dnsServers(context: Context): List<String> = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val network = cm.activeNetwork ?: return emptyList()
        val props = cm.getLinkProperties(network) ?: return emptyList()
        props.dnsServers.mapNotNull { address ->
            address.hostAddress?.substringBefore('%')?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
    }.getOrDefault(emptyList())

    fun dnsSearchDomains(context: Context): List<String> = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val network = cm.activeNetwork ?: return emptyList()
        val props = cm.getLinkProperties(network) ?: return emptyList()
        val domains = props.domains ?: return emptyList()
        domains.split(',', ' ', '\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }.getOrDefault(emptyList())

    fun asJson(context: Context): JsonObject = buildJsonObject {
        baseVariables(context).forEach { (key, value) -> put(key, value) }
    }
}
