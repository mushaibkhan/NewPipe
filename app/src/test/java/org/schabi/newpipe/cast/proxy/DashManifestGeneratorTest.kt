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

    @Test
    fun testGenerateMpdDefaultsCodecsWhenNull() {
        val mpd = DashManifestGenerator.generateMpd(
            videoUrl = "http://localhost:8998/stream/video",
            videoMime = "video/mp4",
            videoCodec = null,
            videoBitrate = 0L,
            width = 1280,
            height = 720,
            audioUrl = "http://localhost:8998/stream/audio",
            audioMime = "audio/mp4",
            audioCodec = null,
            audioBitrate = 0L,
            durationSeconds = 60L
        )

        assertTrue(mpd.contains("codecs=\"avc1.4d401f\""))
        assertTrue(mpd.contains("codecs=\"mp4a.40.2\""))
        assertTrue(mpd.contains("mediaPresentationDuration=\"PT60S\""))
    }
}
