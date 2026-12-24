package ai.opencode.app.local

import ai.opencode.core.log.AppLog
import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A tiny loopback MCP (Model Context Protocol) server that runs inside the app process and exposes
 * Android phone tools to the local OpenCode server.
 *
 * OpenCode speaks MCP "Streamable HTTP" legacy revision (JSON-RPC 2.0 over POST /mcp):
 *   initialize -> notifications/initialized -> tools/list -> tools/call
 * The server is configured into the local OpenCode server through the OPENCODE_CONFIG_CONTENT
 * environment variable (a virtual config document), so PC config sync overwriting the user's
 * opencode.json never removes the `android` MCP server entry.
 *
 * Bound to 127.0.0.1 only and protected by a per-install random Bearer token.
 */
object AndroidMcpServer {
    const val SERVER_NAME = "android"
    private const val PREFS = "local_android_mcp"
    private const val KEY_TOKEN = "token"
    private const val KEY_PORT = "port"
    private const val PREFERRED_PORT = 4097

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val lock = Any()
    private val running = AtomicBoolean(false)

    @Volatile private var port: Int = 0
    @Volatile private var token: String = ""
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var appContext: Context? = null

    data class Handle(val port: Int, val token: String)

    /** Ensures the MCP server is listening. Idempotent within a process. */
    fun ensureStarted(context: Context): Handle = synchronized(lock) {
        val app = context.applicationContext
        appContext = app
        if (running.get() && port > 0 && token.isNotEmpty()) return Handle(port, token)

        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        token = prefs.getString(KEY_TOKEN, null)?.takeIf { it.length >= 24 } ?: generateToken().also {
            prefs.edit().putString(KEY_TOKEN, it).apply()
        }

        var socket: ServerSocket? = null
        var chosen = 0
        val candidates = listOf(PREFERRED_PORT) + (PREFERRED_PORT + 1..PREFERRED_PORT + 15)
        for (candidate in candidates) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), candidate), 50)
                socket = s
                chosen = candidate
                break
            } catch (_: Exception) {
                // Try the next loopback port.
            }
        }
        if (socket == null) {
            socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            chosen = socket.localPort
        }
        port = chosen
        serverSocket = socket
        prefs.edit().putInt(KEY_PORT, chosen).apply()
        running.set(true)

        Thread({ acceptLoop(socket) }, "android-mcp-server").apply {
            isDaemon = true
            start()
        }
        AppLog.app.info { "Android MCP server listening on 127.0.0.1:$port" }
        Handle(port, token)
    }

    /** JSON config document injected through OPENCODE_CONFIG_CONTENT for the local server. */
    fun configContent(): String {
        val p = port
        val t = token
        require(p > 0 && t.isNotEmpty()) { "AndroidMcpServer.ensureStarted must run first" }
        val document = buildJsonObject {
            put("mcp", buildJsonObject {
                put("servers", buildJsonObject {
                    put(SERVER_NAME, buildJsonObject {
                        put("type", "remote")
                        put("url", "http://127.0.0.1:$p/mcp")
                        put("headers", buildJsonObject { put("Authorization", "Bearer $t") })
                        put("oauth", false)
                        put("protocol", "legacy")
                        put("codemode", false)
                        put("timeout", buildJsonObject {
                            put("startup", 15_000)
                            put("catalog", 15_000)
                            put("execution", 60_000)
                        })
                    })
                })
            })
        }
        return document.toString()
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get() && !socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                if (!running.get() || socket.isClosed) break else continue
            }
            Thread({ handleClient(client) }, "android-mcp-client").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val requestLine = readHttpLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                respond(output, 400, "text/plain", "Bad request".toByteArray())
                return
            }
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')
            val headers = HashMap<String, String>()
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            if (path != "/mcp") {
                respond(output, 404, "text/plain", "Not found".toByteArray())
                return
            }
            val expectedAuth = "Bearer $token"
            if (headers["authorization"] != expectedAuth) {
                respond(output, 401, "application/json", """{"error":"unauthorized"}""".toByteArray())
                return
            }
            when (method) {
                "GET" -> respond(output, 405, "text/plain", ByteArray(0), "Allow: POST\r\n")
                "DELETE" -> respond(output, 204, "text/plain", ByteArray(0))
                "POST" -> {
                    val body = readBody(input, headers)
                    val context = appContext
                    if (context == null) {
                        respond(output, 503, "application/json", """{"error":"app context unavailable"}""".toByteArray())
                        return
                    }
                    val response = processPayload(body, context)
                    if (response == null) {
                        respond(output, 202, "text/plain", ByteArray(0))
                    } else {
                        respond(output, 200, "application/json", response.toString().toByteArray(Charsets.UTF_8))
                    }
                }
                else -> respond(output, 405, "text/plain", ByteArray(0), "Allow: POST\r\n")
            }
        } catch (_: Exception) {
            // A malformed or dropped connection must never take down the listener.
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun processPayload(body: ByteArray, context: Context): JsonElement? {
        val text = body.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) return errorResponse(JsonNull, -32700, "Empty body")
        val root = try {
            json.parseToJsonElement(text)
        } catch (_: Exception) {
            return errorResponse(JsonNull, -32700, "Parse error")
        }
        if (root is JsonArray) {
            val responses = root.mapNotNull { processMessage(it, context) }
            return if (responses.isEmpty()) null else JsonArray(responses)
        }
        return processMessage(root, context)
    }

    private fun processMessage(element: JsonElement, context: Context): JsonObject? {
        val request = element as? JsonObject ?: return errorResponse(JsonNull, -32600, "Invalid Request")
        val id = request["id"]
        val hasId = request.containsKey("id") && id != null
        val method = (request["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return if (hasId) errorResponse(id, -32600, "Invalid Request") else null
        val params = request["params"] as? JsonObject
        // Notifications (no id) must not receive a JSON-RPC response.
        if (!hasId) return null
        return try {
            val result: JsonElement = when (method) {
                "initialize" -> initializeResult(params)
                "ping" -> JsonObject(emptyMap())
                "tools/list" -> toolsListResult()
                "tools/call" -> toolsCallResult(context, params)
                "resources/list" -> buildJsonObject { put("resources", JsonArray(emptyList())) }
                "prompts/list" -> buildJsonObject { put("prompts", JsonArray(emptyList())) }
                else -> return errorResponse(id, -32601, "Method not found: $method")
            }
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id!!)
                put("result", result)
            }
        } catch (error: Exception) {
            errorResponse(id, -32603, error.message ?: "Internal error")
        }
    }

    private fun initializeResult(params: JsonObject?): JsonObject {
        val requested = (params?.get("protocolVersion") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val supported = setOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        val protocolVersion = requested?.takeIf { it in supported } ?: "2025-11-25"
        return buildJsonObject {
            put("protocolVersion", protocolVersion)
            put("capabilities", buildJsonObject {
                put("tools", buildJsonObject { put("listChanged", false) })
            })
            put("serverInfo", buildJsonObject {
                put("name", "android-local")
                put("title", "Android Local Tools")
                put("version", "1.0.0")
            })
            put("instructions", "Tools that let the agent inspect and control the Android phone (device info, clipboard, notifications, media, apps, settings, accessibility UI, contacts/SMS/calendar/location with permissions).")
        }
    }

    private fun toolsListResult(): JsonObject = buildJsonObject {
        put("tools", buildJsonArray {
            for (tool in AndroidTools.definitions) {
                add(buildJsonObject {
                    put("name", tool.name)
                    val description = if (ToolConfirmation.requiresConfirmation(tool.name)) {
                        tool.description + " Requires user confirmation in the app before it runs (unless allowed for the session or disabled in Settings)."
                    } else tool.description
                    put("description", description)
                    put("inputSchema", tool.inputSchema)
                })
            }
        })
    }

    private fun toolsCallResult(context: Context, params: JsonObject?): JsonObject {
        val name = (params?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return toolResult("Missing tool name", isError = true)
        val arguments = params?.get("arguments") as? JsonObject ?: JsonObject(emptyMap())
        val outcome = AndroidTools.call(context, name, arguments)
        return toolResult(outcome.text, outcome.isError)
    }

    private fun toolResult(text: String, isError: Boolean): JsonObject = buildJsonObject {
        put("content", buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", text)
            })
        })
        put("isError", isError)
    }

    private fun errorResponse(id: JsonElement?, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }

    private fun readHttpLine(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (bytes.size() == 0) null else bytes.toString(Charsets.UTF_8.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.write(b)
            if (bytes.size() > 16 * 1024) return null
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
        val transferEncoding = headers["transfer-encoding"]?.lowercase().orEmpty()
        if (transferEncoding.contains("chunked")) {
            val out = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readHttpLine(input) ?: break
                val size = sizeLine.trim().substringBefore(';').toIntOrNull(16) ?: break
                if (size == 0) {
                    // Consume trailer lines until empty line.
                    while (true) {
                        val trailer = readHttpLine(input) ?: break
                        if (trailer.isEmpty()) break
                    }
                    break
                }
                val chunk = ByteArray(size)
                var read = 0
                while (read < size) {
                    val n = input.read(chunk, read, size - read)
                    if (n == -1) break
                    read += n
                }
                out.write(chunk, 0, read)
                readHttpLine(input) // trailing CRLF after chunk
                if (out.size() > 8 * 1024 * 1024) break
            }
            return out.toByteArray()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length <= 0) return ByteArray(0)
        val bytes = ByteArray(length.coerceAtMost(8 * 1024 * 1024))
        var read = 0
        while (read < bytes.size) {
            val n = input.read(bytes, read, bytes.size - read)
            if (n == -1) break
            read += n
        }
        return if (read == bytes.size) bytes else bytes.copyOf(read)
    }

    private fun respond(
        output: BufferedOutputStream,
        status: Int,
        contentType: String,
        body: ByteArray,
        extraHeaders: String = "",
    ) {
        val reason = when (status) {
            200 -> "OK"
            202 -> "Accepted"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            503 -> "Service Unavailable"
            else -> "Response"
        }
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            if (body.isNotEmpty()) append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append(extraHeaders)
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }
}
