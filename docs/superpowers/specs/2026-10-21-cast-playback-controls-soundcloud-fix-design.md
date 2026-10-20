# Cast Playback, Seek Bar, Volume Controls, and SoundCloud Streaming Fix

## Executive Summary
When casting media to a Google Cast or Android TV device, users reported three related critical issues:
1. The TV displays the Cast receiver / splash logo indefinitely, but media never begins streaming.
2. The seek bar and volume controls on the phone interface become unresponsive.
3. SoundCloud tracks fail to play or stream.

Investigation revealed that these issues are all symptoms of an unhandled state in the Cast handoff pipeline:
- **IP Address Routing Failure:** `CastMediaProxyServer.getLocalIpAddress()` enumerates network interfaces in arbitrary order, often binding URLs to cellular (`rmnet0`), VPN (`tun0`), or loopback interfaces that are unroutable from the TV's local Wi-Fi subnet.
- **SoundCloud Audio Extraction & Proxy Omission:** SoundCloud tracks contain only audio streams. `CastPlayerUi.selectCastStreamUrl()` bypassed the local proxy server when no video streams were found and emitted raw SoundCloud CDN URLs with `"contentType": "video/mp4"`, which the TV's Default Media Receiver (`CC1AD845`) rejects due to CORS, missing authentication headers, or decoding mismatches.
- **Unlinked Player Controls:** On media handoff, the phone pauses local playback. Because remote playback never initialized, `mediaSessionId` remained unassigned (`0`), dropping remote seek requests and freezing seek bar updates. In parallel, `MainPlayerGestureListener` routed volume gestures solely to local phone hardware volume (`AudioReactor`), leaving the TV volume disconnected.

This specification details a unified fix: intelligent LAN IP resolution routed against the Cast device, audio-only proxying with accurate MIME typing for SoundCloud, bi-directional gesture/transport binding between the player UI and the Cast session, and an automatic timeout watchdog to safeguard against stalled playback.

---

## Technical Problem & Root Cause Analysis

### 1. Inaccurate Local IP Address Delivery
When `CastMediaProxyServer` generates URLs for the TV (`http://<ip>:<port>/manifest.mpd` or `/stream/*`), it calls `getLocalIpAddress()`. On modern Android devices with simultaneous Wi-Fi and Cellular/VPN connections, the first non-loopback interface is often a cellular interface (`rmnet0`, `100.x.x.x` or `10.x.x.x`). Delivering a cellular IP to an Android TV on `192.168.x.x` causes an immediate TCP connection timeout on the TV, leaving it stuck displaying the Cast logo.

### 2. Audio-Only Streams (SoundCloud) Cast Failure
`CastMediaProxyServer.setMediaStreams()` required a non-null video stream URL. For audio-only services like SoundCloud:
- `selectCastStreamUrl()` fell back to the raw external CDN URL (e.g. `cf-media.sndcdn.com/...`).
- `sendDefaultMediaLoad()` defaulted the Cast payload's `contentType` to `"video/mp4"` instead of `"audio/mpeg"` or `"audio/mp4"`.
- The Chromecast Default Media Receiver attempted to load the external URL directly without NewPipe's client headers, triggering CORS rejections or decode errors.

### 3. Seek Bar & Volume Gesture Disconnect
- **Seek Bar:** `Player.seekTo()` delegates seeking to `castManager.getCurrentSession().seekTo(positionMillis)` while connected. In `CastChannelSession.seekTo()`, if `mediaSessionId == 0`, the seek message is silently dropped. Because the TV never started playback, the seek bar was stuck at 0.
- **Volume Gesture:** In `MainPlayerGestureListener.kt`, vertical scroll gestures (`onScrollVolume`) only modified `player.audioReactor.volume` (phone hardware volume). It had no connection to `CastSession.setVolume()`, making on-screen volume adjustments appear broken.

---

## Architecture & System Design

```
+-------------------------------------------------------------------------+
|                              Android Device                             |
|                                                                         |
|  [MainPlayerGestureListener]                                            |
|        |                                                                |
|        |-- (Swipe Volume) --------> [CastSession.setVolume(vol)]         |
|        \-- (Scrub Seek) ----------> [CastSession.seekTo(pos)]           |
|                                                  |                      |
|  [CastPlayerUi] <---> [CastSessionManager] <----+                      |
|        |                     |                                          |
|        |                     v                                          |
|        |            [CastChannelSession]                                |
|        |                     |                                          |
|        | (Audio / DASH)      v                                          |
|        +------------> [CastMediaProxyServer]                            |
|                            :8998 (0.0.0.0)                              |
|                         /stream/audio (CORS)                            |
|                              |                                          |
|                              v (DownloaderImpl client + headers)        |
|                    [SoundCloud / sndcdn.com]                            |
+------------------------------|------------------------------------------+
                               | Local Wi-Fi (Target-Matched IP)
                               v
+-------------------------------------------------------------------------+
|                     Android TV / Chromecast Device                      |
|                                                                         |
|       [Default Media Receiver - CC1AD845]                               |
|             - Loads: http://192.168.1.150:8998/stream/audio             |
|             - Content-Type: audio/mpeg or audio/mp4                     |
|             - Receives volume & seek commands via TLS Socket (8009)     |
|             - Reports MEDIA_STATUS progress back to phone               |
+-------------------------------------------------------------------------+
```

### 1. Smart Local Wi-Fi IP Resolution
In `CastMediaProxyServer`:
- Enhance `getLocalIpAddress(targetHost: InetAddress?)`:
  1. If `targetHost` is supplied (from `device.hostAddress`), attempt a connection test via a datagram socket (`DatagramSocket().apply { connect(targetHost, 8009) }.localAddress.hostAddress`). This leverages the Android kernel's routing table to resolve the exact outbound Wi-Fi interface.
  2. If the routing test is unavailable, prioritize interfaces starting with `wlan`, `eth`, or `ap` that are active and have non-loopback `Inet4Address` instances.
  3. Avoid `rmnet*`, `dummy*`, `tun*`, and `p2p*` interfaces unless no Wi-Fi interface is found.

### 2. Standalone Audio-Only Streaming Endpoint
In `CastMediaProxyServer`:
- Add `setAudioStream(audioStreamUrl: String, durationSeconds: Long, mimeType: String): String`:
  - Stores `audioUrl = audioStreamUrl` and `durationSec = durationSeconds`.
  - Clears `videoUrl = null`.
  - Returns `$base/stream/audio`.
- In `handleClient()`:
  - When path starts with `/stream/audio`, calls `proxyUpstream(method, audioUrl, headers, output)`.
  - Streams byte ranges with HTTP 206 Partial Content, upstream User-Agent, and `Access-Control-Allow-Origin: *`.
- In `CastPlayerUi.selectCastStreamUrl()`:
  - If a stream is audio-only (SoundCloud or audio stream format):
    ```kotlin
    val audioStream = streamInfo.audioStreams?.firstOrNull()
    if (audioStream != null && !audioStream.content.isNullOrEmpty()) {
        val proxyServer = castManager.proxyServer
        proxyServer.start()
        return proxyServer.setAudioStream(
            audioStreamUrl = audioStream.content,
            durationSeconds = streamInfo.duration,
            mimeType = audioStream.format?.mimeType ?: "audio/mpeg"
        )
    }
    ```

### 3. Dynamic MIME Type Resolution in Cast V2 Protocol
In `CastChannelSession.sendDefaultMediaLoad()`:
- Accurately categorize the media content type:
  ```kotlin
  val contentType = when {
      streamUrl.contains(".mpd") || streamUrl.contains("/manifest.mpd") -> "application/dash+xml"
      streamUrl.contains(".m3u8") -> "application/x-mpegURL"
      streamUrl.contains("/stream/audio") -> {
          if (request.streamUrl.contains(".m4a") || request.streamUrl.contains(".aac")) {
              "audio/mp4"
          } else {
              "audio/mpeg"
          }
      }
      streamUrl.endsWith(".mp3") -> "audio/mpeg"
      streamUrl.endsWith(".m4a") || streamUrl.endsWith(".aac") -> "audio/mp4"
      streamUrl.endsWith(".ogg") || streamUrl.endsWith(".opus") -> "audio/ogg"
      else -> "video/mp4"
  }
  ```

---

## Transport & Gesture Control Binding

### 1. In-Player Volume Gesture Routing
In `MainPlayerGestureListener.kt`:
- In `onScrollVolume(distanceY: Float)`:
  - Check `CastSessionManager.getInstance(player.context).currentSession`:
  - If an active Cast session is connected:
    - Compute the target volume `(0.0f .. 1.0f)` based on scroll delta.
    - Call `castSession.setVolume(newVolume)`.
    - Update and display the player center volume HUD (`binding.volumeProgressBar` and `binding.volumeImageView`).
  - Else (local playback):
    - Retain existing behavior modifying `audioReactor.volume`.

### 2. Seek Bar Scrubbing & Deferred Seek
In `VideoPlayerUi.java` & `CastChannelSession.kt`:
- **Scrubbing:** Maintain active touch listeners on `ChaptersSeekBar` during cast sessions. On drag (`onProgressChanged`), immediately update `currentDisplaySeek` and `playbackCurrentTime`.
- **Deferred Seek:**
  - In `CastChannelSession`:
    - Add `@Volatile private var pendingSeekPositionMs: Long? = null`.
    - If `seekTo(pos)` is called while `mediaSessionId == 0` (stream still loading on TV): store `pendingSeekPositionMs = pos`.
    - Once `handleMediaStatus()` receives `mediaSessionId > 0`: check if `pendingSeekPositionMs != null`, execute the pending `SEEK` command, and clear the variable.

### 3. Play/Pause State Sync
In `CastPlayerUi.kt`:
- Map remote `CastPlayerState` to local player UI methods:
  - `CastPlayerState.PLAYING` -> `player.UIs().call { it.onPlaying() }`
  - `CastPlayerState.PAUSED` -> `player.UIs().call { it.onPaused() }`
  - `CastPlayerState.BUFFERING` -> `player.UIs().call { it.onBuffering() }`
- Clicking the play/pause button while casting routes transport commands to `session.play()` or `session.pause()`.

---

## Error Recovery & Watchdog Timer

### Watchdog Mechanism in `CastPlayerUi`
- When `session.loadMedia()` is invoked, schedule a 10-second watchdog runnable on the main handler.
- If the session transitions to `PLAYING` or `BUFFERING`, cancel the watchdog.
- If the watchdog expires without playback starting, or if the receiver sends `idleReason == "ERROR"`:
  1. Notify the user with a Toast: `R.string.cast_stream_error` ("Unable to stream to TV. Resuming on device.").
  2. Disconnect remote media control and resume local player playback (`player.play()`).
  3. Cleanly stop `CastMediaProxyServer`.

---

## Testing & Verification Plan

### Automated Unit Tests
1. **`CastMediaProxyServerTest`**:
   - Verify `/stream/audio` serves audio byte streams with HTTP 200 and HTTP 206 Partial Content.
   - Verify CORS headers (`Access-Control-Allow-Origin: *`, `Access-Control-Allow-Methods`, `Access-Control-Allow-Headers`) are returned on `/stream/audio`.
   - Verify `getLocalIpAddress(targetHost)` selects the correct Wi-Fi subnet when mocked against cellular and Wi-Fi interfaces.
2. **`CastChannelSessionTest`**:
   - Verify MIME type resolution returns `"audio/mpeg"` for audio proxy streams and `"application/dash+xml"` for DASH manifests.
   - Verify `pendingSeekPositionMs` is dispatched upon receiving the first `mediaSessionId`.
   - Verify `setVolume(float)` transmits the correct Cast V2 JSON payload.
3. **`MainPlayerGestureListenerTest`**:
   - Verify `onScrollVolume` delegates to `CastSession.setVolume` when `CastSessionManager.isConnected` is true.

### Manual Verification Scenarios
1. **Direct Chromecast Video Casting**: Cast a 1080p YouTube video -> verify playback starts cleanly on TV without stalling on the logo.
2. **SoundCloud Casting**: Play a SoundCloud track -> verify audio plays from TV speakers, album art displays, and local phone audio remains silent.
3. **Seek Bar Scrubbing**: Drag seek bar on phone -> verify TV playback seeks to the selected position and time badges update.
4. **Volume Gesture**: Swipe up/down on phone screen -> verify TV audio volume increases/decreases and volume circular HUD appears.
5. **Disconnect Handoff**: Turn off TV or tap Disconnect in app -> verify phone smoothly resumes playback from the exact second.
