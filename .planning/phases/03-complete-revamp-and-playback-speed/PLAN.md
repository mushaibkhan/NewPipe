# Phase 3 Plan: Ground-Up Visual Revamp, Landscape Lock Fix & Playback Startup Acceleration

## Overview
This phase directly addresses the three core issues:
1. **Complete Visual Revamp (Anti-Legacy Overhaul)**:
   - Modernize the Top Toolbar & Main Screen: Remove legacy 2014 full-bleed red top blocks; transition to sleek Obsidian dark canvas (`#0D0E12`) with calibrated surface elevation (`#14161E`).
   - Modernize Tab Bar: Style tabs with modern active/inactive state color list (active: `#FF2B42` Electric Crimson, inactive: `#8F94A3` sleek muted silver) and rounded pill indicators on clean surface backdrop.
   - Video Detail Page Revamp: Add prominent modern YouTube-style **Subscribe Pill** button (`#FF2B42`), elevated rounded description card, and refined channel avatar header.
   - Modern Card Surfaces: Refine feed items with squircle rounded corners, frosted duration badges, and clean spacing.
2. **Fix Landscape Fullscreen Lock**:
   - Resolve orientation bug where `activity.setRequestedOrientation(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)` locks the entire app in landscape mode after exiting fullscreen or collapsing the player.
   - Ensure `ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED` is automatically restored on fullscreen exit, bottom sheet collapse, or fragment teardown.
3. **Drastically Accelerate Video Playback Startup**:
   - Optimize ExoPlayer `LoadControl` buffer parameters: reduce `bufferForPlaybackMs` from 2,500ms down to 500ms, and `bufferForPlaybackAfterRebufferMs` from 5,000ms down to 1,000ms.
   - Enable `prioritizeTimeOverSizeThresholds(true)` so playback triggers immediately on initial buffer arrival instead of waiting for multiple megabytes of video+audio chunks.

---

## Detailed Implementation Steps

### Workstream A: Fix Landscape Fullscreen Lock Bug
- **File**: `app/src/main/java/org/schabi/newpipe/fragments/detail/VideoDetailFragment.java`
  - In `onFullscreenStateChanged(final boolean fullscreen)`:
    - When `fullscreen == false`, restore `activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)`.
  - In `setupBottomPlayer()` bottom sheet callback:
    - In `STATE_COLLAPSED` and `STATE_HIDDEN`, ensure `activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)` is called.
  - In `onStop()` / `onDestroyView()`:
    - Ensure default orientation is restored if the fragment was destroyed or hidden while in fullscreen.
- **File**: `app/src/main/java/org/schabi/newpipe/player/ui/MainPlayerUi.java`
  - In `toggleFullscreen()`:
    - When exiting fullscreen, ensure requested orientation is released back to system sensor if locked.

### Workstream B: Accelerate Video Playback Startup Latency
- **File**: `app/src/main/java/org/schabi/newpipe/player/helper/LoadController.java`
  - Re-architect `LoadController` using `DefaultLoadControl.Builder`:
    - `setBufferDurationsMs(15000, 50000, 500, 1000)`:
      - Minimum buffer: 15 seconds (down from 50s)
      - Maximum buffer: 50 seconds
      - **Buffer for Playback**: 500ms (down from 2,500ms — **5x faster start**)
      - **Buffer for Rebuffer**: 1,000ms (down from 5,000ms)
    - `setPrioritizeTimeOverSizeThresholds(true)`:
      - ExoPlayer will prioritize playing as soon as 500ms of audio+video is ready, eliminating the 2-3 second blank buffering spinner.

### Workstream C: Radical Visual Revamp
1. **Modernize Top Toolbar & Status Bar**:
   - File: `app/src/main/res/values/styles.xml`
     - Change DarkTheme & BlackTheme Toolbar / Actionbar background from bright red to deep Obsidian dark (`?attr/windowBackground` / `#0D0E12`).
     - Set status bar color to seamless dark canvas.
2. **Modernize Main Tabs Layout**:
   - File: `app/src/main/res/color/selector_tab_icon_modern.xml` (Create ColorStateList with checked: `#FF2B42`, default: `#8F94A3`).
   - File: `app/src/main/java/org/schabi/newpipe/fragments/MainFragment.java`
     - Update `updateTabsPositionAndStyle` to use `selector_tab_icon_modern` and `windowBackground` canvas instead of flat red.
3. **Modernize Video Detail Page with Subscribe Pill**:
   - File: `app/src/main/res/drawable/bg_subscribe_pill.xml` (24dp pill shape with `#FF2B42` and ripple).
   - File: `app/src/main/res/layout/fragment_video_detail.xml`
     - Add prominent Subscribe Pill Button right next to channel name in the uploader row.
     - Wrap video description in an elevated card container (`#16181F` surface with 12dp rounded corners and subtle border).
4. **Build, Test, and Verify**:
   - Compile with `assembleDebug`.
   - Run unit tests to ensure zero regressions.
