# Roadmap: NewPipe Dev Consolidation & Complete UI Redesign

## Milestone Goal
Consolidate the completed FOSS Cast engine and HTTP 403 / PlaylistStuckException auto-recovery into the active `dev` branch, followed by a ground-up UI/UX overhaul transforming NewPipe into a high-end, modern Android experience adhering to **Taste-Skill** and **UI UX Pro Max** design standards.

---

## Phases

### Phase 1: Dev Consolidation & 403 Recovery Integration
**Status:** Completed
**Goal:** Merge `feat/foss-cast` (with video switching and queue navigation fixes) and `fix/player-403-recovery` (HTTP 403 expiration & stuck playlist auto-healing) into `dev`. Verify zero regressions, run complete test suites, and produce a unified `app-debug.apk`.

- [x] Task 1.1: Switch to `dev` branch and ensure clean working tree
- [x] Task 1.2: Merge `fix/player-403-recovery` into `dev`
- [x] Task 1.3: Merge `feat/foss-cast` (including commit `ce4056d54`) into `dev`
- [x] Task 1.4: Resolve any subtle integration nuances in `Player.java` or `app/build.gradle.kts`
- [x] Task 1.5: Run automated test suite (`./gradlew testDebugUnitTest`)
- [x] Task 1.6: Assemble and verify unified debug APK (`./gradlew assembleDebug`)

---

### Phase 2: Complete UI/UX Redesign (Taste-Skill & UI UX Pro Max)
**Status:** Completed on branch `feat/ui-redesign-taste`
**Goal:** Modernize NewPipe from its 2016 Material 1 legacy styling into a sleek, editorial, modern Android flagship experience (Swiss typographic hierarchy, dark-mode-first Obsidian palette, edge-to-edge rounded cards, modern bottom sheets, and refined floating player controls).

- [x] Task 2.1: Modern Design System Foundation (`colors.xml`, `styles.xml`, `dimens.xml`)
  - Deep Obsidian dark theme (`#0D0E12`) & true AMOLED black (`#000000`)
  - Modern elevation tokens (`#16181F`, `#20232B`, `#2A2D37`) with subtle 1px border strokes (`#1AFFFFFF`)
  - Refined Electric Crimson accent (`#FF2B42`) and soft muted metadata typography
- [x] Task 2.2: Redesign Stream & Channel Feed Cards (`list_stream_item.xml`, `list_channel_item.xml`, `list_playlist_item.xml`)
  - 16:9 edge-rounded thumbnails with 12dp / 14dp squircle corners via ShapeableImageView
  - Frosted glass duration badge pills (`#D9000000`, 6dp corner radius) with crisp typography
  - Circular channel avatar aligned with 2-line title and structured metadata row
- [x] Task 2.3: Redesign Mini-Player & Main Video Player UI
  - Sleek mini-player bar with rounded top corners, swipe gestures, and clear play/pause/close buttons
  - Modernized player controls overlay (`player.xml`) with frosted circular play/pause and small prev/next controls
  - Modern quick-action pill strip: Download, Background, Popup, Add to, Cast
- [x] Task 2.4: Modernize Top App Bar & Navigation Drawer / Tabs
  - Clean top app bar with rounded search pill (`@drawable/bg_pill_search`)
  - Modern bottom sheet playlist drawer replacing legacy overlay
- [x] Task 2.5: Integration Build, Visual Audit & Test Verification
  - Checkstyle, Ktlint, and unit tests passing cleanly
  - Assembled `app-debug.apk` successfully verified

---

### Phase 3: Ground-Up Visual Revamp, Orientation Lock Resolution & Playback Startup Acceleration
**Status:** Completed on branch `feat/ui-redesign-taste`
**Goal:** Deliver a true modern revamp (eliminating the legacy solid red top blocks), eliminate the fullscreen landscape orientation lock bug, and accelerate video playback startup latency to 5x speed.

- [x] Task 3.1: Eliminate Fullscreen Landscape Orientation Lock
  - In `VideoDetailFragment.java`, restore `ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED` on `onFullscreenStateChanged(false)`, bottom sheet `STATE_COLLAPSED` & `STATE_HIDDEN`, and `onDestroyView()`.
  - Ensure orientation follows the system sensor whenever exiting fullscreen or returning to feeds.
- [x] Task 3.2: Accelerate Video Playback Startup Latency
  - Re-architect `LoadController.java` with low-latency buffering constants:
    - Initial playback buffer reduced from 2,500ms to **500ms** (starts 5x faster).
    - Rebuffer buffer reduced from 5,000ms to **1,000ms**.
    - Enabled `prioritizeTimeOverSizeThresholds = true` for immediate playback on chunk arrival.
- [x] Task 3.3: Radical Visual Revamp
  - Redesigned Top Toolbar: Replaced solid red banner with seamless Obsidian dark canvas (`#0D0E12`) and AMOLED black (`#000000`) with a subtle 1px divider.
  - Overhauled Main Navigation Tabs: Styled tabs with dynamic active/inactive state list (`#FF2B42` Electric Crimson vs `#8F94A3` muted silver) and 3dp rounded indicators on surface canvas.
  - Created modern 24dp pill drawables (`bg_subscribe_pill.xml`, `bg_subscribed_pill.xml`) and modernized channel subscribe buttons.
  - Styled video stream descriptions with elevated card surfaces (`bg_card_surface.xml`).
- [x] Task 3.4: Quality Verification & APK Assembly
  - Verified Checkstyle, Unit Tests, and `assembleDebug` with zero errors.
  - Fresh debug APK generated at `app/build/outputs/apk/debug/app-debug.apk`.

