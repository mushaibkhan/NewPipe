package org.schabi.newpipe.cast.proxy

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.schabi.newpipe.DownloaderImpl

/**
 * Embedded local HTTP proxy server for direct casting to Chromecast / Android TV.
 *
 * <p>Bypasses Google Cast Default Media Receiver CORS/403 restrictions on {@code googlevideo.com}
 * URLs by serving a dynamic MPEG-DASH manifest and proxying audio/video byte streams with proper
 * Range headers and permissive CORS headers.</p>
 */
class CastMediaProxyServer(
    private val port: Int = DEFAULT_PORT,
    private val httpClient: OkHttpClient? = null
) {

    private val isRunning = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()

    @Volatile
    var targetHost: InetAddress? = null

    @Volatile
    private var videoUrl: String? = null

    @Volatile
    private var audioUrl: String? = null

    @Volatile
    private var durationSec: Long = 0L

    @Volatile
    private var videoWidth: Int = 1920

    @Volatile
    private var videoHeight: Int = 1080

    @Volatile
    private var audioMimeType: String = "audio/mpeg"

    val boundPort: Int
        get() = serverSocket?.localPort ?: port

    companion object {
        private const val TAG = "CastMediaProxyServer"
        const val DEFAULT_PORT = 8998
        private const val BUFFER_SIZE = 64 * 1024
    }

    /**
     * Starts listening for TV requests.
     */
    @Synchronized
    fun start() {
        if (isRunning.get()) return

        try {
            val sSocket = ServerSocket(port, 50, InetAddress.getByName("0.0.0.0"))
            serverSocket = sSocket
            isRunning.set(true)

            executor.execute {
                while (isRunning.get() && !sSocket.isClosed) {
                    try {
                        val clientSocket = sSocket.accept()
                        executor.execute { handleClient(clientSocket) }
                    } catch (e: Exception) {
                        if (!isRunning.get() || sSocket.isClosed) break
                        Log.w(TAG, "Socket accept error: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start proxy server: ${e.message}", e)
        }
    }

    /**
     * Configures the active media stream representations and returns the target URL to load.
     */
    fun setMediaStreams(
        videoStreamUrl: String,
        audioStreamUrl: String?,
        durationSeconds: Long,
        width: Int = 1920,
        height: Int = 1080
    ): String {
        this.videoUrl = videoStreamUrl
        this.audioUrl = audioStreamUrl
        this.durationSec = durationSeconds
        this.videoWidth = if (width > 0) width else 1920
        this.videoHeight = if (height > 0) height else 1080

        val base = getBaseUrl()
        return if (!audioStreamUrl.isNullOrEmpty()) {
            "$base/manifest.mpd"
        } else {
            "$base/stream/video"
        }
    }

    /**
     * Configures standalone audio-only stream proxying and returns the target URL to load.
     */
    fun setAudioStream(
        audioStreamUrl: String,
        durationSeconds: Long,
        mimeType: String = "audio/mpeg"
    ): String {
        this.videoUrl = null
        this.audioUrl = audioStreamUrl
        this.durationSec = durationSeconds
        this.audioMimeType = mimeType

        val base = getBaseUrl()
        return "$base/stream/audio"
    }

    /**
     * Resolves the device's local IPv4 Wi-Fi address for TV access.
     * If [targetHost] is provided, uses routing table probe to match the outbound interface.
     */
    fun getLocalIpAddress(targetHost: InetAddress? = null): String {
        if (targetHost != null) {
            try {
                java.net.DatagramSocket().use { socket ->
                    socket.connect(targetHost, 8009)
                    val localAddr = socket.localAddress
                    if (!localAddr.isLoopbackAddress && localAddr is Inet4Address) {
                        val host = localAddr.hostAddress
                        if (!host.isNullOrEmpty() && host != "0.0.0.0") {
                            return host
                        }
                    }
                }
            } catch (ignored: Exception) {
            }
        }

        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
            // First pass: Prioritize Wi-Fi and Ethernet interfaces
            val wifiInterfaces = interfaces.filter { iface ->
                iface.isUp && !iface.isLoopback && (
                    iface.name.startsWith("wlan") ||
                        iface.name.startsWith("eth") || iface.name.startsWith("ap")
                    )
            }
            for (iface in wifiInterfaces) {
                for (addr in iface.inetAddresses.toList()) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val host = addr.hostAddress
                        if (!host.isNullOrEmpty() && host != "0.0.0.0") return host
                    }
                }
            }

            // Second pass: Any non-cellular, non-loopback IPv4 interface
            for (iface in interfaces) {
                if (iface.isLoopback || !iface.isUp || iface.name.startsWith("rmnet") ||
                    iface.name.startsWith("dummy") || iface.name.startsWith("tun")
                ) {
                    continue
                }
                for (addr in iface.inetAddresses.toList()) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val host = addr.hostAddress
                        if (!host.isNullOrEmpty()) return host
                    }
                }
            }
        } catch (ignored: Exception) {
        }
        return "127.0.0.1"
    }

    fun getBaseUrl(): String {
        val ip = getLocalIpAddress(targetHost)
        return "http://$ip:$boundPort"
    }

    /**
     * Stops the proxy server and frees all resources.
     */
    @Synchronized
    fun stop() {
        if (!isRunning.getAndSet(false)) return

        try {
            serverSocket?.close()
        } catch (ignored: Exception) {
        } finally {
            serverSocket = null
            videoUrl = null
            audioUrl = null
            audioMimeType = "audio/mpeg"
            targetHost = null
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 15000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            val reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8))

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0].uppercase()
            val path = parts[1]

            val headers = mutableMapOf<String, String>()
            var headerLine: String? = reader.readLine()
            while (!headerLine.isNullOrEmpty()) {
                val colonIdx = headerLine.indexOf(':')
                if (colonIdx > 0) {
                    val key = headerLine.substring(0, colonIdx).trim().lowercase()
                    val value = headerLine.substring(colonIdx + 1).trim()
                    headers[key] = value
                }
                headerLine = reader.readLine()
            }

            if (method == "OPTIONS") {
                sendOptionsResponse(output)
                return
            }

            when {
                path.startsWith("/manifest.mpd") -> {
                    sendManifestResponse(output)
                }

                path.startsWith("/stream/video") -> {
                    val target = videoUrl
                    if (target != null) {
                        proxyUpstream(method, target, headers, output)
                    } else {
                        sendNotFound(output)
                    }
                }

                path.startsWith("/stream/audio") -> {
                    val target = audioUrl
                    if (target != null) {
                        proxyUpstream(method, target, headers, output)
                    } else {
                        sendNotFound(output)
                    }
                }

                else -> sendNotFound(output)
            }
        } catch (e: Exception) {
            // Socket errors during client disconnects or aborts are expected
        } finally {
            try {
                socket.close()
            } catch (ignored: Exception) {
            }
        }
    }

    private fun sendOptionsResponse(output: OutputStream) {
        val writer = PrintWriter(output, false)
        writer.print("HTTP/1.1 200 OK\r\n")
        writer.print("Access-Control-Allow-Origin: *\r\n")
        writer.print("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
        writer.print("Access-Control-Allow-Headers: *\r\n")
        writer.print("Content-Length: 0\r\n")
        writer.print("\r\n")
        writer.flush()
    }

    private fun sendManifestResponse(output: OutputStream) {
        val base = getBaseUrl()
        val xml = DashManifestGenerator.generateMpd(
            videoUrl = "$base/stream/video",
            videoMime = "video/mp4",
            videoCodec = "avc1.640028",
            videoBitrate = 4000000L,
            width = videoWidth,
            height = videoHeight,
            audioUrl = "$base/stream/audio",
            audioMime = "audio/mp4",
            audioCodec = "mp4a.40.2",
            audioBitrate = 128000L,
            durationSeconds = durationSec
        )
        val xmlBytes = xml.toByteArray(StandardCharsets.UTF_8)

        val writer = PrintWriter(output, false)
        writer.print("HTTP/1.1 200 OK\r\n")
        writer.print("Content-Type: application/dash+xml\r\n")
        writer.print("Content-Length: ${xmlBytes.size}\r\n")
        writer.print("Access-Control-Allow-Origin: *\r\n")
        writer.print("Connection: close\r\n")
        writer.print("\r\n")
        writer.flush()
        output.write(xmlBytes)
        output.flush()
    }

    private fun proxyUpstream(
        method: String,
        targetUrl: String,
        clientHeaders: Map<String, String>,
        output: OutputStream
    ) {
        val client = httpClient ?: DownloaderImpl.getInstance()?.client ?: OkHttpClient()
        val requestBuilder = Request.Builder().url(targetUrl)

        clientHeaders["range"]?.let {
            requestBuilder.header("Range", it)
        }
        val userAgent = DownloaderImpl.USER_AGENT
        if (!userAgent.isNullOrEmpty()) {
            requestBuilder.header("User-Agent", userAgent)
        }

        var response: Response? = null
        try {
            response = client.newCall(requestBuilder.build()).execute()
            val code = response.code
            val statusMessage = response.message.ifEmpty { if (code == 206) "Partial Content" else "OK" }

            val writer = PrintWriter(output, false)
            writer.print("HTTP/1.1 $code $statusMessage\r\n")
            writer.print("Access-Control-Allow-Origin: *\r\n")
            writer.print("Access-Control-Allow-Headers: *\r\n")
            writer.print("Accept-Ranges: bytes\r\n")

            val declaredType = response.header("Content-Type") ?: if (targetUrl == audioUrl) audioMimeType else "video/mp4"
            writer.print("Content-Type: $declaredType\r\n")
            response.header("Content-Length")?.let { writer.print("Content-Length: $it\r\n") }
            response.header("Content-Range")?.let { writer.print("Content-Range: $it\r\n") }

            writer.print("Connection: close\r\n")
            writer.print("\r\n")
            writer.flush()

            if (method == "GET") {
                response.body.byteStream().use { stream ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var read: Int
                    while (stream.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
        } finally {
            response?.close()
        }
    }

    private fun sendNotFound(output: OutputStream) {
        val writer = PrintWriter(output, false)
        writer.print("HTTP/1.1 404 Not Found\r\n")
        writer.print("Access-Control-Allow-Origin: *\r\n")
        writer.print("Content-Length: 0\r\n")
        writer.print("\r\n")
        writer.flush()
    }
}
