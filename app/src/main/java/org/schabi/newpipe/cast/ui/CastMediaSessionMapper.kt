package org.schabi.newpipe.cast.ui

import android.support.v4.media.session.PlaybackStateCompat
import org.schabi.newpipe.cast.model.CastPlayerState

object CastMediaSessionMapper {
    const val CAST_PLAYBACK_ACTIONS: Long =
        PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS

    @JvmStatic
    fun toPlaybackStateCompat(state: CastPlayerState): Int {
        return when (state) {
            CastPlayerState.PLAYING -> PlaybackStateCompat.STATE_PLAYING
            CastPlayerState.PAUSED -> PlaybackStateCompat.STATE_PAUSED
            CastPlayerState.BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
            CastPlayerState.IDLE -> PlaybackStateCompat.STATE_NONE
        }
    }

    @JvmStatic
    fun clampPosition(positionMs: Long): Long {
        return if (positionMs < 0L) 0L else positionMs
    }
}
