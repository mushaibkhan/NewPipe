package org.schabi.newpipe.cast.ui

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import org.schabi.newpipe.R
import org.schabi.newpipe.cast.model.CastDeviceType
import org.schabi.newpipe.cast.model.CastPlayerState
import org.schabi.newpipe.cast.session.CastSession
import org.schabi.newpipe.cast.session.CastSessionManager
import org.schabi.newpipe.cast.session.CastStateListener
import org.schabi.newpipe.cast.util.CastPreferences
import org.schabi.newpipe.cast.util.CastUtils
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediasession.MediaSessionPlayerUi
import org.schabi.newpipe.player.playqueue.PlayQueueEvent
import org.schabi.newpipe.player.ui.PlayerUi

/**
 * Bridges NewPipe's central {@link Player} with active casting sessions.
 *
 * <h3>Playback Handoff & Synchronization:</h3>
 * <ul>
 *   <li><b>Handoff to Remote</b>: When a session connects, extracts the best playable media URL
 *       or YouTube ID, transmits the media load payload to the TV, and pauses the local phone
 *       ExoPlayer via {@link Player#pauseLocalPlayback()} to prevent concurrent playback.</li>
 *   <li><b>Return to Local</b>: When casting disconnects, resumes local playback at the exact
 *       timestamp reported by the remote receiver.</li>
 *   <li><b>Control Routing</b>: Synchronizes player transport commands (play, pause, seek)
 *       to the remote cast receiver while a session is active.</li>
 * </ul>
 *
 * @see PlayerUi
 * @see CastSessionManager
 */
class CastPlayerUi(player: Player) : PlayerUi(player) {

    private val castManager = CastSessionManager.getInstance(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isCastingActive = false
    private var lastCastPositionMs = 0L
    private var lastLoadedMediaKey: String? = null
    private var queueDisposable: Disposable? = null
    private var loadWatchdogRunnable: Runnable? = null

    private val castListener = object : CastStateListener {
        override fun onSessionStarted(session: CastSession) {
            isCastingActive = true
            subscribePlayQueue()
            loadCurrentStreamToCast(session)
        }

        override fun onSessionEnded(session: CastSession, error: Throwable?) {
            cancelLoadWatchdog()
            clearCastMediaSessionState()
            if (isCastingActive) {
                val resumePos = lastCastPositionMs
                isCastingActive = false
                lastLoadedMediaKey = null
                lastCastPositionMs = 0L
                // Resume local playback from last cast position
                if (resumePos > 0) {
                    player.seekTo(resumePos)
                }
                player.play()
            }
        }

        override fun onPlaybackStateChanged(state: CastPlayerState) {
            if (state == CastPlayerState.PLAYING || state == CastPlayerState.BUFFERING) {
                cancelLoadWatchdog()
            }
            if (isCastingActive) {
                if (state == CastPlayerState.IDLE) {
                    clearCastMediaSessionState()
                } else {
                    val mappedState = CastMediaSessionMapper.toPlaybackStateCompat(state)
                    player.UIs().get(MediaSessionPlayerUi::class.java).ifPresent {
                        it.updateCastPlaybackState(mappedState, lastCastPositionMs)
                    }
                }
            }
            when (state) {
                CastPlayerState.PLAYING -> player.UIs().call { it.onPlaying() }

                CastPlayerState.PAUSED -> player.UIs().call { it.onPaused() }

                CastPlayerState.BUFFERING -> player.UIs().call { it.onBuffering() }

                else -> {
                    // Idle state requires no player action
                }
            }
        }

        override fun onProgressUpdated(positionMs: Long, durationMs: Long) {
            lastCastPositionMs = positionMs
            val dur = if (durationMs > 0) {
                durationMs.toInt()
            } else if (!player.exoPlayerIsNull()) {
                player.exoPlayer.duration.toInt()
            } else {
                0
            }
            player.UIs().call { it.onUpdateProgress(positionMs.toInt(), dur, 100) }
            if (isCastingActive) {
                player.UIs().get(MediaSessionPlayerUi::class.java).ifPresent {
                    it.updateCastProgress(positionMs)
                }
            }
        }

        override fun onMediaCompleted() {
            // Advance to next item in play queue
            player.playNext()
        }

        override fun onVolumeChanged(volume: Float) {
            // No-op: hardware volume buttons and session handle volume
        }
    }

    private val isCasting: Boolean
        get() = isCastingActive || castManager.isConnected

    private fun subscribePlayQueue() {
        queueDisposable?.dispose()
        val playQueue = player.playQueue ?: return
        val receiver = playQueue.broadcastReceiver ?: return
        queueDisposable = receiver
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ event ->
                if (event is PlayQueueEvent.SelectEvent || event is PlayQueueEvent.InitEvent) {
                    if (isCasting) {
                        isCastingActive = true
                        val session = castManager.currentSession
                        if (session != null) {
                            loadCurrentStreamToCast(session)
                        }
                    }
                }
            }, { /* ignore errors */ })
    }

    override fun initPlayer() {
        castManager.addListener(castListener)
        subscribePlayQueue()
    }

    override fun initPlayback() {
        subscribePlayQueue()
        if (isCasting) {
            isCastingActive = true
            val session = castManager.currentSession
            if (session != null) {
                loadCurrentStreamToCast(session)
            }
        }
    }

    override fun onMetadataChanged(info: StreamInfo) {
        super.onMetadataChanged(info)
        if (isCasting) {
            isCastingActive = true
            val session = castManager.currentSession
            if (session != null) {
                loadCurrentStreamToCast(session)
            }
        }
    }

    override fun onPlayQueueEdited() {
        super.onPlayQueueEdited()
        subscribePlayQueue()
        if (isCasting) {
            val session = castManager.currentSession
            if (session != null) {
                loadCurrentStreamToCast(session)
            }
        }
    }

    override fun onPlaying() {
        super.onPlaying()
        if (isCasting && !player.exoPlayerIsNull() && player.exoPlayer.isPlaying) {
            isCastingActive = true
            player.pauseLocalPlayback()
        }
    }

    override fun destroyPlayer() {
        cancelLoadWatchdog()
        clearCastMediaSessionState()
        queueDisposable?.dispose()
        queueDisposable = null
        castManager.removeListener(castListener)
    }

    override fun destroy() {
        cancelLoadWatchdog()
        clearCastMediaSessionState()
        queueDisposable?.dispose()
        queueDisposable = null
        castManager.removeListener(castListener)
    }

    private fun clearCastMediaSessionState() {
        player.UIs().get(MediaSessionPlayerUi::class.java).ifPresent {
            it.clearCastPlaybackState()
        }
    }

    private fun startLoadWatchdog() {
        cancelLoadWatchdog()
        loadWatchdogRunnable = Runnable {
            if (isCastingActive) {
                Toast.makeText(
                    context,
                    R.string.cast_stream_error,
                    Toast.LENGTH_SHORT
                ).show()
                isCastingActive = false
                lastLoadedMediaKey = null
                lastCastPositionMs = 0L
                clearCastMediaSessionState()
                castManager.disconnect()
                player.play()
            }
        }.also { mainHandler.postDelayed(it, 10000L) }
    }

    private fun cancelLoadWatchdog() {
        loadWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        loadWatchdogRunnable = null
    }

    private fun loadCurrentStreamToCast(session: CastSession) {
        isCastingActive = true
        val queueItem = player.playQueue?.item
        val currentInfo = player.currentStreamInfo.orElse(null)
        val currentItem = queueItem ?: player.currentItem

        val mediaKey = queueItem?.url
            ?: currentInfo?.let { if (!it.url.isNullOrEmpty()) it.url else it.originalUrl }
            ?: currentItem?.url
            ?: return

        val isNewMedia = mediaKey != lastLoadedMediaKey
        if (!isNewMedia && session.getPlayerState() != CastPlayerState.IDLE) {
            return
        }
        lastLoadedMediaKey = mediaKey

        val startPos = if (isNewMedia) {
            lastCastPositionMs = 0L
            val recovery = queueItem?.recoveryPosition ?: 0L
            if (recovery > 0) recovery else 0L
        } else {
            if (!player.exoPlayerIsNull()) player.exoPlayer.currentPosition else 0L
        }

        val infoMatches = currentInfo != null && (
            queueItem == null ||
                queueItem.url == currentInfo.url ||
                queueItem.url == currentInfo.originalUrl ||
                CastUtils.extractYouTubeVideoId(queueItem.url) == CastUtils.extractYouTubeVideoId(currentInfo.url)
            )

        if (currentInfo != null && infoMatches) {
            val streamUrl = selectCastStreamUrl(currentInfo, session)
            val title = currentInfo.name
            val artist = currentInfo.uploaderName
            val thumbnailUrl = currentInfo.thumbnails.maxByOrNull { it.width * it.height }?.url

            player.pauseLocalPlayback()
            startLoadWatchdog()
            session.loadMedia(
                streamUrl = streamUrl,
                title = title,
                artist = artist,
                thumbnailUrl = thumbnailUrl,
                startPositionMs = startPos
            )
        } else if (currentItem != null) {
            player.pauseLocalPlayback()
            val thumbUrl = currentItem.thumbnails.maxByOrNull { it.width * it.height }?.url
            startLoadWatchdog()
            session.loadMedia(
                streamUrl = currentItem.url,
                title = currentItem.title,
                artist = currentItem.uploader,
                thumbnailUrl = thumbUrl,
                startPositionMs = startPos
            )
        }
    }

    private fun selectCastStreamUrl(
        streamInfo: StreamInfo,
        session: CastSession
    ): String {
        val deviceType = session.device.type
        val mode = CastPreferences.getPlaybackMode(context)

        // For Google Cast devices when Direct Player mode is selected:
        // Use the embedded local proxy server with a dynamic DASH manifest (or progressive MP4)
        if (deviceType == CastDeviceType.CHROMECAST && mode == CastPreferences.PlaybackMode.DIRECT_PLAYER) {
            val proxyServer = castManager.proxyServer
            proxyServer.targetHost = session.device.hostAddress
            proxyServer.start()

            val videoOnlyStreams = streamInfo.videoOnlyStreams ?: emptyList()
            val progressiveStreams = streamInfo.videoStreams ?: emptyList()

            // Prefer up to 1080p MP4/AVC video stream
            val bestVideo = videoOnlyStreams.filter { it.format?.suffix == "mp4" }
                .sortedByDescending { it.height }
                .firstOrNull { it.height <= 1080 }
                ?: videoOnlyStreams.sortedByDescending { it.height }.firstOrNull()
                ?: progressiveStreams.filter { it.format?.suffix == "mp4" }.maxByOrNull { it.height }
                ?: progressiveStreams.firstOrNull()

            val bestAudio = streamInfo.audioStreams?.filter { it.format?.suffix == "m4a" }
                ?.maxByOrNull { it.averageBitrate }
                ?: streamInfo.audioStreams?.maxByOrNull { it.averageBitrate }

            if (bestVideo != null && !bestVideo.content.isNullOrEmpty()) {
                return proxyServer.setMediaStreams(
                    videoStreamUrl = bestVideo.content,
                    audioStreamUrl = bestAudio?.content,
                    durationSeconds = streamInfo.duration,
                    width = bestVideo.width,
                    height = bestVideo.height
                )
            }
        }

        // For YouTube videos when in YouTube App mode or on YouTube Lounge (Smart TV paired by code):
        val ytVideoId = CastUtils.extractYouTubeVideoId(streamInfo.originalUrl)
            ?: CastUtils.extractYouTubeVideoId(streamInfo.url)
        if (ytVideoId != null) {
            return if (!streamInfo.originalUrl.isNullOrEmpty()) {
                streamInfo.originalUrl
            } else {
                streamInfo.url
            }
        }

        // For non-YouTube sources (SoundCloud, PeerTube, direct media streams):
        val videoStreams = streamInfo.videoStreams
        val progressiveMp4 = videoStreams?.filter { it.format?.suffix == "mp4" }
            ?.maxByOrNull { it.height }
        if (progressiveMp4 != null && !progressiveMp4.content.isNullOrEmpty()) {
            return progressiveMp4.content
        }

        val hlsUrl = streamInfo.hlsUrl
        if (!hlsUrl.isNullOrEmpty()) {
            return hlsUrl
        }

        // Audio-only streams (e.g. SoundCloud): proxy through CastMediaProxyServer with CORS and client headers
        val audioStream = streamInfo.audioStreams?.firstOrNull()
        if (audioStream != null && !audioStream.content.isNullOrEmpty()) {
            if (deviceType == CastDeviceType.CHROMECAST) {
                val proxyServer = castManager.proxyServer
                proxyServer.targetHost = session.device.hostAddress
                proxyServer.start()
                val mime = audioStream.format?.mimeType ?: "audio/mpeg"
                return proxyServer.setAudioStream(
                    audioStreamUrl = audioStream.content,
                    durationSeconds = streamInfo.duration,
                    mimeType = mime
                )
            }
            return audioStream.content
        }

        return if (!streamInfo.url.isNullOrEmpty()) streamInfo.url else streamInfo.originalUrl
    }
}
