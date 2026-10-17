package org.schabi.newpipe.cast.util

import org.junit.Assert.assertEquals
import org.junit.Test

class CastPreferencesTest {

    @Test
    fun testDefaultPlaybackModeIsDirectPlayer() {
        assertEquals(CastPreferences.PlaybackMode.DIRECT_PLAYER, CastPreferences.fromValue(null))
        assertEquals(CastPreferences.PlaybackMode.DIRECT_PLAYER, CastPreferences.fromValue(""))
        assertEquals(CastPreferences.PlaybackMode.DIRECT_PLAYER, CastPreferences.fromValue("direct"))
    }

    @Test
    fun testYouTubeAppPlaybackMode() {
        assertEquals(CastPreferences.PlaybackMode.YOUTUBE_APP, CastPreferences.fromValue("youtube_app"))
    }
}
