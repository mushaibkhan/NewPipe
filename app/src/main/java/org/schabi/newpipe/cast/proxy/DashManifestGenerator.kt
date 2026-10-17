package org.schabi.newpipe.cast.proxy

/**
 * Generates dynamic on-demand MPEG-DASH XML manifests for Chromecast's Default Media Receiver.
 *
 * <p>Chromecast's built-in receiver runs Google's Shaka Player, which natively parses and synchronizes
 * separate ISO-BMFF (MP4) audio and video representations via on-demand DASH manifests.</p>
 */
object DashManifestGenerator {

    /**
     * Generates an MPD manifest referencing the local proxy endpoints for video and audio.
     */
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
        val safeVideoCodec = if (!videoCodec.isNullOrEmpty()) videoCodec else "avc1.4d401f"
        val safeAudioCodec = if (!audioCodec.isNullOrEmpty()) audioCodec else "mp4a.40.2"
        val safeDuration = if (durationSeconds > 0) durationSeconds else 0
        val safeVideoBitrate = if (videoBitrate > 0) videoBitrate else 3000000L
        val safeAudioBitrate = if (audioBitrate > 0) audioBitrate else 128000L
        val safeWidth = if (width > 0) width else 1920
        val safeHeight = if (height > 0) height else 1080

        return """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011"
     profiles="urn:mpeg:dash:profile:isoff-on-demand:2011"
     type="static"
     mediaPresentationDuration="PT${safeDuration}S"
     minBufferTime="PT1.5S">
  <Period>
    <AdaptationSet mimeType="$videoMime" codecs="$safeVideoCodec" subsegmentAlignment="true">
      <Representation id="video_stream" bandwidth="$safeVideoBitrate" width="$safeWidth" height="$safeHeight">
        <BaseURL>$videoUrl</BaseURL>
      </Representation>
    </AdaptationSet>
    <AdaptationSet mimeType="$audioMime" codecs="$safeAudioCodec" subsegmentAlignment="true">
      <Representation id="audio_stream" bandwidth="$safeAudioBitrate">
        <BaseURL>$audioUrl</BaseURL>
      </Representation>
    </AdaptationSet>
  </Period>
</MPD>
        """.trimIndent()
    }
}
