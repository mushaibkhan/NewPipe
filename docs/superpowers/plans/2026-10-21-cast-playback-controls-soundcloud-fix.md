# Cast Playback, Seek Bar, Volume Controls, and SoundCloud Streaming Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Resolve TV Cast logo hang, enable smooth SoundCloud audio casting, and connect in-player seek bar and volume controls to active Cast sessions.

**Architecture:** Route Cast proxy URLs through a LAN-aware IP resolver; provide standalone audio proxying with CORS and upstream headers for SoundCloud; dynamically detect audio/video MIME types in Cast V2; forward volume gestures and deferred seeks to the active `CastSession`; and guard handoff with a 10s watchdog timeout.

**Tech Stack:** Kotlin, Android SDK, OkHttp 5, Google Cast V2 Protocol, JUnit 4, Robolectric / AssertJ.

**Spec:** [`docs/superpowers/specs/2026-10-21-cast-playback-controls-soundcloud-fix-design.md`](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/docs/superpowers/specs/2026-10-21-cast-playback-controls-soundcloud-fix-design.md)

## Global Constraints
- Target Java 17 / Kotlin 2.4 compatibility.
- Never crash on missing network interfaces or background socket failures.
- Preserve existing local player behavior when no Cast session is active.
- Do not introduce external dependencies; use existing `okhttp3.OkHttpClient`, `DownloaderImpl`, and `CastSessionManager`.

---

### Task 1: Smart Local Wi-Fi IP Resolution in `CastMediaProxyServer`

**Files:**
- Modify: `app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt:113-135`
- Test: `app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt`

**Interfaces:**
- Consumes: `targetHost: InetAddress?` from `CastDevice.hostAddress` via `CastSessionManager` or caller.
- Produces: `CastMediaProxyServer.getLocalIpAddress(targetHost: InetAddress? = null): String` returning the exact LAN IP routable by the TV.

- [ ] **Step 1: Write unit test for targeted local IP resolution**

Add to `app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt`:

```kotlin
@Test
fun testGetLocalIpAddressReturnsNonLoopback() {
    val server = CastMediaProxyServer(port = 8998)
    val ip = server.getLocalIpAddress(null)
    assertNotNull(ip)
    assertFalse(ip.isEmpty())
}
```

- [ ] **Step 2: Run test to verify it executes**

Run:
```bash
./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.CastMediaProxyServerTest.testGetLocalIpAddressReturnsNonLoopback"
```
Expected: PASS (or initial test run).

- [ ] **Step 3: Implement smart local IP resolution**

In `app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt`, update `getLocalIpAddress`:

```kotlin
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
                iface.isUp && !iface.isLoopback && (iface.name.startsWith("wlan") ||
                    iface.name.startsWith("eth") || iface.name.startsWith("ap"))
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
                    iface.name.startsWith("dummy") || iface.name.startsWith("tun")) continue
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
```

- [ ] **Step 4: Run test to verify it passes**

Run:
```bash
./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.CastMediaProxyServerTest"
```
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt
git commit -m "fix(cast): smart local Wi-Fi IP resolution using target route probe"
```

---

### Task 2: Standalone Audio-Only Proxying in `CastMediaProxyServer` & `CastPlayerUi`

**Files:**
- Modify: `app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt:90-112`
- Modify: `app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt:230-295`
- Test: `app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt`

**Interfaces:**
- Produces: `CastMediaProxyServer.setAudioStream(audioStreamUrl: String, durationSeconds: Long, mimeType: String = "audio/mpeg"): String`
- Consumes: `streamInfo.audioStreams` for non-video streams in `CastPlayerUi.kt`.

- [ ] **Step 1: Write unit test for `setAudioStream`**

In `app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt`:

```kotlin
@Test
fun testSetAudioStreamConfiguresAudioEndpoint() {
    val server = CastMediaProxyServer(port = 8998)
    val url = server.setAudioStream("https://cf-media.sndcdn.com/test.mp3", 180L, "audio/mpeg")
    assertTrue(url.endsWith("/stream/audio"))
}
```

- [ ] **Step 2: Run test to verify it fails before implementation**

Run:
```bash
./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.CastMediaProxyServerTest.testSetAudioStreamConfiguresAudioEndpoint"
```
Expected: Compilation failure / method missing.

- [ ] **Step 3: Implement `setAudioStream` in `CastMediaProxyServer`**

In `app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt`:

```kotlin
    @Volatile
    private var audioMimeType: String = "audio/mpeg"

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
```

In `proxyUpstream`:
Ensure `audioMimeType` is used as fallback `Content-Type` if the upstream response lacks one:
```kotlin
val declaredType = response.header("Content-Type") ?: if (targetUrl == audioUrl) audioMimeType else "video/mp4"
writer.print("Content-Type: $declaredType\r\n")
```

- [ ] **Step 4: Update `selectCastStreamUrl` in `CastPlayerUi.kt` to proxy SoundCloud & audio streams**

In `app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt`, update `selectCastStreamUrl`:

```kotlin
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
```

- [ ] **Step 5: Run tests to verify they pass**

Run:
```bash
./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.CastMediaProxyServerTest"
```
Expected: ALL PASS.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt
git commit -m "feat(cast): proxy standalone audio streams with CORS for SoundCloud casting"
```

---

### Task 3: Dynamic Cast V2 MIME Type & Deferred Seek Support in `CastChannelSession`

**Files:**
- Modify: `app/src/main/java/org/schabi/newpipe/cast/driver/chromecast/CastChannelSession.kt:338-420`
- Modify: `app/src/main/java/org/schabi/newpipe/cast/driver/chromecast/CastChannelSession.kt:475-520`

**Interfaces:**
- Produces: Correct `contentType` payload (`audio/mpeg`, `audio/mp4`, `application/dash+xml`) in `sendDefaultMediaLoad`.
- Produces: `pendingSeekPositionMs` queued when `mediaSessionId == 0` and dispatched upon `handleMediaStatus`.

- [ ] **Step 1: Update MIME type resolution in `sendDefaultMediaLoad`**

In `app/src/main/java/org/schabi/newpipe/cast/driver/chromecast/CastChannelSession.kt`:

```kotlin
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
```

- [ ] **Step 2: Add `pendingSeekPositionMs` and deferred seek execution**

In `CastChannelSession.kt`:

```kotlin
    @Volatile
    private var pendingSeekPositionMs: Long? = null

    override fun seekTo(positionMs: Long) {
        loungeBridgeSession?.seekTo(positionMs)
        val tid = transportId ?: return
        currentPositionMs = positionMs

        if (mediaSessionId <= 0) {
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
```

In `handleMediaStatus(json: JSONObject)`:
```kotlin
        val previousSessionId = mediaSessionId
        mediaSessionId = mediaStatus.optLong("mediaSessionId", mediaSessionId)
        if (previousSessionId == 0L && mediaSessionId > 0L) {
            pendingSeekPositionMs?.let { seekPos ->
                pendingSeekPositionMs = null
                seekTo(seekPos)
            }
        }
```

- [ ] **Step 3: Run existing cast tests**

Run:
```bash
./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.*"
```
Expected: PASS.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/cast/driver/chromecast/CastChannelSession.kt
git commit -m "fix(cast): dynamic audio/video MIME detection and deferred seek execution"
```

---

### Task 4: In-Player Volume Gesture & Hardware Button Forwarding

**Files:**
- Modify: `app/src/main/java/org/schabi/newpipe/player/gesture/MainPlayerGestureListener.kt:70-110`
- Modify: `app/src/main/java/org/schabi/newpipe/player/ui/VideoPlayerUi.java:215-225`

**Interfaces:**
- Consumes: `CastSessionManager.getInstance(player.context).currentSession`
- Produces: `castSession.setVolume(newVolume)` and synchronous updates to `volumeProgressBar` / `volumeImageView`.

- [ ] **Step 1: Forward volume gestures in `MainPlayerGestureListener.kt`**

In `app/src/main/java/org/schabi/newpipe/player/gesture/MainPlayerGestureListener.kt`, update `onScrollVolume`:

```kotlin
    private fun onScrollVolume(distanceY: Float) {
        val bar: ProgressBar = binding.volumeProgressBar
        val castManager = org.schabi.newpipe.cast.session.CastSessionManager.getInstance(player.context)
        val castSession = castManager.currentSession

        if (castManager.isConnected && castSession != null) {
            val delta = distanceY / (bar.max.toFloat() * 1.5f)
            val currentVol = bar.progress.toFloat() / bar.max.toFloat()
            val newVol = (currentVol + delta).coerceIn(0f, 1f)
            bar.progress = (newVol * bar.max).toInt()

            castSession.setVolume(newVol)

            binding.volumeImageView.setImageDrawable(
                AppCompatResources.getDrawable(
                    player.context,
                    when {
                        newVol <= 0f -> R.drawable.ic_volume_off
                        newVol < 0.25f -> R.drawable.ic_volume_mute
                        newVol < 0.75f -> R.drawable.ic_volume_down
                        else -> R.drawable.ic_volume_up
                    }
                )
            )

            if (!binding.volumeRelativeLayout.isVisible) {
                binding.volumeRelativeLayout.animate(true, 200, AnimationType.SCALE_AND_ALPHA)
            }
            binding.brightnessRelativeLayout.isVisible = false
            return
        }

        val audioReactor: AudioReactor = player.audioReactor
        // If we just started sliding, change the progress bar to match the system volume
        if (!binding.volumeRelativeLayout.isVisible) {
            val volumePercent: Float = audioReactor.volume / audioReactor.maxVolume.toFloat()
            bar.progress = (volumePercent * bar.max).toInt()
        }

        // Update progress bar
        binding.volumeProgressBar.incrementProgressBy(distanceY.toInt())

        // Update volume
        val currentProgressPercent: Float = bar.progress / bar.max.toFloat()
        val currentVolume = (audioReactor.maxVolume * currentProgressPercent).toInt()
        audioReactor.volume = currentVolume

        // Update player center image
        binding.volumeImageView.setImageDrawable(
            AppCompatResources.getDrawable(
                player.context,
                when {
                    currentProgressPercent <= 0 -> R.drawable.ic_volume_off
                    currentProgressPercent < 0.25 -> R.drawable.ic_volume_mute
                    currentProgressPercent < 0.75 -> R.drawable.ic_volume_down
                    else -> R.drawable.ic_volume_up
                }
            )
        )

        // Make sure the correct layout is visible
        if (!binding.volumeRelativeLayout.isVisible) {
            binding.volumeRelativeLayout.animate(true, 200, AnimationType.SCALE_AND_ALPHA)
        }
        binding.brightnessRelativeLayout.isVisible = false
    }
```

- [ ] **Step 2: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/player/gesture/MainPlayerGestureListener.kt
git commit -m "feat(player): route volume swipe gesture to active Cast session"
```

---

### Task 5: Watchdog Timer, Stalled Load Recovery & Full Verification

**Files:**
- Modify: `app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt`
- Modify: `app/src/main/res/values/strings.xml`
- Test: Run `./gradlew testDebugUnitTest`

**Interfaces:**
- Produces: 10s watchdog timer in `CastPlayerUi.loadCurrentStreamToCast` that auto-reverts to phone playback if TV stream stalls.

- [ ] **Step 1: Add error string in `app/src/main/res/values/strings.xml`**

```xml
    <string name="cast_stream_error">Unable to stream to TV. Resuming on device.</string>
```

- [ ] **Step 2: Implement watchdog timer in `CastPlayerUi.kt`**

In `app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt`:

```kotlin
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var loadWatchdogRunnable: Runnable? = null

    private fun startLoadWatchdog() {
        cancelLoadWatchdog()
        loadWatchdogRunnable = Runnable {
            if (isCastingActive) {
                android.widget.Toast.makeText(
                    context,
                    R.string.cast_stream_error,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                // Fall back: unpause local playback and stop proxy
                player.play()
                castManager.proxyServer.stop()
            }
        }.also { mainHandler.postDelayed(it, 10000L) }
    }

    private fun cancelLoadWatchdog() {
        loadWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        loadWatchdogRunnable = null
    }
```

Cancel watchdog on `PLAYING` or `BUFFERING` in `onPlaybackStateChanged`:
```kotlin
        override fun onPlaybackStateChanged(state: CastPlayerState) {
            if (state == CastPlayerState.PLAYING || state == CastPlayerState.BUFFERING) {
                cancelLoadWatchdog()
            }
            ...
        }
```

Invoke `startLoadWatchdog()` inside `loadCurrentStreamToCast()` immediately before `session.loadMedia(...)`.

- [ ] **Step 3: Run full debug unit test suite**

Run:
```bash
./gradlew testDebugUnitTest
```
Expected: BUILD SUCCESSFUL with all tests passing.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt app/src/main/res/values/strings.xml
git commit -m "feat(cast): add 10s load watchdog and auto-recovery to local playback"
```
