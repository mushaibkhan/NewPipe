package org.schabi.newpipe.cast.ui

import android.support.v4.media.session.PlaybackStateCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.cast.model.CastPlayerState

class CastMediaSessionStateTest {

    @Test
    fun testCastStateMapsToPlaybackStateCompat() {
        assertEquals(
            PlaybackStateCompat.STATE_PLAYING,
            CastMediaSessionMapper.toPlaybackStateCompat(CastPlayerState.PLAYING)
        )
        assertEquals(
            PlaybackStateCompat.STATE_PAUSED,
            CastMediaSessionMapper.toPlaybackStateCompat(CastPlayerState.PAUSED)
        )
        assertEquals(
            PlaybackStateCompat.STATE_BUFFERING,
            CastMediaSessionMapper.toPlaybackStateCompat(CastPlayerState.BUFFERING)
        )
        assertEquals(
            PlaybackStateCompat.STATE_NONE,
            CastMediaSessionMapper.toPlaybackStateCompat(CastPlayerState.IDLE)
        )
    }

    @Test
    fun testCastPlaybackStateActionsIncludePlayPauseSeek() {
        val actions = CastMediaSessionMapper.CAST_PLAYBACK_ACTIONS
        assertTrue(actions and PlaybackStateCompat.ACTION_PLAY != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_PAUSE != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_PLAY_PAUSE != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_SEEK_TO != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS != 0L)
    }

    @Test
    fun testNegativePositionClampedToZero() {
        assertEquals(0L, CastMediaSessionMapper.clampPosition(-500L))
        assertEquals(0L, CastMediaSessionMapper.clampPosition(0L))
        assertEquals(12345L, CastMediaSessionMapper.clampPosition(12345L))
    }
}
