package ai.opencode.feature.settings

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Samples app/server memory and CPU every few seconds for the in-app diagnostics charts. */
object DiagnosticsMonitor {
    private const val SAMPLE_MS = 5_000L
    private const val MAX_SAMPLES = 120

    data class Sample(
        val uptimeMs: Long,
        val wallMs: Long,
        val appPssMb: Float,
        val serverPssMb: Float,
        val appCpuPct: Float,
        val serverCpuPct: Float,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _samples = MutableStateFlow<List<Sample>>(emptyList())
    val samples: StateFlow<List<Sample>> = _samples.asStateFlow()
    private var job: Job? = null
    private val lastCpu = HashMap<Int, Pair<Long, Long>>()

    fun ensureStarted(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        synchronized(this) {
            if (job?.isActive == true) return
            job = scope.launch {
                while (isActive) {
                    val sample = runCatching { sample(app) }.getOrNull()
                    if (sample != null) {
                        _samples.value = (_samples.value + sample).takeLast(MAX_SAMPLES)
                    }
                    delay(SAMPLE_MS)
                }
            }
        }
    }

    fun csv(): String {
        val out = StringBuilder("elapsed_s,app_pss_mb,server_pss_mb,app_cpu_pct,server_cpu_pct\n")
        val list = _samples.value
        val first = list.firstOrNull()?.wallMs ?: return out.toString()
        for (s in list) {
            out.append(String.format(Locale.US, "%.1f,%.2f,%.2f,%.1f,%.1f%n",
                (s.wallMs - first) / 1000.0, s.appPssMb, s.serverPssMb, s.appCpuPct, s.serverCpuPct))
        }
        return out.toString()
    }

    private fun sample(context: Context): Sample {
        val nowWall = System.currentTimeMillis()
        val nowUp = SystemClock.uptimeMillis()
        val appPss = runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching 0f
            am.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()?.totalPss?.toFloat()?.div(1024f) ?: 0f
        }.getOrDefault(0f)
        val serverPids = findServerPids()
        var serverPss = 0f
        var serverCpu = 0f
        for (pid in serverPids) {
            serverPss += readPssMb(pid)
            serverCpu += readCpuPct(pid)
        }
        val appCpu = readCpuPct(Process.myPid())
        return Sample(nowUp, nowWall, appPss, serverPss, appCpu, serverCpu)
    }

    private fun findServerPids(): List<Int> {
        val result = ArrayList<Int>()
        val self = Process.myPid()
        runCatching {
            File("/proc").listFiles()?.forEach { entry ->
                if (!entry.name.all { it.isDigit() }) return@forEach
                val pid = entry.name.toIntOrNull() ?: return@forEach
                if (pid == self) return@forEach
                val cmd = runCatching { File(entry, "cmdline").readText().replace('\u0000', ' ') }.getOrNull().orEmpty()
                if (cmd.contains("libopencode_server.so") || cmd.contains("opencode_server")) result.add(pid)
            }
        }
        return result
    }

    private fun readPssMb(pid: Int): Float {
        runCatching {
            val text = File("/proc/$pid/smaps_rollup").readText()
            val kb = Regex("(?m)^Pss:\\s+(\\d+)\\s+kB").find(text)?.groupValues?.get(1)?.toLongOrNull()
            if (kb != null) return kb / 1024f
        }
        runCatching {
            val text = File("/proc/$pid/status").readText()
            val kb = Regex("(?m)^VmRSS:\\s+(\\d+)\\s+kB").find(text)?.groupValues?.get(1)?.toLongOrNull()
            if (kb != null) return kb / 1024f
        }
        return 0f
    }

    private fun readCpuPct(pid: Int): Float {
        val ticks = readTicks(pid) ?: return 0f
        val now = SystemClock.elapsedRealtime()
        val prev = synchronized(lastCpu) {
            val old = lastCpu[pid]
            lastCpu[pid] = now to ticks
            old
        } ?: return 0f
        val dt = (now - prev.first).coerceAtLeast(1L)
        val dticks = (ticks - prev.second).coerceAtLeast(0L)
        // USER_HZ is 100 and dt is milliseconds: percent of one core.
        return dticks * 1000f / dt
    }

    private fun readTicks(pid: Int): Long? {
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return null
        val close = stat.lastIndexOf(')')
        if (close < 0) return null
        val fields = stat.substring(close + 1).trim().split(Regex("\\s+"))
        if (fields.size < 13) return null
        val utime = fields[11].toLongOrNull() ?: return null
        val stime = fields[12].toLongOrNull() ?: return null
        return utime + stime
    }
}
