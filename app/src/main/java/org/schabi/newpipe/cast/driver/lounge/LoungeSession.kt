package org.schabi.newpipe.cast.driver.lounge

import android.os.Handler
import android.os.Looper
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.cast.model.CastDevice
import org.schabi.newpipe.cast.model.CastPlayerState
import org.schabi.newpipe.cast.session.CastSession
import org.schabi.newpipe.cast.session.CastStateListener
import org.schabi.newpipe.cast.util.CastUtils

/**
 * Manages an active YouTube Lounge (MDX) session using Google's Browser Channel protocol.
 *
 * <h3>Protocol Overview:</h3>
 * <ul>
 *   <li><b>Transport</b>: HTTP POST long-polling sessions via
 *       {@code https://www.youtube.com/api/lounge/bc/bind}.</li>
 *   <li><b>Session Tokens</b>: Initial handshake negotiates an HTTP session identifier ({@code SID})
 *       and Google session identifier ({@code gsessionid}).</li>
 *   <li><b>Remote Control</b>: Transmits JSON array commands to manipulate playback on TV:
 *       {@code setPlaylist}, {@code updatePlaylist}, {@code play}, {@code pause},
 *       {@code seekTo}, and {@code setVolume}.</li>
 *   <li><b>Authentication</b>: Authenticated via device-level {@code X-YouTube-LoungeId-Token}
 *       headers without requiring personal Google user account credentials.</li>
 * </ul>
 *
 * @see YouTubeLoungeDriver
 */
class LoungeSession(
    override val device: CastDevice,
    private val listener: CastStateListener,
    private val client: OkHttpClient = OkHttpClient(),
    private val onDeviceUpdated: ((CastDevice) -> Unit)? = null
) : CastSession {

    private val isConnected = AtomicBoolean(false)
    private val rid = AtomicInteger(1)
    private val sessionId = UUID.randomUUID().toString()
    private var activeLoungeToken: String? = device.loungeToken
    private var sid: String? = null
    private var gsessionId: String? = null

    private var currentPositionMs: Long = 0L
    private var durationMs: Long = 0L
    private var playerState = CastPlayerState.IDLE

    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        private const val LOUNGE_BIND_URL = "https://www.youtube.com/api/lounge/bc/bind"
        private const val ORIGIN_YOUTUBE = "https://www.youtube.com"
        private const val HEADER_LOUNGE_TOKEN = "X-YouTube-LoungeId-Token"
    }

    override fun connect() {
        if (isConnected.get()) return

        Thread {
            try {
                if (activeLoungeToken.isNullOrEmpty()) {
                    activeLoungeToken = if (!device.screenId.isNullOrEmpty()) {
                        fetchLoungeTokenForScreenId(device.screenId)
                    } else {
                        resolveLoungeTokenFromDial()
                    }
                    if (!activeLoungeToken.isNullOrEmpty()) {
                        onDeviceUpdated?.invoke(device.copy(loungeToken = activeLoungeToken))
                    }
                }

                check(!activeLoungeToken.isNullOrEmpty()) {
                    "Unable to get Lounge token for ${device.name}"
                }

                // Perform initial Browser Channel bind handshake
                check(bind()) {
                    "Failed to bind Lounge session for ${device.name}"
                }

                isConnected.set(true)
                mainHandler.post { listener.onSessionStarted(this) }
            } catch (e: Exception) {
                disconnect()
                mainHandler.post { listener.onSessionEnded(this, e) }
            }
        }.start()
    }

    override fun disconnect() {
        if (!isConnected.getAndSet(false)) return
        sid = null
        gsessionId = null
        mainHandler.post { listener.onSessionEnded(this, null) }
    }

    override fun isConnected(): Boolean = isConnected.get()

    override fun loadMedia(
        streamUrl: String,
        title: String,
        artist: String?,
        thumbnailUrl: String?,
        startPositionMs: Long
    ) {
        val videoId = CastUtils.extractYouTubeVideoId(streamUrl) ?: return
        val startSeconds = (startPositionMs / 1000.0).toString()
        Thread {
            bind()
            sendCommandInternal(
                mapOf(
                    "req0__sc" to "setPlaylist",
                    "req0_videoId" to videoId,
                    "req0_currentTime" to startSeconds,
                    "req0_currentIndex" to "-1",
                    "req0_audioOnly" to "false",
                    "req0_listId" to ""
                )
            )
        }.start()
        currentPositionMs = startPositionMs
        playerState = CastPlayerState.PLAYING
        mainHandler.post {
            listener.onPlaybackStateChanged(playerState)
            listener.onProgressUpdated(currentPositionMs, durationMs)
        }
    }

    override fun play() {
        sendCommand(mapOf("req0__sc" to "play"))
        playerState = CastPlayerState.PLAYING
        mainHandler.post { listener.onPlaybackStateChanged(playerState) }
    }

    override fun pause() {
        sendCommand(mapOf("req0__sc" to "pause"))
        playerState = CastPlayerState.PAUSED
        mainHandler.post { listener.onPlaybackStateChanged(playerState) }
    }

    override fun seekTo(positionMs: Long) {
        val seconds = (positionMs / 1000.0).toString()
        sendCommand(mapOf("req0__sc" to "seekTo", "req0_newTime" to seconds))
        currentPositionMs = positionMs
        mainHandler.post { listener.onProgressUpdated(currentPositionMs, durationMs) }
    }

    override fun setVolume(volume: Float) {
        val volInt = (volume * 100).toInt().coerceIn(0, 100)
        sendCommand(mapOf("req0__sc" to "setVolume", "req0_volume" to volInt.toString()))
        mainHandler.post { listener.onVolumeChanged(volume) }
    }

    override fun getPositionMs(): Long = currentPositionMs
    override fun getDurationMs(): Long = durationMs
    override fun getPlayerState(): CastPlayerState = playerState

    @Synchronized
    private fun bind(): Boolean {
        var token = activeLoungeToken
        if (token.isNullOrEmpty() && !device.screenId.isNullOrEmpty()) {
            token = fetchLoungeTokenForScreenId(device.screenId)
            activeLoungeToken = token
            if (token != null) {
                onDeviceUpdated?.invoke(device.copy(loungeToken = token))
            }
        }
        if (token.isNullOrEmpty()) return false

        var success = doBind(token)
        if (!success && !device.screenId.isNullOrEmpty()) {
            val refreshed = fetchLoungeTokenForScreenId(device.screenId)
            if (!refreshed.isNullOrEmpty() && refreshed != token) {
                activeLoungeToken = refreshed
                onDeviceUpdated?.invoke(device.copy(loungeToken = refreshed))
                success = doBind(refreshed)
            }
        }
        return success
    }

    private fun doBind(token: String): Boolean {
        return try {
            val bindUrl = "$LOUNGE_BIND_URL?RID=0&VER=8&CVER=1"
            val isManualPairing = device.dialAppUrl == null && !device.id.startsWith("lounge_bridge_")
            val pairingType = if (isManualPairing) "manual" else "cast"
            val formBuilder = FormBody.Builder()
                .add("device", "REMOTE_CONTROL")
                .add("id", sessionId)
                .add("name", "NewPipe")
                .add("mdx-version", "3")
                .add("pairing_type", pairingType)
                .add("app", "android-phone-13.14.55")
                .add("loungeIdToken", token)

            if (isManualPairing) {
                formBuilder.add("magnaKey", "cloudPairedDevice")
            }

            val request = Request.Builder()
                .url(bindUrl)
                .addHeader(HEADER_LOUNGE_TOKEN, token)
                .addHeader("Origin", ORIGIN_YOUTUBE)
                .post(formBuilder.build())
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: ""
            response.close()

            val sidMatch = Regex(""""c","(.*?)",""").find(body)
            val gsessionMatch = Regex(""""S","(.*?)"]""").find(body)

            if (sidMatch != null && gsessionMatch != null) {
                this.sid = sidMatch.groupValues[1]
                this.gsessionId = gsessionMatch.groupValues[1]
                this.rid.set(1)
                true
            } else {
                false
            }
        } catch (ignored: Exception) {
            false
        }
    }

    private fun sendCommand(params: Map<String, String>) {
        Thread {
            sendCommandInternal(params)
        }.start()
    }

    private fun sendCommandInternal(params: Map<String, String>, retryOnFailure: Boolean = true) {
        val token = activeLoungeToken ?: return
        try {
            if ((sid.isNullOrEmpty() || gsessionId.isNullOrEmpty()) && !bind()) {
                return
            }

            val formBuilder = FormBody.Builder().add("count", "1")
            params.forEach { (k, v) -> formBuilder.add(k, v) }

            val currentRid = rid.getAndIncrement()
            val url = "$LOUNGE_BIND_URL?SID=$sid&gsessionid=$gsessionId" +
                "&RID=$currentRid&VER=8&CVER=1&loungeIdToken=$token"
            val request = Request.Builder()
                .url(url)
                .addHeader(HEADER_LOUNGE_TOKEN, token)
                .addHeader("Origin", ORIGIN_YOUTUBE)
                .post(formBuilder.build())
                .build()

            val response = client.newCall(request).execute()
            val code = response.code
            response.close()

            if ((code == 400 || code == 404 || code == 410) && retryOnFailure) {
                sid = null
                gsessionId = null
                rid.set(0)
                if (bind()) {
                    sendCommandInternal(params, retryOnFailure = false)
                }
            }
        } catch (ignored: Exception) {
            // Ignore transient network errors when sending lounge command
        }
    }

    private fun resolveLoungeTokenFromDial(): String? {
        val dialAppUrl = device.dialAppUrl ?: return null
        val youtubeAppUrl = "${dialAppUrl}YouTube"

        var screenId: String? = null
        try {
            val statusRequest = Request.Builder().url(youtubeAppUrl).build()
            val statusResponse = client.newCall(statusRequest).execute()
            val statusBody = statusResponse.body?.string() ?: ""
            statusResponse.close()

            val state = Regex("<state>(.*?)</state>").find(statusBody)?.groupValues?.get(1)
            screenId = Regex("<screenId>(.*?)</screenId>").find(statusBody)?.groupValues?.get(1)

            if (screenId.isNullOrEmpty() || state?.equals("running", ignoreCase = true) != true) {
                val launchRequest = Request.Builder()
                    .url(youtubeAppUrl)
                    .post(FormBody.Builder().build())
                    .build()
                client.newCall(launchRequest).execute().close()

                for (i in 1..8) {
                    Thread.sleep(500)
                    val pollRequest = Request.Builder().url(youtubeAppUrl).build()
                    val pollResponse = client.newCall(pollRequest).execute()
                    val pollBody = pollResponse.body?.string() ?: ""
                    pollResponse.close()
                    val pollScreenId = Regex("<screenId>(.*?)</screenId>")
                        .find(pollBody)?.groupValues?.get(1)
                    if (!pollScreenId.isNullOrEmpty()) {
                        screenId = pollScreenId
                        break
                    }
                }
            }
        } catch (ignored: Exception) {
            // Ignore DIAL query errors, fallback to screenId resolution
        }

        if (screenId.isNullOrEmpty()) {
            return null
        }

        return fetchLoungeTokenForScreenId(screenId)
    }

    internal fun fetchLoungeTokenForScreenId(screenId: String): String? {
        return try {
            val formBody = FormBody.Builder()
                .add("screen_ids", screenId)
                .build()
            val request = Request.Builder()
                .url("https://www.youtube.com/api/lounge/pairing/get_lounge_token_batch")
                .addHeader("Origin", ORIGIN_YOUTUBE)
                .post(formBody)
                .build()
            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: ""
            response.close()

            val json = org.json.JSONObject(body)
            val screens = json.optJSONArray("screens") ?: return null
            if (screens.length() > 0) {
                screens.getJSONObject(0).optString("loungeToken")
            } else {
                null
            }
        } catch (ignored: Exception) {
            null
        }
    }
}
