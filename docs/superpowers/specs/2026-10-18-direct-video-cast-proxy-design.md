# Direct Video Casting to Android TV via Local DASH/HLS Proxy

## Executive Summary
When casting YouTube videos to an Android TV or Chromecast device, NewPipe currently delegates playback to the official YouTube on TV receiver (`APP_ID_YOUTUBE = "233637DE"`). This opens the YouTube TV application, which displays advertisements, forces the YouTube UI, and breaks the native NewPipe playback experience.

This specification designs an embedded local HTTP proxy server inside NewPipe. The proxy bridges YouTube's separate 1080p+ adaptive video and audio streams into a dynamic MPEG-DASH manifest (`manifest.mpd`) and serves them directly to Chromecast's built-in **Default Media Receiver** (`APP_ID_DEFAULT_MEDIA_RECEIVER = "CC1AD845"`). This enables clean, ad-free, 1080p native video playback on Android TV while preserving existing Cast controls and providing a toggle for users who prefer the YouTube app.

---

## Technical Problem & Root Cause
1. **CORS & Forbidden Headers**: The Chromecast Default Media Receiver executes an HTML5/JavaScript Shaka Player runtime inside the TV's browser sandbox. Direct `googlevideo.com` stream URLs cannot be loaded directly by the receiver because Google servers reject cross-origin requests from the Cast receiver origin (HTTP 403 Forbidden / CORS origin mismatch).
2. **Adaptive Streams (DASH)**: YouTube delivers 1080p, 1440p, and 4K streams as separate audio and video tracks. Direct progressive MP4s are capped at 720p or 360p. To play 1080p+ without high CPU battery drain from on-device remuxing, Shaka Player on the TV must consume an MPEG-DASH manifest that coordinates both tracks.
3. **Previous Mitigation**: Commit `bd38b01fc` redirected YouTube streams to the native YouTube app on TV via the Lounge/MDX protocol (`flingVideo`) to avoid the CORS/403 failure.

---

## Architecture & System Design

```
+-------------------------------------------------------------+
|                      Android Device                         |
|                                                             |
|  [CastPlayerUi] ---> [CastSessionManager]                   |
|                            |                                |
|                   [CastChannelSession]                      |
|                            |                                |
|                            v                                |
|               [CastMediaProxyServer (HTTP)]                 |
|                     :8998 (0.0.0.0)                         |
|                 /manifest.mpd | /stream                     |
|                            |                                |
|                            v (via DownloaderImpl.client)    |
|                [YouTube / googlevideo.com]                  |
+----------------------------|--------------------------------+
                             | Local Wi-Fi
                             v
+-------------------------------------------------------------+
|               Android TV / Chromecast Device                |
|                                                             |
|    [Default Media Receiver - CC1AD845 (Shaka Player)]       |
|          - Requests: http://<phone_ip>:8998/manifest.mpd    |
|          - Fetches video chunks: /stream/video              |
|          - Fetches audio chunks: /stream/audio              |
|          - Reports playback status via Cast V2 Socket       |
+-------------------------------------------------------------+
```

### 1. `CastMediaProxyServer`
A lightweight, multithreaded HTTP server residing in package `org.schabi.newpipe.cast.proxy`.
- **Socket Lifecycle**:
  - Starts dynamically when a direct cast session begins; shuts down immediately upon disconnect.
  - Listens on an available ephemeral port (defaulting to `8998` if available) on `0.0.0.0`.
  - Discovers the device's local IPv4 Wi-Fi address (e.g. `192.168.1.150`) to construct URLs accessible by the TV.
- **Endpoints**:
  - `GET /manifest.mpd`: Returns the dynamic MPEG-DASH MPD XML document.
  - `GET /stream/video`: Proxies byte ranges for the active video track.
  - `GET /stream/audio`: Proxies byte ranges for the active audio track.
  - `OPTIONS *`: Responds with HTTP 200 and standard CORS headers (`Access-Control-Allow-Origin: *`, `Access-Control-Allow-Methods: GET, HEAD, OPTIONS`, `Access-Control-Allow-Headers: *`).
  - `HEAD /stream/*`: Queries upstream metadata using `DownloaderImpl.getInstance().getClient()` and returns headers with `Content-Length`, `Content-Type`, and `Accept-Ranges: bytes`.
- **Chunk Streaming & Range Handling**:
  - Reads the incoming `Range: bytes=start-end` HTTP header from the TV request.
  - Forwards the request upstream to the extracted `googlevideo.com` URL with the same Range header and NewPipe's configured user agent and cookies.
  - Returns HTTP 206 Partial Content (or 200 OK) with `Content-Range: bytes start-end/total`.
  - Streams response bytes through a 64KB buffer directly to the TV client socket.

### 2. Dynamic DASH Manifest Generation (`DashManifestGenerator`)
For YouTube videos, `DashManifestGenerator` constructs an ISO-BMFF on-demand DASH manifest referencing the proxy endpoints:
```xml
<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011"
     profiles="urn:mpeg:dash:profile:isoff-on-demand:2011"
     type="static"
     mediaPresentationDuration="PT{duration}S"
     minBufferTime="PT1.5S">
  <Period>
    <AdaptationSet mimeType="video/mp4" codecs="{videoCodec}" subsegmentAlignment="true">
      <Representation id="video" bandwidth="{videoBitrate}" width="{width}" height="{height}">
        <BaseURL>http://{host}:{port}/stream/video</BaseURL>
      </Representation>
    </AdaptationSet>
    <AdaptationSet mimeType="audio/mp4" codecs="{audioCodec}" subsegmentAlignment="true">
      <Representation id="audio" bandwidth="{audioBitrate}">
        <BaseURL>http://{host}:{port}/stream/audio</BaseURL>
      </Representation>
    </AdaptationSet>
  </Period>
</MPD>
```
- **Codec Selection**: Selects AVC (H.264) video up to 1080p and AAC/M4A audio to maximize hardware decoding compatibility on all Android TV chipsets.
- **Progressive Fallback**: If adaptive streams are unavailable or for non-YouTube services (SoundCloud, PeerTube), `/stream/video` is served directly with `video/mp4` contentType.

### 3. Cast Session Routing (`CastChannelSession` & `CastPlayerUi`)
- **Settings Toggle**: `cast_playback_mode` in shared preferences:
  - `DIRECT_PLAYER` (Default): Uses `CastMediaProxyServer` + `APP_ID_DEFAULT_MEDIA_RECEIVER` ("CC1AD845").
  - `YOUTUBE_APP`: Uses `APP_ID_YOUTUBE` ("233637DE") with MDX/Lounge `flingVideo`.
- **Media Load Command**:
  - When in direct mode, `CastChannelSession.loadMedia` issues a standard Google Cast `LOAD` command to `urn:x-cast:com.google.cast.media`:
    ```json
    {
      "type": "LOAD",
      "requestId": 1,
      "autoplay": true,
      "currentTime": 0.0,
      "media": {
        "contentId": "http://192.168.1.150:8998/manifest.mpd",
        "streamType": "BUFFERED",
        "contentType": "application/dash+xml",
        "metadata": {
          "metadataType": 0,
          "title": "Video Title",
          "subtitle": "Uploader Name",
          "images": [{ "url": "https://..." }]
        }
      }
    }
    ```
- **Status & Control Synchronization**:
  - The TV sends `MEDIA_STATUS` updates back to NewPipe via `urn:x-cast:com.google.cast.media`.
  - Play, pause, seek, volume, and playback state callbacks operate without modification through existing handlers.

---

## Settings, Fallback & Lifecycle Management

1. **User Preferences**:
   - Location: `app/src/main/res/xml/video_audio_settings.xml`.
   - Title: `Cast Playback Mode` (`@string/cast_playback_mode_title`).
   - Summary: `@string/cast_playback_mode_summary`.
   - Values: `direct` (Default) vs `youtube_app`.
2. **Wi-Fi Client Isolation & Fallback**:
   - If the TV cannot reach the phone proxy (e.g. AP isolation on public/hotel Wi-Fi) or returns a `LOAD_FAILED` error, NewPipe notifies the user and offers a one-tap switch to the YouTube app.
3. **Power Management**:
   - Acquires `PowerManager.PARTIAL_WAKE_LOCK` and `WifiManager.WIFI_MODE_FULL_HIGH_PERF` during active proxy streaming to prevent Android Doze from cutting off the socket connection when the screen locks.
   - Releases all locks and terminates socket threads immediately when casting disconnects.

---

## Verification & Testing
1. **Unit Tests**:
   - `CastMediaProxyServerTest`: Test HTTP request handling, 206 Partial Content headers, Range calculations, and CORS responses.
   - `DashManifestGeneratorTest`: Verify well-formed XML output, duration format (`PT...S`), and codec representation attributes.
   - `CastChannelSessionTest`: Ensure appropriate application ID (`CC1AD845` vs `233637DE`) is launched based on the user setting.
2. **Manual End-to-End Verification**:
   - Connect to an Android TV / Chromecast device.
   - Verify video begins playing directly in the TV's native Cast player overlay without opening the YouTube app.
   - Test 1080p video quality, synchronized audio, seeking, pause/resume, and volume adjustment.
   - Verify behavior with phone screen turned off.
