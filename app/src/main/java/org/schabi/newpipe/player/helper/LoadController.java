package org.schabi.newpipe.player.helper;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.upstream.DefaultAllocator;

public class LoadController extends DefaultLoadControl {

    public static final String TAG = "LoadController";

    /**
     * Optimized buffer durations to drastically accelerate video playback start time.
     * - Minimum buffer: 15,000ms (15s instead of default 50s)
     * - Maximum buffer: 50,000ms (50s)
     * - Buffer for playback: 500ms (down from 2,500ms — starts playback up to 5x faster)
     * - Buffer for rebuffer: 1,000ms (down from 5,000ms)
     * - prioritizeTimeOverSizeThresholds: true (plays immediately when 500ms is buffered)
     */
    public static final int BUFFER_FOR_PLAYBACK_MS = 500;
    public static final int BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1000;
    public static final int MIN_BUFFER_MS = 15000;
    public static final int MAX_BUFFER_MS = 50000;

    private boolean preloadingEnabled = true;

    public LoadController() {
        super(
                new DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                C.LENGTH_UNSET,
                true,
                DEFAULT_BACK_BUFFER_DURATION_MS,
                DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME
        );
    }

    @Override
    public void onPrepared() {
        preloadingEnabled = true;
        super.onPrepared();
    }

    @Override
    public void onStopped() {
        preloadingEnabled = true;
        super.onStopped();
    }

    @Override
    public void onReleased() {
        preloadingEnabled = true;
        super.onReleased();
    }

    @Override
    public boolean shouldContinueLoading(final long playbackPositionUs,
                                         final long bufferedDurationUs,
                                         final float playbackSpeed) {
        if (!preloadingEnabled) {
            return false;
        }
        return super.shouldContinueLoading(
                playbackPositionUs, bufferedDurationUs, playbackSpeed);
    }

    public void disablePreloadingOfCurrentTrack() {
        preloadingEnabled = false;
    }
}
