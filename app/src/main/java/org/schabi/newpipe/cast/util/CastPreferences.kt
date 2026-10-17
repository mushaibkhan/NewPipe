package org.schabi.newpipe.cast.util

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

object CastPreferences {

    enum class PlaybackMode(val value: String) {
        DIRECT_PLAYER("direct"),
        YOUTUBE_APP("youtube_app")
    }

    fun fromValue(value: String?): PlaybackMode {
        return when (value) {
            PlaybackMode.YOUTUBE_APP.value -> PlaybackMode.YOUTUBE_APP
            else -> PlaybackMode.DIRECT_PLAYER
        }
    }

    fun getPlaybackMode(context: Context): PlaybackMode {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.cast_playback_mode_key)
        val defaultVal = context.getString(R.string.cast_playback_mode_default_value)
        val value = prefs.getString(key, defaultVal)
        return fromValue(value)
    }
}
