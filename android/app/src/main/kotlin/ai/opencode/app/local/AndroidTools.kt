package ai.opencode.app.local

import ai.opencode.app.R
import android.annotation.SuppressLint
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.speech.tts.TextToSpeech
import android.telephony.SmsManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ai.opencode.feature.settings.AutoCleanup
import ai.opencode.feature.settings.BackupManager
import ai.opencode.feature.settings.DiagnosticsReport
import ai.opencode.feature.settings.ToolchainManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class ToolOutcome(val text: String, val isError: Boolean)

data class ToolDefinition(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val handler: (Context, JsonObject) -> String,
)

internal class ToolException(message: String) : Exception(message)

/**
 * All Android tools exposed by [AndroidMcpServer]. Handlers return a plain string (usually JSON)
 * or throw [ToolException] for expected failures (missing permission, no TTS engine, no location
 * fix, etc.). Never include sensitive values in logs; tool outputs go back to the local model.
 */
object AndroidTools {
    private const val PERMISSION_HINT_SUFFIX =
        " Grant it in Android Settings → Apps → OpenCode Local → Permissions, or via adb: " +
            "adb shell pm grant ai.opencode.mobilecode.local <permission>"

    val definitions: List<ToolDefinition> = listOf(
        ToolDefinition(
            "device_info",
            "Get Android phone status: model/Android version, battery, charging, screen state, network transports, volumes, storage, uptime, locale/timezone.",
            schema(),
        ) { context, _ -> deviceInfo(context) },

        ToolDefinition(
            "clipboard_get",
            "Read the phone's clipboard text (Android may refuse when the app is not in the foreground).",
            schema(),
        ) { context, _ -> clipboardGet(context) },

        ToolDefinition(
            "clipboard_set",
            "Write text to the phone's clipboard.",
            schema(required = listOf("text")) {
                put("text", stringProp("Text to copy to the clipboard"))
            },
        ) { context, args -> clipboardSet(context, args.reqStr("text")) },

        ToolDefinition(
            "notifications_list",
            "List active phone notifications (requires Notification access permission for OpenCode Local).",
            schema {
                put("limit", intProp("Maximum notifications to return (default 30, max 100)", 1, 100))
            },
        ) { context, args -> notificationsList(context, args) },

        ToolDefinition(
            "notify",
            "Post a local notification on the phone (requires POST_NOTIFICATIONS permission on Android 13+).",
            schema(required = listOf("title")) {
                put("title", stringProp("Notification title"))
                put("text", stringProp("Notification body text"))
            },
        ) { context, args -> notify(context, args.reqStr("title"), args.str("text").orEmpty()) },

        ToolDefinition(
            "apps_list",
            "List launchable apps installed on the phone (package name and label), optionally filtered by query.",
            schema {
                put("query", stringProp("Optional filter on package name or app label"))
                put("limit", intProp("Maximum apps to return (default 50, max 200)", 1, 200))
            },
        ) { context, args -> appsList(context, args) },

        ToolDefinition(
            "open_url",
            "Open a URL on the phone in the default browser/app.",
            schema(required = listOf("url")) {
                put("url", stringProp("URL to open (http/https or another URI scheme)"))
            },
        ) { context, args -> openUrl(context, args.reqStr("url")) },

        ToolDefinition(
            "launch_app",
            "Launch an app by Android package name.",
            schema(required = listOf("package")) {
                put("package", stringProp("Application package name, e.g. com.android.settings"))
            },
        ) { context, args -> launchApp(context, args.reqStr("package")) },

        ToolDefinition(
            "share_text",
            "Open Android share sheet for text, or share directly to a package.",
            schema(required = listOf("text")) {
                put("text", stringProp("Text to share"))
                put("title", stringProp("Optional subject/title"))
                put("package", stringProp("Optional target package; omit to show the share chooser"))
            },
        ) { context, args -> shareText(context, args) },

        ToolDefinition(
            "open_settings",
            "Open an Android settings screen (app_details, app_notifications, notification_listener, accessibility, wifi, bluetooth, location, sound, display, battery, storage, nfc, language, date, device_info, default_apps).",
            schema(required = listOf("screen")) {
                put(
                    "screen",
                    stringProp(
                        "Settings screen key",
                        enum = listOf(
                            "app_details", "app_notifications", "notification_listener", "accessibility",
                            "wifi", "bluetooth", "location", "sound", "display", "battery", "storage",
                            "nfc", "language", "date", "device_info", "default_apps", "settings",
                        ),
                    ),
                )
            },
        ) { context, args -> openSettings(context, args.str("screen") ?: "settings") },

        ToolDefinition(
            "media_control",
            "Control phone media/volume: play, pause, toggle, next, previous, volume_up, volume_down, mute, unmute, set_volume.",
            schema(required = listOf("action")) {
                put(
                    "action",
                    stringProp(
                        "Action",
                        enum = listOf(
                            "play", "pause", "toggle", "next", "previous",
                            "volume_up", "volume_down", "mute", "unmute", "set_volume",
                        ),
                    ),
                )
                put("stream", stringProp("Audio stream: music (default), ring, notification, alarm, call"))
                put("level", intProp("Volume percent 0-100 for set_volume", 0, 100))
            },
        ) { context, args -> mediaControl(context, args) },

        ToolDefinition(
            "vibrate",
            "Vibrate the phone for a duration in milliseconds (default 500).",
            schema {
                put("duration_ms", intProp("Duration in ms (10-5000)", 10, 5000))
            },
        ) { context, args -> vibrate(context, args.int("duration_ms") ?: 500) },

        ToolDefinition(
            "tts_speak",
            "Speak text aloud using Android TextToSpeech.",
            schema(required = listOf("text")) {
                put("text", stringProp("Text to speak"))
            },
        ) { context, args -> Tts.speak(context, args.reqStr("text")) },

        ToolDefinition(
            "tts_stop",
            "Stop current TextToSpeech playback.",
            schema(),
        ) { context, _ -> Tts.stop(context) },

        ToolDefinition(
            "torch",
            "Turn the camera flashlight/torch on or off (requires CAMERA permission).",
            schema(required = listOf("on")) {
                put("on", booleanProp("true to turn torch on, false to turn off"))
            },
        ) { context, args -> torch(context, args.bool("on") ?: false) },

        ToolDefinition(
            "contacts_search",
            "Search phone contacts by name or number (requires READ_CONTACTS permission).",
            schema {
                put("query", stringProp("Name/number substring; omit to list first contacts"))
                put("limit", intProp("Maximum contacts (default 20, max 100)", 1, 100))
            },
        ) { context, args -> contactsSearch(context, args) },

        ToolDefinition(
            "sms_list",
            "List recent SMS messages (requires READ_SMS permission).",
            schema {
                put("limit", intProp("Maximum messages (default 20, max 100)", 1, 100))
            },
        ) { context, args -> smsList(context, args) },

        ToolDefinition(
            "sms_send",
            "Send an SMS message (requires SEND_SMS permission; may be blocked unless allowed by the system).",
            schema(required = listOf("address", "text")) {
                put("address", stringProp("Destination phone number"))
                put("text", stringProp("Message text"))
            },
        ) { context, args -> smsSend(context, args.reqStr("address"), args.reqStr("text")) },

        ToolDefinition(
            "calendar_events",
            "List upcoming calendar events (requires READ_CALENDAR permission).",
            schema {
                put("limit", intProp("Maximum events (default 20, max 100)", 1, 100))
            },
        ) { context, args -> calendarEvents(context, args) },

        ToolDefinition(
            "location",
            "Get the phone's last known/current location (requires ACCESS_FINE_LOCATION or ACCESS_COARSE_LOCATION).",
            schema(),
        ) { context, _ -> location(context) },

        ToolDefinition(
            "permissions_status",
            "List runtime permissions used by Android tools and whether they are granted.",
            schema(),
        ) { context, _ -> permissionsStatus(context) },

        ToolDefinition(
            "ui_dump",
            "Dump the visible accessibility tree of the current screen (text, content descriptions, ids, bounds, clickable/editable flags). Requires the OpenCode Local accessibility service enabled.",
            schema {
                put("limit", intProp("Maximum nodes (default 250, max 600)", 1, 600))
                put("include_empty", booleanProp("Include nodes without text/desc/id (default false)"))
            },
        ) { context, args -> uiDump(context, args) },

        ToolDefinition(
            "ui_tap",
            "Tap a screen coordinate via the accessibility service (requires the service enabled).",
            schema(required = listOf("x", "y")) {
                put("x", intProp("X coordinate in pixels", 0))
                put("y", intProp("Y coordinate in pixels", 0))
            },
        ) { context, args -> uiTap(args.reqInt("x"), args.reqInt("y")) },

        ToolDefinition(
            "ui_swipe",
            "Swipe/drag between two screen coordinates via the accessibility service.",
            schema(required = listOf("x1", "y1", "x2", "y2")) {
                put("x1", intProp("Start X", 0))
                put("y1", intProp("Start Y", 0))
                put("x2", intProp("End X", 0))
                put("y2", intProp("End Y", 0))
                put("duration_ms", intProp("Gesture duration in ms (default 300)", 20, 3000))
            },
        ) { context, args -> uiSwipe(args.reqInt("x1"), args.reqInt("y1"), args.reqInt("x2"), args.reqInt("y2"), args.int("duration_ms") ?: 300) },

        ToolDefinition(
            "ui_type",
            "Set text in the currently focused/editable field via the accessibility service.",
            schema(required = listOf("text")) {
                put("text", stringProp("Text to enter"))
            },
        ) { context, args -> uiType(args.reqStr("text")) },

        ToolDefinition(
            "python_run",
            "Run Python 3 code with the embedded CPython runtime (JNI, in-process). The working directory is the OpenCode workspace; stdout, stderr and errors are returned as JSON. Variables, functions and imported modules persist between python_run calls in the same app process. Timeout is enforced by a Python trace hook (best effort: long C calls may overrun).",
            schema(required = listOf("code")) {
                put("code", stringProp("Python source code to execute"))
                put("timeout_ms", intProp("Timeout in milliseconds (default 30000, max 600000)", 1000, 600000))
            },
        ) { context, args -> PythonRuntime.run(context, args.reqStr("code"), (args.int("timeout_ms") ?: 30000).coerceIn(1000, 600000)) },

        ToolDefinition(
            "python_info",
            "Get information about the embedded Python runtime (version, implementation, path, packaged distributions).",
            schema(),
        ) { context, _ -> PythonRuntime.info(context) },

        ToolDefinition(
            "js_run",
            "Run JavaScript code with the QuickJS-NG CLI runtime (separate executable in nativeLibraryDir). Returns exit code, stdout and stderr as JSON. The working directory is the OpenCode workspace.",
            schema(required = listOf("code")) {
                put("code", stringProp("JavaScript source code to evaluate (qjs -e)"))
                put("timeout_ms", intProp("Timeout in milliseconds (default 30000, max 120000)", 500, 120000))
            },
        ) { context, args -> CliRuntimes.runJs(context, args.reqStr("code"), (args.int("timeout_ms") ?: 30000).coerceIn(500, 120000)) },

        ToolDefinition(
            "python_pip",
            "Run pip inside the embedded Python runtime. 'install ...' automatically targets <workspace>/.pydeps, which subsequent python_run calls import from. Prebuilt wheels install normally; source distributions (sdists) are built with build isolation using the Clang toolchain pack + bundled CPython 3.14.8 headers (CC/CXX/CFLAGS/LDSHARED are configured automatically); C++ extension runtime libc++_shared.so is bundled in the APK. Install or update Clang in Settings → Phone tools → Compilers for source builds; --no-binary/--only-binary flags are respected. Long builds return immediately after ~30 s with {\"running\":true,\"job\":\"...\"}; poll python_pip_status(job=...) until the final JSON result (pip keeps building in the background meanwhile). Examples: args='--version', args='list', args='install requests', args='install --no-binary=:all: markupsafe'.",
            schema(required = listOf("args")) {
                put("args", stringProp("Arguments passed to pip, e.g. 'install requests' or '--version'"))
                put("timeout_ms", intProp("Overall pip timeout in milliseconds (default 600000, max 3600000)", 5000, 3600000))
            },
        ) { context, args -> PythonRuntime.pip(context, args.reqStr("args"), (args.int("timeout_ms") ?: 600000).coerceIn(5000, 3600000)) },

        ToolDefinition(
            "python_pip_status",
            "Get status/result of a python_pip job that returned {\"running\":true,\"job\":\"...\"}. Returns the same running JSON with elapsed time while still building, or the final pip JSON (ok/exit_code/stdout/stderr) once completed.",
            schema(required = listOf("job")) {
                put("job", stringProp("Job id returned by python_pip"))
            },
        ) { context, args -> PythonRuntime.pipStatus(context, args.reqStr("job")) },

        ToolDefinition(
            "c_run",
            "Compile and run C source code with TinyCC (tcc, arm64 Android/bionic) in memory via 'tcc -run'. Uses bundled ndk-sysroot C headers and libc/libm/libdl; workspace is the cwd. Returns JSON with exit_code, stdout, stderr and duration.",
            schema(required = listOf("code")) {
                put("code", stringProp("C source code to compile and run"))
                put("args", buildJsonObject {
                    put("type", "array")
                    put("description", "Optional program arguments passed to the executable (argv[1..])")
                    put("items", buildJsonObject { put("type", "string") })
                })
                put("timeout_ms", intProp("Timeout in milliseconds (default 30000, max 120000)", 500, 120000))
            },
        ) { context, args -> TccRuntime.runC(context, args.reqStr("code"), args.strList("args"), (args.int("timeout_ms") ?: 30000).coerceIn(500, 120000)) },

        ToolDefinition(
            "runtimes_status",
            "Describe scripting runtimes available to the agent: Python via JNI (python_run, python_pip), CLI Python, and CLI runtimes placed in PATH (qjs/QuickJS-NG, tcc/TinyCC, make, rg...).",
            schema(),
        ) { context, _ -> CliRuntimes.status(context) },

        ToolDefinition(
            "toolchains_list",
            "List downloadable compiler/toolchain packs (id, title, version, size, license, required packs, installed state, installed version/size, current download progress/error). Call this before toolchains_install to discover pack ids; poll it while a background install is running.",
            schema {
                put("refresh", booleanProp("Re-fetch manifest.json from GitHub (default false; uses cached list when already loaded)"))
            },
        ) { context, args -> toolchainsList(context, args.bool("refresh") ?: false) },

        ToolDefinition(
            "toolchains_install",
            "Start downloading and installing a toolchain pack by id (e.g. 'rust-tools', 'build-tools', 'go-tools') into app-private storage. Missing dependencies in 'requires' are installed automatically first (for example Rust tools depend on rust/clang). Runs in the background and returns immediately; poll toolchains_list until installed=true and busy=false, then the package's commands are available in PATH.",
            schema(required = listOf("id")) {
                put("id", stringProp("Pack id from toolchains_list"))
            },
        ) { context, args -> toolchainsInstall(context, args.reqStr("id")) },

        ToolDefinition(
            "toolchains_remove",
            "Remove an installed toolchain pack and its commands (dependents are protected: remove dependent packs first).",
            schema(required = listOf("id")) {
                put("id", stringProp("Pack id from toolchains_list"))
            },
        ) { context, args -> toolchainsRemove(context, args.reqStr("id")) },

        ToolDefinition(
            "toolchains_update_all",
            "Start updating every installed toolchain pack that has a newer manifest version. Updates run in the background with normal dependency handling; poll toolchains_list until busy=false. Returns the number of updates started.",
            schema(),
        ) { context, _ -> toolchainsUpdateAll(context) },

        ToolDefinition(
            "toolchains_verify",
            "Verify every installed toolchain pack at once: metadata, declared binaries/preloads, wrapper links in PATH, and a fast version smoke test through each pack's wrapper. Returns a per-pack report with duration.",
            schema(),
        ) { context, _ -> toolchainsVerify(context) },

        ToolDefinition(
            "storage_status",
            "Show free/total app storage, toolchain packs/downloads/pip-Cargo-Go cache sizes, and installed toolchain pack sizes.",
            schema(),
        ) { context, _ -> storageStatus(context) },

        ToolDefinition(
            "storage_cleanup",
            "Delete toolchain download archives, stale staging directories and pip/uv/Cargo/Go download caches. Installed packs and Python packages in workspace/.pydeps are kept. Returns bytes freed and updated storage info.",
            schema(),
        ) { context, _ -> storageCleanup(context) },

        ToolDefinition(
            "diagnostics_report",
            "Create a local plain-text diagnostics report (app/device info, memory/PSS, storage, installed toolchains, server log tail with secrets redacted) under Android/data/ai.opencode.mobilecode.local/files/diagnostics/ and return its path and summary.",
            schema(),
        ) { context, _ -> diagnosticsReport(context) },

        ToolDefinition(
            "diagnostics_export",
            "Create a ZIP diagnostics archive containing the text report, resource samples CSV (app/server PSS and CPU, 5 s interval) and redacted server/OpenCode log tails, saved under Android/data/ai.opencode.mobilecode.local/files/diagnostics/. Returns path, size and summary.",
            schema(),
        ) { context, _ -> diagnosticsExport(context) },

        ToolDefinition(
            "auto_cleanup",
            "Run the daily housekeeping now: clear pip/uv/Cargo/Go and toolchain download/staging caches, old temp files, old logs, old diagnostics and internal backups. Returns bytes freed and a summary.",
            schema(),
        ) { context, _ -> autoCleanup(context) },

        ToolDefinition(
            "backup_create",
            "Create a local backup ZIP of app settings, OpenCode server HOME (config, credentials, sessions, database) and workspace under Android/data/<package>/files/backups/ and return its path, file count and size. Restore with backup_restore.",
            schema(),
        ) { context, _ -> backupCreate(context) },

        ToolDefinition(
            "backup_restore",
            "Restore app settings, OpenCode HOME and workspace from a backup ZIP previously created by backup_create (path must be inside the app's external backups directory or files/backups). Stops the local server, saves a pre-restore safety ZIP, replaces the data and restarts the server. If settings were restored, restart the app to apply them.",
            schema(required = listOf("path")) {
                put("path", stringProp("Absolute path to a backup ZIP under Android/data/<package>/files/backups/"))
            },
        ) { context, args -> backupRestore(context, args.reqStr("path")) },

        ToolDefinition(
            "backup_list",
            "List local backup ZIPs under Android/data/<package>/files/backups/ and files/backups/ with size and modification time.",
            schema(),
        ) { context, _ -> backupList(context) },
    )

    private fun toolchainsList(context: Context, refresh: Boolean): String {
        val before = ToolchainManager.state.value
        if (refresh || !before.loaded) {
            runBlocking { ToolchainManager.loadManifest(context.applicationContext) }
        }
        val state = ToolchainManager.state.value
        return buildJsonObject {
            put("ok", state.error == null)
            state.error?.let { put("error", it) }
            put("manifest_loaded", state.loaded)
            put("packs", JsonArray(state.packs.map { status ->
                val pack = status.pack
                buildJsonObject {
                    put("id", pack.id)
                    put("title", pack.title)
                    put("description", pack.description)
                    put("version", pack.version)
                    put("size", pack.size)
                    put("license", pack.license)
                    put("requires", JsonArray(pack.requires.map { JsonPrimitive(it) }))
                    put("installed", status.installed)
                    put("installed_version", status.installedVersion ?: "")
                    put("installed_bytes", status.installedBytes)
                    put("update_available", status.installed && status.installedVersion != pack.version)
                    put("busy", status.busy)
                    put("progress_percent", status.progress?.let { (it * 100).toInt() } ?: -1)
                    status.error?.let { put("error", it) }
                    put("commands", JsonArray(pack.commands.map { JsonPrimitive(it.name) }))
                }
            }))
        }.toString()
    }

    private fun toolchainsInstall(context: Context, rawId: String): String {
        val id = rawId.trim()
        if (id.isEmpty()) throw ToolException("Missing toolchain pack id")
        runBlocking { ToolchainManager.loadManifest(context.applicationContext) }
        var state = ToolchainManager.state.value
        var status = state.packs.firstOrNull { it.pack.id.equals(id, ignoreCase = true) }
            ?: throw ToolException(
                "Unknown toolchain pack '$id'. Available: " + state.packs.joinToString(", ") { it.pack.id },
            )
        if (status.busy) {
            return buildJsonObject {
                put("ok", true)
                put("status", "already_busy")
                put("id", status.pack.id)
                put("version", status.pack.version)
            }.toString()
        }
        if (status.installed && status.installedVersion == status.pack.version) {
            return buildJsonObject {
                put("ok", true)
                put("status", "already_installed")
                put("id", status.pack.id)
                put("version", status.pack.version)
                put("installed_bytes", status.installedBytes)
            }.toString()
        }
        val pack = status.pack
        ToolchainManager.installAsync(context.applicationContext, pack)
        return buildJsonObject {
            put("ok", true)
            put("status", "started")
            put("id", pack.id)
            put("version", pack.version)
            put("requires", JsonArray(pack.requires.map { JsonPrimitive(it) }))
            put("message", "Installation started in background. Poll toolchains_list until installed=true and busy=false.")
        }.toString()
    }

    private fun toolchainsRemove(context: Context, rawId: String): String {
        val id = rawId.trim()
        if (id.isEmpty()) throw ToolException("Missing toolchain pack id")
        runBlocking { ToolchainManager.remove(context.applicationContext, id) }
        val status = ToolchainManager.state.value.packs.firstOrNull { it.pack.id.equals(id, ignoreCase = true) }
        return buildJsonObject {
            put("ok", status?.error == null)
            put("id", id)
            status?.let {
                put("installed", it.installed)
                it.error?.let { error -> put("error", error) }
            } ?: put("message", "Pack removed (not in current manifest cache).")
        }.toString()
    }

    private fun toolchainsUpdateAll(context: Context): String {
        val app = context.applicationContext
        if (!ToolchainManager.state.value.loaded) runBlocking { ToolchainManager.loadManifest(app) }
        val started = ToolchainManager.updateAllAsync(app)
        val state = ToolchainManager.state.value
        return buildJsonObject {
            put("ok", true)
            put("started", started)
            put("updatable", ToolchainManager.updateCount())
            put("busy_packs", JsonArray(state.packs.filter { it.busy }.map { JsonPrimitive(it.pack.id) }))
            put("message", if (started > 0) "Started updates: $started. Poll toolchains_list until busy=false." else "All installed packs are up to date.")
        }.toString()
    }

    private fun toolchainsVerify(context: Context): String {
        val report = runBlocking { ToolchainManager.verifyAll(context.applicationContext) }
        return buildJsonObject {
            put("ok", report.ok)
            put("checked", report.checked)
            put("duration_ms", report.durationMs)
            put("results", JsonArray(report.results.map { result ->
                buildJsonObject {
                    put("id", result.id)
                    put("title", result.title)
                    put("ok", result.ok)
                    result.message?.let { put("message", it) }
                }
            }))
        }.toString()
    }

    private fun diagnosticsExport(context: Context): String {
        val result = runCatching { DiagnosticsReport.generateZip(context.applicationContext) }.getOrElse { error ->
            throw ToolException("Could not create diagnostics archive: ${error.message ?: error.javaClass.simpleName}")
        }
        return buildJsonObject {
            put("ok", true)
            put("path", result.path)
            put("bytes", result.bytes)
            put("summary", result.summary)
        }.toString()
    }

    private fun autoCleanup(context: Context): String {
        val result = runCatching { runBlocking { AutoCleanup.runIfDue(context.applicationContext, force = true) } }.getOrNull()
            ?: throw ToolException("Auto cleanup did not run")
        return buildJsonObject {
            put("ok", true)
            put("freed_bytes", result.freedBytes)
            put("summary", result.summary)
        }.toString()
    }

    private fun externalBackupsDir(context: Context): File =
        File(context.applicationContext.getExternalFilesDir(null) ?: context.applicationContext.filesDir, "backups").apply { mkdirs() }
    private fun internalBackupsDir(context: Context): File =
        File(context.applicationContext.filesDir, "backups").apply { mkdirs() }

    private fun backupCreate(context: Context): String {
        val app = context.applicationContext
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val target = File(externalBackupsDir(app), "opencode-local-backup-$stamp.zip")
        val result = runCatching { runBlocking { BackupManager.createFile(app, target) } }.getOrElse { error ->
            target.delete()
            throw ToolException("Could not create backup: ${error.message ?: error.javaClass.simpleName}")
        }
        return buildJsonObject {
            put("ok", true)
            put("path", target.absolutePath)
            put("files", result.files)
            put("bytes", result.bytes)
            put("elapsed_ms", result.elapsedMs)
        }.toString()
    }

    private fun backupRestore(context: Context, rawPath: String): String {
        val app = context.applicationContext
        val file = File(rawPath).canonicalFile
        val allowed = listOf(externalBackupsDir(app).canonicalFile, internalBackupsDir(app).canonicalFile)
        if (!allowed.any { file.path.startsWith(it.path + File.separator) } || !file.isFile) {
            throw ToolException("Backup path must be an existing ZIP under ${externalBackupsDir(app).path}")
        }
        val result = runCatching { runBlocking { BackupManager.restoreFile(app, file) } }.getOrElse { error ->
            throw ToolException("Could not restore backup: ${error.message ?: error.javaClass.simpleName}")
        }
        return buildJsonObject {
            put("ok", true)
            put("files", result.files)
            put("bytes", result.bytes)
            put("restored_home", result.restoredHome)
            put("restored_workspace", result.restoredWorkspace)
            put("restored_settings", result.restoredSettings)
            put("safety_backup", result.safetyBackup ?: "")
            put("elapsed_ms", result.elapsedMs)
            put("restart_required", result.restoredSettings)
        }.toString()
    }

    private fun backupList(context: Context): String {
        val app = context.applicationContext
        val entries = (externalBackupsDir(app).listFiles()?.toList().orEmpty() + internalBackupsDir(app).listFiles()?.toList().orEmpty())
            .filter { it.isFile && it.name.endsWith(".zip") }
            .sortedByDescending { it.lastModified() }
        return buildJsonObject {
            put("ok", true)
            put("backups", JsonArray(entries.map { f ->
                buildJsonObject {
                    put("name", f.name)
                    put("path", f.absolutePath)
                    put("bytes", f.length())
                    put("modified_ms", f.lastModified())
                }
            }))
        }.toString()
    }

    private fun storageStatus(context: Context): String {
        val storage = ToolchainManager.storageInfo(context)
        val state = ToolchainManager.state.value
        return buildJsonObject {
            put("ok", true)
            put("free_bytes", storage.freeBytes)
            put("total_bytes", storage.totalBytes)
            put("packs_bytes", storage.packsBytes)
            put("downloads_bytes", storage.downloadsBytes)
            put("cache_bytes", storage.cacheBytes)
            put("installed_packs", JsonArray(state.packs.filter { it.installed }.map { status ->
                buildJsonObject {
                    put("id", status.pack.id)
                    put("version", status.installedVersion ?: status.pack.version)
                    put("installed_bytes", status.installedBytes)
                }
            }))
            put("busy_packs", JsonArray(state.packs.filter { it.busy }.map { JsonPrimitive(it.pack.id) }))
        }.toString()
    }

    private fun storageCleanup(context: Context): String {
        val app = context.applicationContext
        val before = ToolchainManager.storageInfo(app)
        val freed = runBlocking { ToolchainManager.clearCaches(app) }
        val after = ToolchainManager.storageInfo(app)
        return buildJsonObject {
            put("ok", true)
            put("freed_bytes", freed)
            put("free_bytes_before", before.freeBytes)
            put("free_bytes_after", after.freeBytes)
            put("packs_bytes", after.packsBytes)
            put("downloads_bytes", after.downloadsBytes)
            put("cache_bytes", after.cacheBytes)
        }.toString()
    }

    private fun diagnosticsReport(context: Context): String {
        val result = runCatching { DiagnosticsReport.generate(context.applicationContext) }.getOrElse { error ->
            throw ToolException("Could not create diagnostics report: ${error.message ?: error.javaClass.simpleName}")
        }
        return buildJsonObject {
            put("ok", true)
            put("path", result.path)
            put("bytes", result.bytes)
            put("summary", result.summary)
        }.toString()
    }

    fun call(context: Context, name: String, args: JsonObject): ToolOutcome {
        val definition = definitions.firstOrNull { it.name == name }
            ?: return ToolOutcome("Unknown Android tool: $name", isError = true)
        return try {
            if (ToolConfirmation.requiresConfirmation(name)) {
                ToolConfirmation.requireApproval(context, name, args)
            }
            ToolOutcome(definition.handler(context, args), isError = false)
        } catch (error: ToolException) {
            ToolOutcome(error.message ?: "Tool failed", isError = true)
        } catch (error: SecurityException) {
            ToolOutcome("Permission denied: ${error.message ?: "SecurityException"}", isError = true)
        } catch (error: Exception) {
            ToolOutcome("${error.javaClass.simpleName}: ${error.message ?: "Tool failed"}", isError = true)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Device info / clipboard / notifications / apps / intents / settings
    // ---------------------------------------------------------------------------------------

    private fun deviceInfo(context: Context): String {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val temp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
        val pm = context.getSystemService(PowerManager::class.java)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.let { c -> c.activeNetwork?.let { c.getNetworkCapabilities(it) } }
        val transports = buildList {
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("wifi")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("cellular")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ethernet")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("vpn")
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val stat = StatFs(Environment.getDataDirectory().path)
        val metrics = context.resources.displayMetrics
        return buildJsonObject {
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("device", Build.DEVICE)
            put("android_version", Build.VERSION.RELEASE)
            put("sdk_int", Build.VERSION.SDK_INT)
            put("abis", JsonArray(Build.SUPPORTED_ABIS.map { JsonPrimitive(it) }))
            put("battery_percent", if (level >= 0 && scale > 0) level * 100 / scale else -1)
            put("battery_charging", charging)
            put("battery_status", status)
            temp?.let { put("battery_temp_c", it / 10.0) }
            put("screen_on", pm?.isInteractive == true)
            put("network_connected", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
            put("network_transports", JsonArray(transports.map { JsonPrimitive(it) }))
            put("volume_music", audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1)
            put("volume_music_max", audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: -1)
            put("volume_ring", audio?.getStreamVolume(AudioManager.STREAM_RING) ?: -1)
            put("volume_alarm", audio?.getStreamVolume(AudioManager.STREAM_ALARM) ?: -1)
            put("storage_free_bytes", stat.availableBytes)
            put("storage_total_bytes", stat.totalBytes)
            put("uptime_ms", SystemClock.elapsedRealtime())
            put("locale", Locale.getDefault().toLanguageTag())
            put("timezone", TimeZone.getDefault().id)
            put("display_width_px", metrics.widthPixels)
            put("display_height_px", metrics.heightPixels)
            put("display_density_dpi", metrics.densityDpi)
            put("package_name", context.packageName)
        }.toString()
    }

    private fun clipboardGet(context: Context): String {
        val manager = context.getSystemService(ClipboardManager::class.java)
            ?: throw ToolException("Clipboard service unavailable")
        val text = onMain {
            val clip = manager.primaryClip ?: return@onMain null
            if (clip.itemCount == 0) null else clip.getItemAt(0).coerceToText(context)?.toString()
        }
        return text ?: throw ToolException(
            "Clipboard is empty or unavailable. Android may block reading the clipboard while the app is not in the foreground.",
        )
    }

    private fun clipboardSet(context: Context, text: String): String {
        val manager = context.getSystemService(ClipboardManager::class.java)
            ?: throw ToolException("Clipboard service unavailable")
        onMain { manager.setPrimaryClip(ClipData.newPlainText("OpenCode Local", text)) }
        return "Clipboard updated (${text.length} chars)"
    }

    private fun notificationsList(context: Context, args: JsonObject): String {
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        if (!enabled) {
            throw ToolException(
                "Notification access is not enabled. Open Settings → Notifications → Device & app notifications (or Notification access), enable OpenCode Local, then retry. " +
                    "You can open it with android_open_settings screen=notification_listener." + PERMISSION_HINT_SUFFIX,
            )
        }
        val service = AndroidNotificationListener.instance
            ?: throw ToolException("Notification listener is not connected yet. Enable notification access for OpenCode Local and reopen the app.")
        val limit = (args.int("limit") ?: 30).coerceIn(1, 100)
        val active = service.activeNotifications
        val list = if (active == null) emptyList() else active.toList()
        val items = list.sortedByDescending { it.postTime }.take(limit).map { sbn ->
            val extras = sbn.notification.extras
            buildJsonObject {
                put("package", sbn.packageName)
                put("id", sbn.id)
                put("post_time", sbn.postTime)
                put("ongoing", sbn.isOngoing)
                put("clearable", sbn.isClearable)
                extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.let { put("title", it) }
                extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.let { put("text", it) }
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.let { put("big_text", it) }
                extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.let { put("sub_text", it) }
                sbn.notification.category?.let { put("category", it) }
            }
        }
        return buildJsonObject {
            put("count", items.size)
            put("notifications", JsonArray(items))
        }.toString()
    }

    private fun notify(context: Context, title: String, text: String): String {
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)) {
            throw ToolException(
                "POST_NOTIFICATIONS permission is not granted. Allow notifications for OpenCode Local (open Settings → Apps → OpenCode Local → Permissions or run android_open_settings screen=app_details)." +
                    PERMISSION_HINT_SUFFIX,
            )
        }
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: throw ToolException("Notification service unavailable")
        val channelId = "android_tools"
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Android tools", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()
        val pending = PendingIntent.getActivity(
            context,
            0,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_local_server)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        val id = (System.currentTimeMillis() and 0x7fffffff).toInt()
        manager.notify(id, notification)
        return "Posted notification id=$id"
    }

    private fun appsList(context: Context, args: JsonObject): String {
        val query = args.str("query")?.trim()?.lowercase().orEmpty()
        val limit = (args.int("limit") ?: 50).coerceIn(1, 200)
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val entries = resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            Triple(pkg, label, ri.activityInfo?.name)
        }.distinctBy { it.first }
            .filter { query.isEmpty() || it.first.lowercase().contains(query) || it.second.lowercase().contains(query) }
            .sortedBy { it.second.lowercase() }
        return buildJsonObject {
            put("total", entries.size)
            put("apps", buildJsonArray {
                entries.take(limit).forEach { (pkg, label) ->
                    add(buildJsonObject {
                        put("package", pkg)
                        put("label", label)
                    })
                }
            })
        }.toString()
    }

    private fun openUrl(context: Context, url: String): String {
        val uri = Uri.parse(url)
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            throw ToolException("No activity can open URL: $url")
        }
        return "Opened $url"
    }

    private fun launchApp(context: Context, pkg: String): String {
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: throw ToolException("No launchable activity found for package: $pkg")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(launch)
        } catch (_: ActivityNotFoundException) {
            throw ToolException("Could not launch package: $pkg")
        }
        return "Launched $pkg"
    }

    private fun shareText(context: Context, args: JsonObject): String {
        val text = args.reqStr("text")
        val title = args.str("title")
        val pkg = args.str("package")?.takeIf { it.isNotBlank() }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        if (!title.isNullOrEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title)
        if (pkg != null) {
            send.setPackage(pkg)
            send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(send)
            } catch (_: ActivityNotFoundException) {
                throw ToolException("No activity can share text to package: $pkg")
            }
            return "Shared text via $pkg"
        }
        val chooser = Intent.createChooser(send, title ?: "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(chooser)
        } catch (_: ActivityNotFoundException) {
            throw ToolException("No share sheet available")
        }
        return "Share sheet opened"
    }

    private fun openSettings(context: Context, rawScreen: String): String {
        val screen = rawScreen.trim().lowercase()
        val intent = when (screen) {
            "app_details", "permissions" -> Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            )
            "app_notifications" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            "notification_listener" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "sound" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "battery" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "storage" -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            "nfc" -> Intent(Settings.ACTION_NFC_SETTINGS)
            "language" -> Intent(Settings.ACTION_LOCALE_SETTINGS)
            "date" -> Intent(Settings.ACTION_DATE_SETTINGS)
            "device_info" -> Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
            "default_apps" -> Intent(Settings.ACTION_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
        }
        return "Opened settings: $screen"
    }

    // ---------------------------------------------------------------------------------------
    // Media / vibration / TTS / torch
    // ---------------------------------------------------------------------------------------

    private fun streamFor(name: String?, audio: AudioManager): Int = when (name?.lowercase()) {
        "ring" -> AudioManager.STREAM_RING
        "notification" -> AudioManager.STREAM_NOTIFICATION
        "alarm" -> AudioManager.STREAM_ALARM
        "call", "voice_call" -> AudioManager.STREAM_VOICE_CALL
        "system" -> AudioManager.STREAM_SYSTEM
        else -> AudioManager.STREAM_MUSIC
    }

    private fun mediaControl(context: Context, args: JsonObject): String {
        val action = args.reqStr("action").lowercase()
        val audio = context.getSystemService(AudioManager::class.java)
            ?: throw ToolException("Audio service unavailable")
        val stream = streamFor(args.str("stream"), audio)
        try {
            when (action) {
                "play" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY)
                "pause" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PAUSE)
                "toggle" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "next" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT)
                "previous" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "volume_up" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "volume_down" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "mute" -> audio.setStreamVolume(stream, 0, 0)
                "unmute" -> {
                    val max = audio.getStreamMaxVolume(stream)
                    audio.setStreamVolume(stream, max / 2, 0)
                }
                "set_volume" -> {
                    val level = args.reqInt("level").coerceIn(0, 100)
                    val max = audio.getStreamMaxVolume(stream)
                    audio.setStreamVolume(stream, (max * level / 100f).toInt().coerceIn(0, max), 0)
                }
                else -> throw ToolException("Unknown media action: $action")
            }
        } catch (error: SecurityException) {
            throw ToolException("Audio control was refused: ${error.message ?: "SecurityException"}")
        }
        return "Media action '$action' done; stream=$stream volume=${audio.getStreamVolume(stream)}/${audio.getStreamMaxVolume(stream)}"
    }

    private fun dispatchMediaKey(audio: AudioManager, keyCode: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun vibrate(context: Context, rawDuration: Int): String {
        val duration = rawDuration.coerceIn(10, 5000)
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
        if (vibrator == null || !vibrator.hasVibrator()) throw ToolException("No vibrator available on this device")
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createOneShot(duration.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(duration.toLong())
        }
        return "Vibrated for ${duration}ms"
    }

    private object Tts {
        private val lock = Any()
        private var tts: TextToSpeech? = null
        private var initStarted = false
        private var initOk: Boolean? = null
        private val initLatch = CountDownLatch(1)

        private fun ensure(context: Context) {
            synchronized(lock) {
                if (initStarted) return
                initStarted = true
                onMain {
                    tts = TextToSpeech(context.applicationContext) { status ->
                        initOk = status == TextToSpeech.SUCCESS
                        initLatch.countDown()
                    }
                }
            }
        }

        fun speak(context: Context, text: String): String {
            ensure(context)
            if (!initLatch.await(10, TimeUnit.SECONDS)) {
                throw ToolException("TextToSpeech initialization timed out (is a TTS engine installed?)")
            }
            if (initOk != true) throw ToolException("TextToSpeech is not available on this device (status=$initOk)")
            val result = onMain {
                val engine = tts ?: return@onMain TextToSpeech.ERROR
                runCatching { engine.setLanguage(Locale.getDefault()) }
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "opencode-${System.currentTimeMillis()}")
            }
            if (result != TextToSpeech.SUCCESS) throw ToolException("TextToSpeech.speak failed (code=$result)")
            return "Speaking (${text.length} chars)"
        }

        fun stop(context: Context): String {
            ensure(context)
            runCatching { onMain { tts?.stop() } }
            return "Speech stopped"
        }
    }

    private fun torch(context: Context, on: Boolean): String {
        requirePermission(context, Manifest.permission.CAMERA, "CAMERA")
        val manager = context.getSystemService(CameraManager::class.java)
            ?: throw ToolException("Camera service unavailable")
        var chosen: String? = null
        for (id in manager.cameraIdList) {
            val chars = manager.getCameraCharacteristics(id)
            val flash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            if (flash) {
                chosen = id
                if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) break
            }
        }
        if (chosen == null) throw ToolException("No camera flash/torch available")
        manager.setTorchMode(chosen, on)
        return "Torch ${if (on) "on" else "off"}"
    }

    // ---------------------------------------------------------------------------------------
    // Contacts / SMS / calendar / location / permissions
    // ---------------------------------------------------------------------------------------

    private fun contactsSearch(context: Context, args: JsonObject): String {
        requirePermission(context, Manifest.permission.READ_CONTACTS, "READ_CONTACTS")
        val query = args.str("query")?.trim().orEmpty()
        val limit = (args.int("limit") ?: 20).coerceIn(1, 100)
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
        )
        val selection: String?
        val selectionArgs: Array<String>?
        if (query.isEmpty()) {
            selection = null
            selectionArgs = null
        } else {
            selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
            selectionArgs = arrayOf("%$query%", "%$query%")
        }
        val items = ArrayList<JsonObject>()
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
        )
        if (cursor != null) {
            try {
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                while (cursor.moveToNext() && items.size < limit) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val number = if (numberIdx >= 0) cursor.getString(numberIdx) else null
                    val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else null
                    items.add(buildJsonObject {
                        if (name != null) put("name", name)
                        if (number != null) put("number", number)
                        if (type != null) put("type", ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, type, "").toString())
                    })
                }
            } finally {
                cursor.close()
            }
        }
        return buildJsonObject { put("contacts", JsonArray(items)); put("count", items.size) }.toString()
    }

    private fun smsList(context: Context, args: JsonObject): String {
        requirePermission(context, Manifest.permission.READ_SMS, "READ_SMS")
        val limit = (args.int("limit") ?: 20).coerceIn(1, 100)
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
        )
        val items = ArrayList<JsonObject>()
        val cursor = context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            projection,
            null,
            null,
            "${Telephony.Sms.DATE} DESC",
        )
        if (cursor != null) {
            try {
                val addressIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                while (cursor.moveToNext() && items.size < limit) {
                    val address = if (addressIdx >= 0) cursor.getString(addressIdx) else null
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx) else null
                    val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else null
                    val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else null
                    items.add(buildJsonObject {
                        if (address != null) put("address", address)
                        if (body != null) put("body", body.take(1000))
                        if (date != null) put("date", Instant.ofEpochMilli(date).toString())
                        if (type != null) put("type", if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) "inbox" else if (type == Telephony.Sms.MESSAGE_TYPE_SENT) "sent" else type.toString())
                    })
                }
            } finally {
                cursor.close()
            }
        }
        return buildJsonObject { put("messages", JsonArray(items)); put("count", items.size) }.toString()
    }

    private fun smsSend(context: Context, address: String, text: String): String {
        requirePermission(context, Manifest.permission.SEND_SMS, "SEND_SMS")
        val manager = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        } ?: throw ToolException("SMS service unavailable")
        try {
            val parts = manager.divideMessage(text)
            if (parts.size <= 1) {
                manager.sendTextMessage(address, null, text, null, null)
            } else {
                manager.sendMultipartTextMessage(address, null, parts, null, null)
            }
        } catch (error: IllegalArgumentException) {
            throw ToolException("Invalid SMS destination or text: ${error.message}")
        }
        return "SMS sent to $address (${text.length} chars, ${runCatching { manager.divideMessage(text).size }.getOrDefault(1)} parts)"
    }

    private fun calendarEvents(context: Context, args: JsonObject): String {
        requirePermission(context, Manifest.permission.READ_CALENDAR, "READ_CALENDAR")
        val limit = (args.int("limit") ?: 20).coerceIn(1, 100)
        val now = System.currentTimeMillis()
        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DESCRIPTION,
        )
        val items = ArrayList<JsonObject>()
        val cursor = context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            "${CalendarContract.Events.DTEND} >= ?",
            arrayOf(now.toString()),
            "${CalendarContract.Events.DTSTART} ASC",
        )
        if (cursor != null) {
            try {
                val titleIdx = cursor.getColumnIndex(CalendarContract.Events.TITLE)
                val startIdx = cursor.getColumnIndex(CalendarContract.Events.DTSTART)
                val endIdx = cursor.getColumnIndex(CalendarContract.Events.DTEND)
                val locationIdx = cursor.getColumnIndex(CalendarContract.Events.EVENT_LOCATION)
                val descIdx = cursor.getColumnIndex(CalendarContract.Events.DESCRIPTION)
                while (cursor.moveToNext() && items.size < limit) {
                    val title = if (titleIdx >= 0) cursor.getString(titleIdx) else null
                    val start = if (startIdx >= 0) cursor.getLong(startIdx) else null
                    val end = if (endIdx >= 0) cursor.getLong(endIdx) else null
                    val location = if (locationIdx >= 0) cursor.getString(locationIdx) else null
                    val desc = if (descIdx >= 0) cursor.getString(descIdx) else null
                    items.add(buildJsonObject {
                        if (title != null) put("title", title)
                        if (start != null) put("start", Instant.ofEpochMilli(start).toString())
                        if (end != null) put("end", Instant.ofEpochMilli(end).toString())
                        if (!location.isNullOrEmpty()) put("location", location)
                        if (!desc.isNullOrEmpty()) put("description", desc.take(500))
                    })
                }
            } finally {
                cursor.close()
            }
        }
        return buildJsonObject { put("events", JsonArray(items)); put("count", items.size) }.toString()
    }

    @SuppressLint("MissingPermission") // checks fine/coarse above; getLastKnownLocation is also wrapped in runCatching
    private fun location(context: Context): String {
        val fine = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!fine && !coarse) {
            throw ToolException("Location permission is not granted. Grant ACCESS_FINE_LOCATION or ACCESS_COARSE_LOCATION." + PERMISSION_HINT_SUFFIX)
        }
        val manager = context.getSystemService(LocationManager::class.java)
            ?: throw ToolException("Location service unavailable")
        val providers = manager.getProviders(true)
        var best: Location? = providers.mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }.maxByOrNull { it.time }
        if (best == null && providers.isNotEmpty()) {
            val provider = providers.firstOrNull { it == LocationManager.GPS_PROVIDER }
                ?: providers.firstOrNull { it == LocationManager.NETWORK_PROVIDER }
                ?: providers.firstOrNull()
            if (provider != null) {
                val latch = CountDownLatch(1)
                val ref = AtomicReference<Location?>(null)
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        ref.set(location)
                        latch.countDown()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

                    override fun onProviderEnabled(provider: String) {}

                    override fun onProviderDisabled(provider: String) {}
                }
                try {
                    onMain { manager.requestSingleUpdate(provider, listener, Looper.getMainLooper()) }
                    latch.await(8, TimeUnit.SECONDS)
                } catch (_: SecurityException) {
                    throw ToolException("Location permission denied while requesting a fix")
                } finally {
                    runCatching { onMain { manager.removeUpdates(listener) } }
                }
                best = ref.get()
            }
        }
        val loc = best ?: throw ToolException(
            "No location fix available (location services may be off or no recent fix). Last known location list: providers=$providers",
        )
        return buildJsonObject {
            put("latitude", loc.latitude)
            put("longitude", loc.longitude)
            if (loc.hasAccuracy()) put("accuracy_m", loc.accuracy.toDouble())
            if (loc.hasAltitude()) put("altitude_m", loc.altitude)
            if (loc.hasSpeed()) put("speed_mps", loc.speed.toDouble())
            put("provider", loc.provider ?: "")
            put("time", Instant.ofEpochMilli(loc.time).toString())
        }.toString()
    }

    private fun permissionsStatus(context: Context): String {
        val permissions = listOf(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.CAMERA,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val notificationListener = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        val accessibility = AndroidAccessibilityService.instance != null
        return buildJsonObject {
            put("permissions", buildJsonObject {
                for (permission in permissions) {
                    put(permission.substringAfterLast('.'), hasPermission(context, permission))
                }
            })
            put("notification_listener_enabled", notificationListener)
            put("accessibility_service_connected", accessibility)
        }.toString()
    }

    // ---------------------------------------------------------------------------------------
    // Accessibility UI tools
    // ---------------------------------------------------------------------------------------

    private fun accessibilityService(): AndroidAccessibilityService =
        AndroidAccessibilityService.instance ?: throw ToolException(
            "Accessibility service is not enabled. Enable it in Settings → Accessibility → OpenCode Local (android_open_settings screen=accessibility), then retry.",
        )

    private fun uiDump(context: Context, args: JsonObject): String {
        val service = accessibilityService()
        val root = service.rootInActiveWindow ?: throw ToolException("No active window (accessibility service returned null root)")
        val limit = (args.int("limit") ?: 250).coerceIn(1, 600)
        val includeEmpty = args.bool("include_empty") ?: false
        val nodes = ArrayList<JsonObject>()
        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || nodes.size >= limit || depth > 25) return
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val text = node.text?.toString()?.takeIf { it.isNotEmpty() }
            val desc = node.contentDescription?.toString()?.takeIf { it.isNotEmpty() }
            val id = node.viewIdResourceName
            val clickable = node.isClickable
            val editable = node.isEditable
            val scrollable = node.isScrollable
            val checkable = node.isCheckable
            val focusable = node.isFocusable
            val focused = node.isFocused
            val informative = text != null || desc != null || id != null || clickable || editable || scrollable || checkable
            if (informative || includeEmpty) {
                nodes.add(buildJsonObject {
                    node.packageName?.toString()?.let { put("package", it) }
                    node.className?.toString()?.let { put("class", it) }
                    text?.let { put("text", it.take(300)) }
                    desc?.let { put("desc", it.take(300)) }
                    id?.let { put("id", it) }
                    put("bounds", JsonArray(listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).map { JsonPrimitive(it) }))
                    if (clickable) put("clickable", true)
                    if (editable) put("editable", true)
                    if (scrollable) put("scrollable", true)
                    if (checkable) {
                        put("checkable", true)
                        put("checked", node.isChecked)
                    }
                    if (focusable) put("focusable", true)
                    if (focused) put("focused", true)
                    if (!node.isEnabled) put("enabled", false)
                })
            }
            for (i in 0 until node.childCount) {
                if (nodes.size >= limit) break
                visit(node.getChild(i), depth + 1)
            }
        }
        visit(root, 0)
        return buildJsonObject {
            put("package", root.packageName?.toString() ?: "")
            put("count", nodes.size)
            put("nodes", JsonArray(nodes))
        }.toString()
    }

    private fun uiTap(x: Int, y: Int): String {
        val service = accessibilityService()
        val path = android.graphics.Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val ok = service.dispatchGesture(gesture, null, null)
        if (!ok) throw ToolException("Accessibility gesture was rejected (service not connected or another gesture in progress)")
        return "Tapped ($x, $y)"
    }

    private fun uiSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): String {
        val service = accessibilityService()
        val duration = durationMs.coerceIn(20, 3000).toLong()
        val path = android.graphics.Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        val ok = service.dispatchGesture(gesture, null, null)
        if (!ok) throw ToolException("Accessibility gesture was rejected (service not connected or another gesture in progress)")
        return "Swiped ($x1, $y1) → ($x2, $y2) in ${duration}ms"
    }

    private fun uiType(text: String): String {
        val service = accessibilityService()
        val root = service.rootInActiveWindow ?: throw ToolException("No active window")
        var target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (target == null || !target.isEditable) {
            target = findEditable(root, 0)
        }
        if (target == null) throw ToolException("No editable input field found on screen")
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        if (!ok) throw ToolException("Could not set text on the focused field")
        return "Entered ${text.length} characters"
    }

    private fun findEditable(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 25) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val found = findEditable(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    private fun schema(required: List<String> = emptyList(), properties: JsonObjectBuilder.() -> Unit = {}): JsonObject =
        buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { properties() })
            if (required.isNotEmpty()) {
                put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
            }
        }

    private fun stringProp(description: String, enum: List<String>? = null): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
        if (enum != null) put("enum", buildJsonArray { enum.forEach { add(JsonPrimitive(it)) } })
    }

    private fun intProp(description: String, minimum: Int? = null, maximum: Int? = null): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", description)
        if (minimum != null) put("minimum", minimum)
        if (maximum != null) put("maximum", maximum)
    }

    private fun booleanProp(description: String): JsonObject = buildJsonObject {
        put("type", "boolean")
        put("description", description)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.reqStr(key: String): String =
        str(key)?.takeIf { it.isNotBlank() } ?: throw ToolException("Missing required argument: $key")

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.reqInt(key: String): Int =
        int(key) ?: throw ToolException("Missing required integer argument: $key")

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.strList(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }
    }

    private fun hasPermission(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun requirePermission(context: Context, permission: String, label: String) {
        if (!hasPermission(context, permission)) {
            throw ToolException("Permission $label is not granted." + PERMISSION_HINT_SUFFIX)
        }
    }

    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        val result = AtomicReference<Any?>()
        val error = AtomicReference<Throwable?>()
        Handler(Looper.getMainLooper()).post {
            try {
                result.set(block())
            } catch (throwable: Throwable) {
                error.set(throwable)
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(8, TimeUnit.SECONDS)) throw ToolException("Timed out waiting for the main thread")
        error.get()?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result.get() as T
    }
}
