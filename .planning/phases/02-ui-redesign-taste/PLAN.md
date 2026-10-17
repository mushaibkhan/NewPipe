# Phase 2 Plan: Complete UI/UX Redesign (Taste-Skill & UI UX Pro Max)

## Objective
Transform NewPipe from legacy 2016-era Android styling into an editorial, high-end, modern Android flagship application. Apply Swiss typographic rigor, deep obsidian dark palettes, edge-to-edge rounded cards, glassmorphic badges, sleek floating media controls, and refined micro-interactions.

---

## Design Principles (Taste-Skill & UI UX Pro Max)
1. **Anti-Generic Obsidian & Black Palette**:
   - Replace flat grey `#222222` with a deep calibrated `#0D0E12` dark background and true AMOLED `#000000` option.
   - Use layered surface elevation: Surface-1 (`#16181F`), Surface-2 (`#20232B`), Surface-3 (`#282C37`).
   - Add subtle glassmorphism borders (`1px` `#14FFFFFF` on dark surfaces) for crisp separation without harsh dividers.
   - Replace standard red `#e53935` with modern Electric Crimson (`#FF2B42`) as primary brand accent.

2. **Refined Typography & Hierarchy**:
   - Title: Crisp, bold high-contrast text (`#F5F6F8`), max 2 lines with proper line height (tight leading, no awkward orphan wraps).
   - Subtitle & Metadata: Balanced opacity (`#8F94A3`), structured dot separation (`Channel • 1.2M views • 2 days ago`).
   - Badges: Micro-pill duration overlays (`#D9000000`, 6dp corner radius, 11sp bold text, 4dp horizontal padding).

3. **Feed & Card Aesthetics (`list_stream_item.xml`, `list_channel_item.xml`)**:
   - 16:9 thumbnail ratio with 14dp rounded squircle corners.
   - Channel avatar cleanly nested beside title and metadata.
   - 3-dot action button with generous 48dp touch target and ripple effect.

4. **Player & Bottom Controls (`player_controls.xml`, `fragment_player.xml`)**:
   - Bottom Action Pills: Modern pill buttons (`Download`, `Background`, `Popup`, `Add to`, `Cast`) with rounded borders and soft icon tints.
   - Scrub Bar: Refined, modern track with animated thumb and timestamp chips.
   - Mini Player: Floating rounded surface with smooth progress indicator on the bottom edge.

5. **Navigation & Top Bar**:
   - Modern top app bar with rounded search pill, crisp vector icons, and uncluttered layout.
   - Modern bottom navigation bar or tab indicator pills.

---

## Detailed Tasks

### Task 2.1: Design Tokens & System Foundation
- Update [colors.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/values/colors.xml):
  - Calibrated dark theme colors (`dark_background_color`, `dark_card_item_background_color`, `dark_card_item_contrast_color`, `dark_separator_color`, `dark_settings_accent_color`).
  - True AMOLED black colors (`black_background_color`, `black_card_item_background_color`, etc.).
  - Accent colors: Electric Crimson `#FF2B42`.
- Update [dimens.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/values/dimens.xml):
  - Card corner radius (14dp), badge padding, typography scale.
- Update [styles.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/values/styles.xml) & [styles_misc.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/values/styles_misc.xml):
  - Modern card styles, ripple effects, bottom sheet styles.

### Task 2.2: Stream & Feed Item Overhaul
- Update [list_stream_item.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/layout/list_stream_item.xml) and related grid layouts:
  - Rounded thumbnail card container.
  - Duration pill positioning and styling.
  - Channel avatar layout and title typography.
- Update [list_channel_item.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/layout/list_channel_item.xml) & [list_playlist_item.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/layout/list_playlist_item.xml).

### Task 2.3: Player Controls & Mini-Player Overhaul
- Update [player_controls.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/layout/player_controls.xml):
  - Translucent pill buttons for play/pause/skip.
  - Modern seekbar with smooth thumb.
- Update [fragment_player.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/layout/fragment_player.xml) & action buttons strip:
  - Modern rounded pill quick action buttons (Download, Background, Popup, Add to, Cast).
- Update mini-player layout for clean floating surface appearance.

### Task 2.4: Top Bar & Drawer / Bottom Navigation Overhaul
- Update [activity_main.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/layout/activity_main.xml) & [toolbar_search.xml](file:///home/musahibkhan/Desktop/CodeenTechnologies/newpipe/app/src/main/res/layout/toolbar_search.xml):
  - Rounded search pill.
  - Modern iconography and title styling.

### Task 2.5: Build, Automated Tests & Visual Verification
- Compile and assemble debug APK:
  ```bash
  JAVA_HOME=/home/musahibkhan/jdk-21 ./gradlew assembleDebug
  ```
- Run test suite:
  ```bash
  JAVA_HOME=/home/musahibkhan/jdk-21 ./gradlew testDebugUnitTest
  ```
- Verify APK on device/emulator and capture screenshots.
