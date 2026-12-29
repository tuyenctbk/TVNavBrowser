package com.tdpham.navitvbrowser.companion

import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight, dependency-free local Wi-Fi HTTP server that lets users scan a QR code on
 * the TV and send URLs, search queries, page text inputs, and remote actions from their phone.
 *
 * Security & lifecycle guarantees:
 * - Requires a fresh 128-bit per-session random token embedded in the QR code URL.
 * - Strict 8 KB body cap and 5-second socket read timeout per client.
 * - Runs only when explicitly started by the user and shuts down cleanly on stop/destroy.
 */
class PhoneCompanionServer(
    private val pageInfoProvider: () -> Pair<String, String>,
    private val onCommandReceived: (PhoneCompanionProtocol.CompanionCommand) -> Unit,
    private val onClientActivity: (requestCount: Int) -> Unit,
    private val searchEngineProvider: () -> com.tdpham.navitvbrowser.util.SearchEngine = {
        com.tdpham.navitvbrowser.util.SearchEngine.DEFAULT
    },
    private val strings: PhoneCompanionProtocol.CompanionStrings = PhoneCompanionProtocol.CompanionStrings()
) {

    data class SessionInfo(
        val ipAddress: String,
        val port: Int,
        val token: String
    ) {
        val qrUrl: String get() = "http://$ipAddress:$port/?t=$token"
        val displayUrl: String get() = "http://$ipAddress:$port"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val activityCount = AtomicInteger(0)
    private val activeClients: MutableSet<Socket> =
        Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var currentSession: SessionInfo? = null

    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    val isRunning: Boolean
        get() = running.get() && currentSession != null

    val sessionInfo: SessionInfo?
        get() = currentSession

    val clientRequestCount: Int
        get() = activityCount.get()

    @Synchronized
    fun start(): SessionInfo? {
        if (isRunning) return currentSession

        val localIp = findLocalIpv4Address() ?: return null
        val socket = openServerSocket(localIp) ?: return null
        val token = PhoneCompanionProtocol.generateSessionToken()
        val info = SessionInfo(ipAddress = localIp, port = socket.localPort, token = token)

        serverSocket = socket
        currentSession = info
        activityCount.set(0)
        running.set(true)

        val pool = ThreadPoolExecutor(
            4,
            4,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(16),
            ThreadPoolExecutor.AbortPolicy()
        )
        workerPool = pool

        acceptThread = Thread({
            while (running.get() && !socket.isClosed && serverSocket === socket) {
                var client: Socket? = null
                try {
                    client = socket.accept()
                    val accepted = client
                    activeClients.add(accepted)
                    pool.execute { handleClient(accepted, info.token) }
                } catch (_: Exception) {
                    if (client != null) {
                        activeClients.remove(client)
                        try {
                            client.close()
                        } catch (_: Exception) {
                        }
                    }
                    if (!running.get() || socket.isClosed || serverSocket !== socket) break
                }
            }
        }, "PhoneCompanionAccept").apply {
            isDaemon = true
            start()
        }

        return info
    }

    @Synchronized
    fun stop() {
        running.set(false)
        currentSession = null
        mainHandler.removeCallbacksAndMessages(null)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        val clientsSnapshot = activeClients.toList()
        activeClients.clear()
        clientsSnapshot.forEach { socket ->
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
        try {
            workerPool?.shutdownNow()
        } catch (_: Exception) {
        }
        workerPool = null
        acceptThread = null
    }

    private fun openServerSocket(localIp: String): ServerSocket? {
        val bindAddr = try {
            InetAddress.getByName(localIp)
        } catch (_: Exception) {
            return null
        }
        return try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindAddr, PREFERRED_PORT))
            }
        } catch (_: Exception) {
            try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindAddr, 0))
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun isSessionActive(expectedToken: String): Boolean {
        return running.get() && currentSession?.token == expectedToken
    }

    private fun handleClient(client: Socket, expectedToken: String) {
        try {
            if (!isSessionActive(expectedToken)) return
            client.soTimeout = SOCKET_TIMEOUT_MS
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()

            val request = PhoneCompanionProtocol.readHttpRequest(
                input = input,
                timeoutMs = SOCKET_TIMEOUT_MS.toLong(),
                onUpdateSocketTimeout = { remainingMs ->
                    client.soTimeout = remainingMs.coerceIn(1, SOCKET_TIMEOUT_MS)
                }
            )
            if (request == null) {
                writeResponse(output, 400, "Bad Request", "text/plain; charset=utf-8", "Bad Request")
                return
            }

            if (!isSessionActive(expectedToken)) return

            when {
                request.method == "GET" && (request.path == "/" || request.path == "/index.html") -> {
                    val provided = request.queryParams["t"] ?: request.headers[PhoneCompanionProtocol.TOKEN_HEADER]
                    if (!PhoneCompanionProtocol.isValidToken(expectedToken, provided)) {
                        writeResponse(output, 403, "Forbidden", "text/plain; charset=utf-8", strings.srvInvalidQr)
                        return
                    }
                    val (title, url) = pageInfoProvider()
                    val html = PhoneCompanionProtocol.buildCompanionHtml(expectedToken, title, url, strings)
                    notifyClientActivity(expectedToken)
                    writeResponse(output, 200, "OK", "text/html; charset=utf-8", html)
                }

                request.method == "GET" && request.path == "/status" -> {
                    val provided = request.queryParams["t"] ?: request.headers[PhoneCompanionProtocol.TOKEN_HEADER]
                    if (!PhoneCompanionProtocol.isValidToken(expectedToken, provided)) {
                        writeResponse(
                            output,
                            403,
                            "Forbidden",
                            "application/json; charset=utf-8",
                            PhoneCompanionProtocol.buildJsonResponse(false, strings.srvUnauthorized)
                        )
                        return
                    }
                    val (title, url) = pageInfoProvider()
                    val json = PhoneCompanionProtocol.buildJsonResponse(
                        ok = true,
                        message = strings.srvConnected,
                        extraFields = mapOf("title" to title, "url" to url)
                    )
                    writeResponse(output, 200, "OK", "application/json; charset=utf-8", json)
                }

                request.method == "POST" && request.path == "/api/command" -> {
                    val params = PhoneCompanionProtocol.parseQueryString(request.body)
                    val provided = request.headers[PhoneCompanionProtocol.TOKEN_HEADER] ?: params["token"]
                    if (!PhoneCompanionProtocol.isValidToken(expectedToken, provided)) {
                        writeResponse(
                            output,
                            403,
                            "Forbidden",
                            "application/json; charset=utf-8",
                            PhoneCompanionProtocol.buildJsonResponse(false, strings.srvInvalidSession)
                        )
                        return
                    }
                    val command = PhoneCompanionProtocol.parseCommand(params, searchEngineProvider())
                    if (command == null) {
                        writeResponse(
                            output,
                            400,
                            "Bad Request",
                            "application/json; charset=utf-8",
                            PhoneCompanionProtocol.buildJsonResponse(false, strings.srvInvalidCommand)
                        )
                        return
                    }
                    if (!isSessionActive(expectedToken)) return
                    notifyClientActivity(expectedToken)
                    mainHandler.post {
                        if (isSessionActive(expectedToken)) {
                            onCommandReceived(command)
                        }
                    }
                    val replyMessage = when (command) {
                        is PhoneCompanionProtocol.CompanionCommand.OpenUrl ->
                            if (command.openInNewTab) strings.srvOpenedNewTab else strings.srvOpenedOnTv
                        is PhoneCompanionProtocol.CompanionCommand.TypeText -> strings.srvSentText
                        is PhoneCompanionProtocol.CompanionCommand.RemoteAction -> strings.srvRemoteSent
                    }
                    writeResponse(
                        output,
                        200,
                        "OK",
                        "application/json; charset=utf-8",
                        PhoneCompanionProtocol.buildJsonResponse(true, replyMessage)
                    )
                }

                else -> {
                    writeResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "Not Found")
                }
            }
        } catch (_: Exception) {
        } finally {
            activeClients.remove(client)
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun notifyClientActivity(expectedToken: String) {
        if (!isSessionActive(expectedToken)) return
        val count = activityCount.incrementAndGet()
        mainHandler.post {
            if (isSessionActive(expectedToken)) {
                onClientActivity(count)
            }
        }
    }

    private fun writeResponse(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        contentType: String,
        body: String
    ) {
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("Content-Security-Policy: default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        output.write(bodyBytes)
        output.flush()
    }

    companion object {
        private const val PREFERRED_PORT = 8765
        private const val SOCKET_TIMEOUT_MS = 5000

        /**
         * Resolves the best local IPv4 address for LAN Wi-Fi/Ethernet pairing,
         * prioritizing wlan/eth site-local addresses (192.168.x.x, 10.x.x.x, 172.16-31.x.x).
         */
        fun findLocalIpv4Address(): String? {
            return try {
                val candidates = mutableListOf<Pair<Int, String>>()
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                    val name = nif.name.lowercase()
                    val ifacePriority = when {
                        name.startsWith("wlan") || name.startsWith("wifi") -> 0
                        name.startsWith("eth") || name.startsWith("en") -> 1
                        name.startsWith("tun") || name.startsWith("ppp") -> 4
                        else -> 2
                    }
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            val sitePriority = if (addr.isSiteLocalAddress) 0 else 10
                            candidates.add((ifacePriority + sitePriority) to ip)
                        }
                    }
                }
                candidates.minByOrNull { it.first }?.second
            } catch (_: Exception) {
                null
            }
        }
    }
}
