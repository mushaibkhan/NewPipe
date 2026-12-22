package org.schabi.newpipe.cast.driver.chromecast

import android.os.Handler
import android.os.Looper
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.cast.driver.lounge.LoungeSession
import org.schabi.newpipe.cast.model.CastDevice
import org.schabi.newpipe.cast.model.CastDeviceType
import org.schabi.newpipe.cast.model.CastPlayerState
import org.schabi.newpipe.cast.session.CastSession
import org.schabi.newpipe.cast.session.CastStateListener
import org.schabi.newpipe.cast.util.CastUtils

/**
 * Manages an active TLS socket session with a Google Cast device over the Cast V2 protocol.
 *
 * <h3>Connection & Protocol Architecture:</h3>
 * <ul>
 *   <li><b>Transport Layer</b>: TLS socket connected to port 8009. Uses a custom
 *       {@link X509TrustManager} because Chromecast devices present Google Cast root certs
 *       or self-signed device certificates.</li>
 *   <li><b>Heartbeat Mechanism</b>: Background daemon transmits {@code PING} every 5 seconds on
 *       {@code urn:x-cast:com.google.cast.tp.heartbeat} to prevent device-side socket timeouts.</li>
 *   <li><b>Receiver Control</b>: Interacts with {@code receiver-0} over
 *       {@code urn:x-cast:com.google.cast.receiver} to launch applications:
 *       <ul>
 *         <li>{@code CC1AD845}: Default Media Receiver for direct MP4/HLS streaming.</li>
 *         <li>{@code 233637DE}: YouTube on TV receiver.</li>
 *       </ul>
 *   </li>
 *   <li><b>Media Namespace</b>: Issues {@code LOAD}, {@code PLAY}, {@code PAUSE}, and {@code SEEK}
 *       payloads to {@code urn:x-cast:com.google.cast.media} and parses {@code MEDIA_STATUS}
 *       events.</li>
 * </ul>
 *
 * <h3>Threading Model:</h3>
 * <p>Socket I/O executes on dedicated background threads (read loop and heartbeat loop).
 * All UI state transitions are posted to the Android main thread via {@link Handler}.</p>
 *
 * @see CastMessageWire
 * @see <a href="https://developers.google.com/cast/docs/reference/messages">Cast Messages Reference</a>
 */
class CastChannelSession(
    override val device: CastDevice,
    private val listener: CastStateListener,
    private val context: android.content.Context? = null
) : CastSession {

    private val isConnected = AtomicBoolean(false)
    private val requestId = AtomicInteger(1)
    private var sslSocket: SSLSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null

    private var activeAppId: String? = null
    private var transportId: String? = null
    private var activeScreenId: String? = null
    private var loungeBridgeSession: LoungeSession? = null

    @Volatile
    private var mediaSessionId: Long = 0L

    @Volatile
    private var pendingSeekPositionMs: Long? = null

    private var currentPositionMs: Long = 0L
    private var durationMs: Long = 0L
    private var playerState = CastPlayerState.IDLE

    private val mainHandler = Handler(Looper.getMainLooper())
    private val writeExecutor = Executors.newSingleThreadExecutor()
    private var readThread: Thread? = null
    private var heartbeatThread: Thread? = null
    private var pendingMediaLoad: MediaLoadRequest? = null
    private var lastMediaRequest: MediaLoadRequest? = null

    private data class MediaLoadRequest(
        val streamUrl: String,
        val title: String,
        val artist: String?,
        val thumbnailUrl: String?,
        val startPositionMs: Long,
        val youtubeVideoId: String? = null
    )

    companion object {
        private const val SENDER_ID = "sender-0"
        private const val RECEIVER_ID = "receiver-0"
        private const val APP_ID_DEFAULT_MEDIA_RECEIVER = "CC1AD845"
        private const val APP_ID_YOUTUBE = "233637DE"

        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_YOUTUBE_MDX = "urn:x-cast:com.google.youtube.mdx"
    }

    override fun connect() {
        if (isConnected.get()) return

        Thread {
            try {
                val host = device.hostAddress?.hostAddress ?: return@Thread

                @Suppress("kotlin:S4830")
                val trustManager = object : X509TrustManager {
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

                    override fun checkClientTrusted(
                        chain: Array<X509Certificate>?,
                        authType: String?
                    ) {
                        // CastV2 client auth not required
                    }

                    override fun checkServerTrusted(
                        chain: Array<X509Certificate>?,
                        authType: String?
                    ) {
                        if (chain.isNullOrEmpty()) {
                            throw CertificateException("Missing Chromecast certificate chain")
                        }
                        for (cert in chain) {
                            try {
                                cert.checkValidity()
                            } catch (_: CertificateException) {
                                // Allow self-signed or minor clock drift on local Cast devices
                            }
                        }
                    }
                }
                val trustAllCerts = arrayOf<TrustManager>(trustManager)

                val sslContext = SSLContext.getInstance("TLSv1.2")
                sslContext.init(null, trustAllCerts, SecureRandom())
                val socket = sslContext.socketFactory.createSocket(host, device.port) as SSLSocket
                socket.soTimeout = 30000

                sslSocket = socket
                inputStream = socket.inputStream
                outputStream = socket.outputStream
                isConnected.set(true)

                startMessageListener()
                startHeartbeat()

                // Step 1: Connect to receiver-0
                sendMessage(RECEIVER_ID, NS_CONNECTION, JSONObject().put("type", "CONNECT"))

                // Step 2: Launch Default Media Receiver for immediate feedback on TV (displays Cast icon)
                launchApp(APP_ID_DEFAULT_MEDIA_RECEIVER)

                isConnected.set(true)
                mainHandler.post { listener.onSessionStarted(this) }
            } catch (e: Exception) {
                disconnect()
                mainHandler.post { listener.onSessionEnded(this, e) }
            }
        }.start()
    }

    private fun launchApp(appId: String) {
        val launchPayload = JSONObject().apply {
            put("type", "LAUNCH")
            put("appId", appId)
            put("requestId", nextRequestId())
        }
        sendMessage(RECEIVER_ID, NS_RECEIVER, launchPayload)
    }

    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    private fun acquireLocks() {
        if (context == null) return
        try {
            if (wakeLock == null) {
                val powerManager = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
                wakeLock = powerManager?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "NewPipe:CastWakeLock")?.apply {
                    setReferenceCounted(false)
                    acquire(12 * 60 * 60 * 1000L)
                }
            }
            if (wifiLock == null) {
                val wifiManager = context.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                @Suppress("DEPRECATION")
                wifiLock = wifiManager?.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "NewPipe:CastWifiLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (ignored: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (ignored: Exception) {
        } finally {
            wakeLock = null
            wifiLock = null
        }
    }

    override fun disconnect() {
        if (!isConnected.getAndSet(false)) return

        Thread {
            try {
                releaseLocks()
                loungeBridgeSession?.disconnect()
                loungeBridgeSession = null
                activeScreenId = null
                lastMediaRequest = null
                pendingSeekPositionMs = null
                mediaSessionId = 0L

                transportId?.let { tid ->
                    sendMessage(tid, NS_CONNECTION, JSONObject().put("type", "CLOSE"))
                }
                sendMessage(RECEIVER_ID, NS_CONNECTION, JSONObject().put("type", "CLOSE"))
                sslSocket?.close()
            } catch (ignored: Exception) {
                // Ignore socket close errors during session shutdown
            } finally {
                releaseLocks()
                sslSocket = null
                inputStream = null
                outputStream = null
                readThread?.interrupt()
                heartbeatThread?.interrupt()
                writeExecutor.shutdownNow()
                mainHandler.post { listener.onSessionEnded(this, null) }
            }
        }.start()
    }

    override fun isConnected(): Boolean = isConnected.get()

    override fun loadMedia(
        streamUrl: String,
        title: String,
        artist: String?,
        thumbnailUrl: String?,
        startPositionMs: Long
    ) {
        val ytVideoId = CastUtils.extractYouTubeVideoId(streamUrl)
        val request = MediaLoadRequest(
            streamUrl,
            title,
            artist,
            thumbnailUrl,
            startPositionMs,
            ytVideoId
        )
        lastMediaRequest = request
        val isDirectMediaStream = streamUrl.contains(".mp4") ||
            streamUrl.contains(".m3u8") ||
            streamUrl.contains(".mpd") ||
            streamUrl.contains("/manifest.mpd") ||
            streamUrl.contains("/stream/") ||
            ytVideoId == null

        val targetAppId = if (isDirectMediaStream) {
            APP_ID_DEFAULT_MEDIA_RECEIVER
        } else {
            APP_ID_YOUTUBE
        }

        val tid = transportId
        if (tid == null || activeAppId != targetAppId) {
            pendingMediaLoad = request
            launchApp(targetAppId)
            return
        }

        sendMediaRequest(tid, request)
    }

    private fun sendMediaRequest(tid: String, request: MediaLoadRequest) {
        mediaSessionId = 0L
        lastMediaRequest = request
        acquireLocks()
        Thread {
            try {
                if (request.youtubeVideoId != null && activeAppId == APP_ID_YOUTUBE) {
                    val flingPayload = JSONObject().apply {
                        put("type", "flingVideo")
                        put(
                            "data",
                            JSONObject().apply {
                                put("videoId", request.youtubeVideoId)
                                put("currentTime", request.startPositionMs / 1000.0)
                            }
                        )
                    }
                    sendMessage(tid, NS_YOUTUBE_MDX, flingPayload)

                    if (loungeBridgeSession == null) {
                        val screenId = activeScreenId
                        if (screenId != null) {
                            initLoungeBridge(screenId)
                        } else {
                            sendMessage(tid, NS_YOUTUBE_MDX, JSONObject().apply { put("type", "getMdxSessionStatus") })
                        }
                    }

                    loungeBridgeSession?.loadMedia(
                        request.streamUrl,
                        request.title,
                        request.artist,
                        request.thumbnailUrl,
                        request.startPositionMs
                    )

                    currentPositionMs = request.startPositionMs
                    playerState = CastPlayerState.PLAYING
                    mainHandler.post {
                        listener.onPlaybackStateChanged(playerState)
                        listener.onProgressUpdated(currentPositionMs, durationMs)
                    }
                } else {
                    sendDefaultMediaLoad(tid, request)
                }
            } catch (ignored: Exception) {
                // Ignore send errors during session teardown
            }
        }.start()
    }

    private fun sendDefaultMediaLoad(tid: String, request: MediaLoadRequest) {
        val isHls = request.streamUrl.contains(".m3u8")
        val isDash = request.streamUrl.contains(".mpd")
        val isAudioStream = request.streamUrl.contains("/stream/audio") ||
            request.streamUrl.endsWith(".mp3") || request.streamUrl.endsWith(".m4a") ||
            request.streamUrl.endsWith(".aac") || request.streamUrl.endsWith(".ogg")
        val isM4a = request.streamUrl.contains(".m4a") || request.streamUrl.contains(".aac")

        val resolvedContentType = when {
            isDash -> "application/dash+xml"
            isHls -> "application/x-mpegURL"
            isAudioStream -> if (isM4a) "audio/mp4" else "audio/mpeg"
            else -> "video/mp4"
        }

        val mediaJson = JSONObject().apply {
            put("contentId", request.streamUrl)
            put("streamType", "BUFFERED")
            put("contentType", resolvedContentType)
            val metadata = JSONObject().apply {
                put("metadataType", if (isAudioStream) 3 else 0) // 3 = Music Track
                put("title", request.title)
                request.artist?.let {
                    put(if (isAudioStream) "artist" else "subtitle", it)
                }
                request.thumbnailUrl?.let {
                    put("images", JSONArray().put(JSONObject().put("url", it)))
                }
            }
            put("metadata", metadata)
        }

        val payload = JSONObject().apply {
            put("type", "LOAD")
            put("requestId", nextRequestId())
            put("autoplay", true)
            put("currentTime", request.startPositionMs / 1000.0)
            put("media", mediaJson)
        }
        sendMessage(tid, NS_MEDIA, payload)
    }

    override fun play() {
        loungeBridgeSession?.play()
        sendMediaCommand("PLAY")
        playerState = CastPlayerState.PLAYING
        mainHandler.post { listener.onPlaybackStateChanged(playerState) }
    }

    override fun pause() {
        loungeBridgeSession?.pause()
        sendMediaCommand("PAUSE")
        playerState = CastPlayerState.PAUSED
        mainHandler.post { listener.onPlaybackStateChanged(playerState) }
    }

    override fun seekTo(positionMs: Long) {
        loungeBridgeSession?.seekTo(positionMs)
        val tid = transportId ?: return
        currentPositionMs = positionMs

        if (activeAppId != APP_ID_YOUTUBE && mediaSessionId <= 0) {
            pendingSeekPositionMs = positionMs
            return
        }

        Thread {
            try {
                if (activeAppId == APP_ID_YOUTUBE) {
                    val pendingYtId = pendingMediaLoad?.youtubeVideoId ?: lastMediaRequest?.youtubeVideoId
                    if (pendingYtId != null) {
                        val seekPayload = JSONObject().apply {
                            put("type", "flingVideo")
                            put(
                                "data",
                                JSONObject().apply {
                                    put("videoId", pendingYtId)
                                    put("currentTime", positionMs / 1000.0)
                                }
                            )
                        }
                        sendMessage(tid, NS_YOUTUBE_MDX, seekPayload)
                    }
                }
                if (mediaSessionId > 0) {
                    val payload = JSONObject().apply {
                        put("type", "SEEK")
                        put("requestId", nextRequestId())
                        put("mediaSessionId", mediaSessionId)
                        put("currentTime", positionMs / 1000.0)
                    }
                    sendMessage(tid, NS_MEDIA, payload)
                }
            } catch (ignored: Exception) {
            }
        }.start()
    }

    override fun setVolume(volume: Float) {
        loungeBridgeSession?.setVolume(volume)
        val tid = transportId ?: return
        Thread {
            try {
                val volumeJson = JSONObject().apply {
                    put("level", volume.toDouble().coerceIn(0.0, 1.0))
                }
                val payload = JSONObject().apply {
                    put("type", "SET_VOLUME")
                    put("requestId", nextRequestId())
                    put("volume", volumeJson)
                }
                sendMessage(tid, NS_RECEIVER, payload)
                mainHandler.post { listener.onVolumeChanged(volume) }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }.start()
    }

    override fun getPositionMs(): Long = currentPositionMs
    override fun getDurationMs(): Long = durationMs
    override fun getPlayerState(): CastPlayerState = playerState

    private fun sendMediaCommand(type: String) {
        val tid = transportId ?: return
        Thread {
            try {
                if (mediaSessionId > 0) {
                    val payload = JSONObject().apply {
                        put("type", type)
                        put("requestId", nextRequestId())
                        put("mediaSessionId", mediaSessionId)
                    }
                    sendMessage(tid, NS_MEDIA, payload)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }.start()
    }

    private fun sendMessage(destinationId: String, namespace: String, payload: JSONObject) {
        val message = CastMessage(
            sourceId = SENDER_ID,
            destinationId = destinationId,
            namespace = namespace,
            payloadUtf8 = payload.toString()
        )
        writeExecutor.execute {
            try {
                val out = outputStream ?: return@execute
                synchronized(out) {
                    CastMessageWire.writeMessage(out, message)
                }
            } catch (ignored: Exception) {
                // Ignore socket errors on closed session
            }
        }
    }

    private fun startMessageListener() {
        val stream = inputStream ?: return
        readThread = Thread {
            try {
                while (isConnected.get()) {
                    val message = CastMessageWire.readMessage(stream) ?: break
                    handleIncomingMessage(message)
                }
            } catch (ignored: Exception) {
                // Socket closed or EOF reached
            } finally {
                disconnect()
            }
        }.also { it.start() }
    }

    private fun handleIncomingMessage(message: CastMessage) {
        try {
            if (message.namespace == NS_YOUTUBE_MDX) {
                handleMdxSessionStatus(message.payloadUtf8)
            }
            val json = JSONObject(message.payloadUtf8)
            when (json.optString("type")) {
                "RECEIVER_STATUS" -> handleReceiverStatus(json)

                "MEDIA_STATUS" -> handleMediaStatus(json)

                "PING" -> {
                    sendMessage(message.sourceId, NS_HEARTBEAT, JSONObject().put("type", "PONG"))
                }

                "LAUNCH_ERROR" -> handleLaunchError()

                "mdxSessionStatus" -> handleMdxSessionStatus(message.payloadUtf8)
            }
        } catch (ignored: Exception) {
            // Ignore malformed payloads from network
        }
    }

    private fun handleLaunchError() {
        if (activeAppId == APP_ID_YOUTUBE) {
            launchApp(APP_ID_DEFAULT_MEDIA_RECEIVER)
        }
    }

    private fun handleMdxSessionStatus(payloadUtf8: String) {
        val screenId = CastUtils.extractScreenId(payloadUtf8)
        if (!screenId.isNullOrEmpty() && screenId != activeScreenId) {
            activeScreenId = screenId
            initLoungeBridge(screenId)
        }
    }

    private fun initLoungeBridge(screenId: String) {
        val loungeDevice = CastDevice(
            id = "lounge_bridge_$screenId",
            name = device.name,
            type = CastDeviceType.YOUTUBE_LOUNGE,
            screenId = screenId
        )
        val bridgeListener = object : CastStateListener {
            override fun onSessionStarted(session: CastSession) {
                lastMediaRequest?.let { req ->
                    if (req.youtubeVideoId != null) {
                        session.loadMedia(
                            req.streamUrl,
                            req.title,
                            req.artist,
                            req.thumbnailUrl,
                            req.startPositionMs
                        )
                    }
                }
            }

            override fun onSessionEnded(session: CastSession, error: Throwable?) {
                // No-op for bridge session ended
            }

            override fun onPlaybackStateChanged(state: CastPlayerState) {
                playerState = state
                mainHandler.post { listener.onPlaybackStateChanged(state) }
            }

            override fun onProgressUpdated(positionMs: Long, durationMs: Long) {
                currentPositionMs = positionMs
                if (durationMs > 0) this@CastChannelSession.durationMs = durationMs
                mainHandler.post {
                    listener.onProgressUpdated(positionMs, this@CastChannelSession.durationMs)
                }
            }

            override fun onMediaCompleted() {
                mainHandler.post { listener.onMediaCompleted() }
            }

            override fun onVolumeChanged(volume: Float) {
                mainHandler.post { listener.onVolumeChanged(volume) }
            }
        }
        loungeBridgeSession = LoungeSession(loungeDevice, bridgeListener).also {
            it.connect()
        }
    }

    private fun handleReceiverStatus(json: JSONObject) {
        val status = json.optJSONObject("status") ?: return
        val applications = status.optJSONArray("applications") ?: return
        if (applications.length() == 0) return

        val app = applications.optJSONObject(0) ?: return
        val appId = app.optString("appId")
        val tid = app.optString("transportId")
        if (tid.isNotEmpty() && (tid != transportId || appId != activeAppId)) {
            activeAppId = appId
            transportId = tid
            sendMessage(tid, NS_CONNECTION, JSONObject().put("type", "CONNECT"))
            if (appId == APP_ID_YOUTUBE) {
                val mdxQuery = JSONObject().put("type", "getMdxSessionStatus")
                sendMessage(tid, NS_YOUTUBE_MDX, mdxQuery)
            }
            pendingMediaLoad?.let { req ->
                pendingMediaLoad = null
                sendMediaRequest(tid, req)
            }
        }
    }

    private fun handleMediaStatus(json: JSONObject) {
        val statusArray = json.optJSONArray("status") ?: return
        if (statusArray.length() == 0) return

        val mediaStatus = statusArray.optJSONObject(0) ?: return
        val previousSessionId = mediaSessionId
        mediaSessionId = mediaStatus.optLong("mediaSessionId", mediaSessionId)
        if (previousSessionId == 0L && mediaSessionId > 0L) {
            pendingSeekPositionMs?.let { seekPos ->
                pendingSeekPositionMs = null
                seekTo(seekPos)
            }
        }
        val currentTimeSec = mediaStatus.optDouble("currentTime", 0.0)
        currentPositionMs = (currentTimeSec * 1000).toLong()

        mediaStatus.optJSONObject("media")?.let { mediaObj ->
            val durationSec = mediaObj.optDouble("duration", 0.0)
            durationMs = (durationSec * 1000).toLong()
        }

        playerState = parsePlayerState(mediaStatus.optString("playerState"))
        val idleReason = mediaStatus.optString("idleReason")

        mainHandler.post {
            listener.onPlaybackStateChanged(playerState)
            listener.onProgressUpdated(currentPositionMs, durationMs)
            if (idleReason == "FINISHED") {
                listener.onMediaCompleted()
            }
        }
    }

    private fun parsePlayerState(stateStr: String): CastPlayerState = when (stateStr) {
        "PLAYING" -> CastPlayerState.PLAYING
        "PAUSED" -> CastPlayerState.PAUSED
        "BUFFERING" -> CastPlayerState.BUFFERING
        else -> CastPlayerState.IDLE
    }

    private fun startHeartbeat() {
        heartbeatThread = Thread {
            try {
                while (isConnected.get()) {
                    Thread.sleep(5000)
                    if (!isConnected.get()) break
                    sendMessage(RECEIVER_ID, NS_HEARTBEAT, JSONObject().put("type", "PING"))
                }
            } catch (ignored: InterruptedException) {
                // Heartbeat thread interrupted on disconnect
            }
        }.also { it.start() }
    }

    private fun nextRequestId(): Int = requestId.getAndIncrement()
}
