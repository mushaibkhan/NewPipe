# Direct Video Cast Proxy Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Enable direct, ad-free 1080p+ video casting to Android TV using an embedded local DASH/HLS proxy and Chromecast Default Media Receiver.

**Architecture:** An embedded HTTP proxy server on the phone serves a dynamically generated MPEG-DASH manifest and proxies byte ranges with CORS headers from YouTube streams to Chromecast's Default Media Receiver (`CC1AD845`), with user preference toggles and fallback.

**Tech Stack:** Kotlin, Java ServerSocket, OkHttp 3, Google Cast V2 Protocol, MPEG-DASH (Shaka Player), Android Preferences.

**Spec:** [2026-10-18-direct-video-cast-proxy-design.md](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/docs/superpowers/specs/2026-10-18-direct-video-cast-proxy-design.md)

## Global Constraints
- Target device runtime: Android TV & Chromecast built-in supporting Cast V2 and Default Media Receiver (`CC1AD845`).
- Upstream HTTP client: Must use `DownloaderImpl.getInstance().client` to preserve cookies, user-agent, poToken, and headers.
- Codec priority: AVC (H.264) for video, AAC/M4A for audio.
- Network interface: Bind to `0.0.0.0` and resolve reachable local Wi-Fi IPv4 for receiver communication.
- No heavy third-party web server dependencies; use lightweight standard Java socket server.

---

### Task 1: Create `DashManifestGenerator` with Unit Tests

**Files:**
- Create: `app/src/main/java/org/schabi/newpipe/cast/proxy/DashManifestGenerator.kt`
- Test: `app/src/test/java/org/schabi/newpipe/cast/proxy/DashManifestGeneratorTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  object DashManifestGenerator {
      fun generateMpd(
          videoUrl: String,
          videoMime: String,
          videoCodec: String?,
          videoBitrate: Long,
          width: Int,
          height: Int,
          audioUrl: String,
          audioMime: String,
          audioCodec: String?,
          audioBitrate: Long,
          durationSeconds: Long
      ): String
  }
  ```

- [ ] **Step 1: Write the failing unit tests for `DashManifestGenerator`**

```kotlin
package org.schabi.newpipe.cast.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashManifestGeneratorTest {

    @Test
    fun testGenerateMpdProducesValidXmlStructure() {
        val mpd = DashManifestGenerator.generateMpd(
            videoUrl = "http://192.168.1.50:8998/stream/video",
            videoMime = "video/mp4",
            videoCodec = "avc1.640028",
            videoBitrate = 3000000L,
            width = 1920,
            height = 1080,
            audioUrl = "http://192.168.1.50:8998/stream/audio",
            audioMime = "audio/mp4",
            audioCodec = "mp4a.40.2",
            audioBitrate = 128000L,
            durationSeconds = 300L
        )

        assertTrue(mpd.contains("<MPD"))
        assertTrue(mpd.contains("mediaPresentationDuration=\"PT300S\""))
        assertTrue(mpd.contains("width=\"1920\""))
        assertTrue(mpd.contains("height=\"1080\""))
        assertTrue(mpd.contains("codecs=\"avc1.640028\""))
        assertTrue(mpd.contains("<BaseURL>http://192.168.1.50:8998/stream/video</BaseURL>"))
        assertTrue(mpd.contains("<BaseURL>http://192.168.1.50:8998/stream/audio</BaseURL>"))
    }
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.DashManifestGeneratorTest"`
Expected: Compilation failure due to missing `DashManifestGenerator`.

- [ ] **Step 3: Implement `DashManifestGenerator`**

```kotlin
package org.schabi.newpipe.cast.proxy

object DashManifestGenerator {

    fun generateMpd(
        videoUrl: String,
        videoMime: String,
        videoCodec: String?,
        videoBitrate: Long,
        width: Int,
        height: Int,
        audioUrl: String,
        audioMime: String,
        audioCodec: String?,
        audioBitrate: Long,
        durationSeconds: Long
    ): String {
        val safeVideoCodec = videoCodec ?: "avc1.4d401f"
        val safeAudioCodec = audioCodec ?: "mp4a.40.2"
        val safeDuration = if (durationSeconds > 0) durationSeconds else 0

        return """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011"
     profiles="urn:mpeg:dash:profile:isoff-on-demand:2011"
     type="static"
     mediaPresentationDuration="PT${safeDuration}S"
     minBufferTime="PT1.5S">
  <Period>
    <AdaptationSet mimeType="$videoMime" codecs="$safeVideoCodec" subsegmentAlignment="true">
      <Representation id="video_stream" bandwidth="$videoBitrate" width="$width" height="$height">
        <BaseURL>$videoUrl</BaseURL>
      </Representation>
    </AdaptationSet>
    <AdaptationSet mimeType="$audioMime" codecs="$safeAudioCodec" subsegmentAlignment="true">
      <Representation id="audio_stream" bandwidth="$audioBitrate">
        <BaseURL>$audioUrl</BaseURL>
      </Representation>
    </AdaptationSet>
  </Period>
</MPD>""".trimIndent()
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.DashManifestGeneratorTest"`
Expected: Test passes.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/cast/proxy/DashManifestGenerator.kt app/src/test/java/org/schabi/newpipe/cast/proxy/DashManifestGeneratorTest.kt
git commit -m "feat(cast): add DashManifestGenerator for direct TV streaming"
```

---

### Task 2: Implement `CastMediaProxyServer` with Unit Tests

**Files:**
- Create: `app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt`
- Test: `app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  class CastMediaProxyServer(private val context: Context) {
      fun start()
      fun stop()
      fun getBaseUrl(): String?
      fun setMediaStreams(
          videoStreamUrl: String,
          audioStreamUrl: String?,
          durationSeconds: Long,
          width: Int = 1920,
          height: Int = 1080
      ): String
  }
  ```

- [ ] **Step 1: Write failing unit test for `CastMediaProxyServer` request handling**

```kotlin
package org.schabi.newpipe.cast.proxy

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Socket
import org.junit.Assert.assertTrue
import org.junit.Test

class CastMediaProxyServerTest {

    @Test
    fun testOptionsPreflightReturnsCorsHeaders() {
        val server = CastMediaProxyServer(testPort = 0)
        server.start()
        val port = server.boundPort
        val socket = Socket("127.0.0.1", port)
        val writer = PrintWriter(socket.getOutputStream(), true)
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

        writer.println("OPTIONS /manifest.mpd HTTP/1.1")
        writer.println("Host: 127.0.0.1:$port")
        writer.println()

        val responseLine = reader.readLine()
        assertTrue(responseLine.contains("200 OK"))

        var line: String? = reader.readLine()
        var hasCors = false
        while (!line.isNullOrEmpty()) {
            if (line.contains("Access-Control-Allow-Origin: *")) {
                hasCors = true
            }
            line = reader.readLine()
        }
        socket.close()
        server.stop()
        assertTrue(hasCors)
    }
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.CastMediaProxyServerTest"`
Expected: Compilation failure due to missing `CastMediaProxyServer`.

- [ ] **Step 3: Implement `CastMediaProxyServer`**

Implement multithreaded `ServerSocket` listening on local IP, handling `GET /manifest.mpd`, `GET /stream/video`, `GET /stream/audio`, `HEAD`, `OPTIONS`, parsing `Range: bytes=X-Y`, piping via `DownloaderImpl.getInstance().client`, and adding CORS headers.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.proxy.CastMediaProxyServerTest"`
Expected: Test passes.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServer.kt app/src/test/java/org/schabi/newpipe/cast/proxy/CastMediaProxyServerTest.kt
git commit -m "feat(cast): implement CastMediaProxyServer for direct TV streaming"
```

---

### Task 3: Integrate Cast Playback Mode Preferences

**Files:**
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/values/settings_keys.xml`
- Modify: `app/src/main/res/xml/video_audio_settings.xml`
- Create: `app/src/main/java/org/schabi/newpipe/cast/util/CastPreferences.kt`

**Interfaces:**
- Produces:
  ```kotlin
  object CastPreferences {
      enum class PlaybackMode {
          DIRECT_PLAYER,
          YOUTUBE_APP
      }
      fun getPlaybackMode(context: Context): PlaybackMode
  }
  ```

- [ ] **Step 1: Write test for `CastPreferences`**

```kotlin
package org.schabi.newpipe.cast.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CastPreferencesTest {
    @Test
    fun testDefaultPlaybackModeIsDirectPlayer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(CastPreferences.PlaybackMode.DIRECT_PLAYER, CastPreferences.getPlaybackMode(context))
    }
}
```

- [ ] **Step 2: Add XML strings and preference entries in `video_audio_settings.xml`**

Add strings:
`cast_playback_mode_title`: "Cast Playback Mode"
`cast_playback_mode_summary`: "Choose between direct TV player or the official YouTube TV app"
`cast_playback_mode_direct`: "Direct Video Player (Recommended)"
`cast_playback_mode_youtube_app`: "YouTube on TV App"

- [ ] **Step 3: Implement `CastPreferences.kt`**

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.util.CastPreferencesTest"`
Expected: Test passes.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/res/values/strings.xml app/src/main/res/values/settings_keys.xml app/src/main/res/xml/video_audio_settings.xml app/src/main/java/org/schabi/newpipe/cast/util/CastPreferences.kt app/src/test/java/org/schabi/newpipe/cast/util/CastPreferencesTest.kt
git commit -m "feat(cast): add Cast Playback Mode preferences"
```

---

### Task 4: Connect `CastPlayerUi` and `CastChannelSession` to `CastMediaProxyServer`

**Files:**
- Modify: `app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt:230-272`
- Modify: `app/src/main/java/org/schabi/newpipe/cast/driver/chromecast/CastChannelSession.kt:210-295`
- Modify: `app/src/main/java/org/schabi/newpipe/cast/session/CastSessionManager.kt`

- [ ] **Step 1: Update `CastPlayerUi` to configure proxy streams when mode is `DIRECT_PLAYER`**
- [ ] **Step 2: Update `CastChannelSession.loadMedia` to target `APP_ID_DEFAULT_MEDIA_RECEIVER` for proxy URLs**
- [ ] **Step 3: Add Partial WakeLock and Wi-Fi Lock in `CastChannelSession` during active streaming**
- [ ] **Step 4: Verify session shutdown stops proxy server and releases locks**
- [ ] **Step 5: Run all Cast unit tests**

Run: `./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.*"`
Expected: All tests pass.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/org/schabi/newpipe/cast/ui/CastPlayerUi.kt app/src/main/java/org/schabi/newpipe/cast/driver/chromecast/CastChannelSession.kt app/src/main/java/org/schabi/newpipe/cast/session/CastSessionManager.kt
git commit -m "feat(cast): wire CastMediaProxyServer to CastPlayerUi and CastChannelSession"
```

---

### Task 5: End-to-End Validation & Verification

**Files:**
- Test verification across the entire cast test suite and build check.

- [ ] **Step 1: Run complete unit test suite for cast module**

Run: `./gradlew testDebugUnitTest --tests "org.schabi.newpipe.cast.*"`
Expected: BUILD SUCCESSFUL, all cast tests pass.

- [ ] **Step 2: Run lint/check on touched files**

Run: `./gradlew checkstyle` or compile verification.

- [ ] **Step 3: Commit and summarize implementation**
