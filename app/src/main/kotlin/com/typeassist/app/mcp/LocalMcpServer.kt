package com.typeassist.app.mcp

import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Lightweight embedded HTTP/1.1 server for local MCP & REST control using only JDK stdlib
 * (zero extra Gradle dependencies, F-Droid friendly).
 */
class LocalMcpServer {

    companion object {
        private const val TAG = "TypeAssistMcpServer"
        private const val MAX_BODY_BYTES = 262_144
        private const val MAX_HEADER_BYTES = 16_384
        private const val SOCKET_TIMEOUT_MS = 5000

        fun getLocalIpv4Addresses(): List<String> {
            val out = mutableListOf<String>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            addr.hostAddress?.let { out.add(it) }
                        }
                    }
                }
            } catch (_: Exception) {
                // Ignore interface enumeration failures
            }
            return out
        }
    }

    @Volatile private var running = false
    @Volatile private var activePort = -1
    @Volatile private var activeBindAll = false
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    fun isRunning(): Boolean = running

    fun matchesConfig(port: Int, bindAll: Boolean): Boolean {
        return running && activePort == port && activeBindAll == bindAll
    }

    @Synchronized
    fun start(
        port: Int,
        bindAll: Boolean,
        tokenProvider: () -> String,
        store: LocalMcpProtocol.ConfigStore
    ) {
        val safePort = port.coerceIn(1024, 65535)
        if (matchesConfig(safePort, bindAll)) return
        stop()

        val bindAddr = if (bindAll) {
            InetAddress.getByName("0.0.0.0")
        } else {
            InetAddress.getByName("127.0.0.1")
        }

        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(bindAddr, safePort))

        serverSocket = socket
        activePort = safePort
        activeBindAll = bindAll
        running = true
        workerPool = Executors.newFixedThreadPool(4)

        acceptThread = Thread({
            Log.i(TAG, "Local MCP server listening on ${bindAddr.hostAddress}:$safePort")
            while (running) {
                try {
                    val client = socket.accept()
                    workerPool?.execute { handleClient(client, tokenProvider, store) }
                } catch (_: SocketException) {
                    if (running) Log.w(TAG, "Accept socket closed unexpectedly")
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "Accept error: ${e.message}")
                }
            }
        }, "typeassist-mcp-accept").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
        workerPool?.shutdownNow()
        workerPool = null
        activePort = -1
        activeBindAll = false
    }

    private fun handleClient(
        socket: Socket,
        tokenProvider: () -> String,
        store: LocalMcpProtocol.ConfigStore
    ) {
        socket.use { client ->
            try {
                client.soTimeout = SOCKET_TIMEOUT_MS
                val input = BufferedInputStream(client.getInputStream())
                val headerBytes = readUntilHeaderEnd(input) ?: return
                val headerText = String(headerBytes, StandardCharsets.ISO_8859_1)
                val lines = headerText.split("\r\n")
                if (lines.isEmpty()) return

                val requestLineParts = lines[0].split(" ")
                if (requestLineParts.size < 2) {
                    writeHttpReply(client, LocalMcpProtocol.HttpReply(400, """{"error":"Bad request"}"""))
                    return
                }
                val method = requestLineParts[0].trim()
                val rawPath = requestLineParts[1].trim()

                val headers = mutableMapOf<String, String>()
                for (i in 1 until lines.size) {
                    val colon = lines[i].indexOf(':')
                    if (colon > 0) {
                        val k = lines[i].substring(0, colon).trim().lowercase()
                        val v = lines[i].substring(colon + 1).trim()
                        headers[k] = v
                    }
                }

                val contentLength = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                if (contentLength > MAX_BODY_BYTES) {
                    writeHttpReply(client, LocalMcpProtocol.HttpReply(413, """{"error":"Payload too large"}"""))
                    return
                }

                val body = if (contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val n = input.read(buf, readTotal, contentLength - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    String(buf, 0, readTotal, StandardCharsets.UTF_8)
                } else {
                    ""
                }

                val reply = LocalMcpProtocol.handleHttpRequest(
                    method = method,
                    rawPath = rawPath,
                    authHeader = headers["authorization"],
                    body = body,
                    expectedToken = tokenProvider(),
                    store = store
                )
                writeHttpReply(client, reply)
            } catch (e: Exception) {
                Log.w(TAG, "Client handling error: ${e.message}")
            }
        }
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        val target = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            if (b.toByte() == target[matched]) {
                matched++
                if (matched == target.size) return out.toByteArray()
            } else {
                matched = if (b.toByte() == target[0]) 1 else 0
            }
        }
        return null
    }

    private fun writeHttpReply(socket: Socket, reply: LocalMcpProtocol.HttpReply) {
        val bodyBytes = reply.body.toByteArray(StandardCharsets.UTF_8)
        val reason = when (reply.status) {
            200 -> "OK"
            202 -> "Accepted"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            else -> "OK"
        }
        val header = buildString {
            append("HTTP/1.1 ").append(reply.status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(reply.contentType).append("\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Authorization, Content-Type\r\n")
            append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = socket.getOutputStream()
        out.write(header.toByteArray(StandardCharsets.ISO_8859_1))
        if (bodyBytes.isNotEmpty()) {
            out.write(bodyBytes)
        }
        out.flush()
    }
}
