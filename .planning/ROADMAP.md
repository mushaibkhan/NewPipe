# Roadmap: NewPipe Dev Consolidation & Complete UI Redesign

## Milestone Goal
Consolidate the completed FOSS Cast engine and HTTP 403 / PlaylistStuckException auto-recovery into the active `dev` branch, followed by a ground-up UI/UX overhaul transforming NewPipe into a high-end, modern Android experience adhering to **Taste-Skill** and **UI UX Pro Max** design standards.

---

## Phases

### Phase 1: Dev Consolidation & 403 Recovery Integration
**Status:** Ready to execute
**Goal:** Merge `feat/foss-cast` (with video switching and queue navigation fixes) and `fix/player-403-recovery` (HTTP 403 expiration & stuck playlist auto-healing) into `dev`. Verify zero regressions, run complete test suites, and produce a unified `app-debug.apk`.

- [ ] Task 1.1: Switch to `dev` branch and ensure clean working tree
- [ ] Task 1.2: Merge `fix/player-403-recovery` into `dev`
- [ ] Task 1.3: Merge `feat/foss-cast` (including commit `ce4056d54`) into `dev`
- [ ] Task 1.4: Resolve any subtle integration nuances in `Player.java` or `app/build.gradle.kts`
- [ ] Task 1.5: Run automated test suite (`./gradlew testDebugUnitTest`)
- [ ] Task 1.6: Assemble and verify unified debug APK (`./gradlew assembleDebug`)

---

### Phase 2: Complete UI/UX Redesign (Taste-Skill & UI UX Pro Max)
**Status:** Planned
**Goal:** Modernize NewPipe from its 2016 Material 1 legacy styling into a sleek, editorial, modern Android flagship experience (Swiss typographic hierarchy, dark-mode-first Obsidian palette, edge-to-edge rounded cards, modern bottom sheets, and refined floating player controls).

- [ ] Task 2.1: Modern Design System Foundation (`colors.xml`, `styles.xml`, `dimens.xml`)
  - Deep Obsidian dark theme (`#0D0E12`) & true AMOLED black (`#000000`)
  - Modern elevation tokens (`#16181F`, `#20232B`, `#2A2D37`) with subtle 1px border strokes (`#1AFFFFFF`)
  - Refined Electric Crimson accent (`#FF2B42`) and soft muted metadata typography
- [ ] Task 2.2: Redesign Stream & Channel Feed Cards (`list_stream_item.xml`, `list_channel_item.xml`)
  - 16:9 edge-rounded thumbnails with 14dp squircle corners
  - Frosted glass duration badge pills (`#CC000000`) with crisp typography
  - Circular channel avatar aligned with 2-line title and structured metadata row
- [ ] Task 2.3: Redesign Mini-Player & Main Video Player UI
  - Sleek mini-player bar with rounded top corners, swipe gestures, and clear play/pause/close buttons
  - Modernized player controls overlay (`player_controls.xml`) with translucent controls and refined seek bar
  - Modern quick-action pill strip: Download, Background, Popup, Add to, Cast
- [ ] Task 2.4: Modernize Top App Bar & Navigation Drawer / Tabs
  - Clean top app bar with rounded search pill and icon micro-animations
  - Modern bottom sheet playlist drawer replacing legacy overlay
- [ ] Task 2.5: Integration Build, Visual Audit & Test Verification
  - Verification on device and screenshots/recording
