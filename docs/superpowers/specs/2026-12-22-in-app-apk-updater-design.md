# Design: In-App APK Updater via GitHub Releases (`mushaibkhan/NewPipe`)

**Date:** 2026-12-22  
**Status:** Ready for user approval (builder review complete)  
**Target Branch:** `merge/upstream-0.29.4` (applied *after* the upstream `0.29.4` merge spec)  
**Release Source:** `https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest` (public repo, kept as-is)

## Intent & Why

We decided to keep `mushaibkhan/NewPipe` public as-is (skipping moving to a private repo) and add a real **in-app update option** that checks our fork's GitHub Releases, downloads the updated APK directly inside the app with live progress, and launches Android's package installer.

Today's updater cannot update our fork:
- `NewVersionWorker.kt` hardcodes `https://newpipe.net/api/data.json` (official upstream releases) and only opens a browser URL (`Intent.ACTION_VIEW`).
- `ReleaseVersionUtil.kt` disables checks unless the installed APK is signed with TeamNewPipe's official release certificate.
- `AndroidManifest.xml` does not declare `REQUEST_INSTALL_PACKAGES`, and there is no in-app APK downloader, checksum check, or `FileProvider` cache path for update APKs.
- `mushaibkhan/NewPipe` currently has no GitHub Releases, and `.github/workflows/build-release-apk.yml` only produces an unsigned artifact.

## Goals

- Check `https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest` for updates (both automatically on the existing consent/expiry schedule and manually from **Settings → Updates → Check for updates**).
- Compare the remote release against the installed app version reliably (handling `vX.Y.Z` tags, optional `version_code` metadata in release body/assets, and avoiding false update prompts on already up-to-date installs).
- Provide an in-app **Update Available** dialog showing version, release notes, and **Download & Install** (reachable both from manual check in Settings and by tapping the update notification).
- Download the release `.apk` directly inside the app via OkHttp (already in the project) into `cacheDir/updates/`, showing live download progress (bytes / percentage) and supporting cancellation and clean error states.
- Verify SHA-256 checksum if the release includes a matching `.sha256` asset or checksum line (fail safely and delete the corrupted file on mismatch).
- Handle Android 8+ "Install unknown apps" permission (`PackageManager.canRequestPackageInstalls()` → redirect to `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` and resume cleanly when granted).
- Launch Android's package installer using an isolated `FileProvider` (`ApkUpdateFileProvider` with `${applicationId}.update_provider` and `res/xml/update_provider_paths.xml`) and clean up stale APKs in `cacheDir/updates/`.
- Keep debug and continuous builds safe: require exact `BuildConfig.APPLICATION_ID == "org.schabi.newpipe"` and `!BuildConfig.DEBUG` (excluding `.debug*` and `.continuous*` builds). Allow **manual** update checks to report whether a newer release exists (and clearly warn if installing a release APK over a debug/continuous package ID won't replace it).
- Include a separate GitHub Actions workflow (`.github/workflows/fork-release.yml`) to build, sign via GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), generate a `.sha256` checksum, and publish a normal (non-prerelease) GitHub Release on `mushaibkhan/NewPipe` when a `v*` tag is pushed or triggered manually.

## Non-Goals

- Changing repository visibility (user explicitly chose to keep `mushaibkhan/NewPipe` public).
- Silent / root / background installation without Android's standard user-confirmation package installer prompt.
- Delta/binary patch updates (full signed APK download only).
- Supporting multiple CPU ABI split APKs unless a release actually provides them (standard universal release APK, matching upstream's `assembleRelease`).
- Replacing TeamNewPipe's `.github/workflows/build-release-apk.yml` (leave upstream's file untouched; add a fork-specific workflow).
- Embedding any GitHub token or signing secret in the app or repo.

## Anti-Goals

- Silently installing or executing an unverified/corrupted APK if download fails or SHA-256 mismatches.
- Modifying the third-party `nnf_provider_paths.xml` filepicker provider.
- Breaking NewPipe's existing update consent dialog / opt-in toggle (`update_app_key`, `update_check_consent_key`).
- Prompting users with an infinite update loop after installing the latest release (version comparison must match the exact version installed).
- Shipping an unsigned APK through the new release workflow (fail loudly if signing secrets are missing).

## Constraints

- **Target sequencing *(my call)*:** Build on top of `merge/upstream-0.29.4` *after* the approved upstream `0.29.4` merge is complete, so updater/settings changes aren't redone across Room 3 and upstream's Compose settings additions.
- Android `minSdk = 23`, `targetSdk = 35`, `compileSdk = 37`.
- Reuse existing project dependencies: OkHttp (`libs.squareup.okhttp`), nanojson (`libs.newpipe.nanojson`), WorkManager, AndroidX `FileProvider`, `NotificationManagerCompat`. No new third-party dependencies.
- All release APKs must be signed with the **same personal keystore** and keep the same `applicationId` (`org.schabi.newpipe`) for Android in-place upgrades to succeed.
- Keep `Checkstyle`, `ktlint`, and `checkDependenciesOrder` passing on `:app:assembleDebug` and `:app:testDebugUnitTest`.

## Approaches

### Option A: GitHub Releases API + OkHttp in-app download & install *(Picked)*
- Query `https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest` directly.
- Stream the `.apk` asset with OkHttp into `cacheDir/updates/` with live progress inside an in-app dialog (and optional ongoing download notification).
- Verify optional SHA-256, check `canRequestPackageInstalls()`, and launch `ACTION_VIEW` with `ApkUpdateFileProvider`.
- **Tradeoff:** Full in-app progress UI, cancellation, SHA-256 verification, and deterministic cache cleanup; ~100–150 lines more code than `DownloadManager`.

### Option B: GitHub Releases API + Android `DownloadManager`
- Same release check, permission flow, and installer launch, but delegate download to system `DownloadManager`.
- **Tradeoff:** Fewer lines and built-in OS background download retries, but weaker in-app progress UI and messier verification/cleanup.

**Decision:** The user selected **Option A**.

## Decided Design

### 1. Release Check & Version Parsing (`update/` package or `NewVersionWorker.kt`)
- Endpoint: `https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest` (header `Accept: application/vnd.github+json`).
- Parse via existing `nanojson`:
  - `tag_name` (e.g., `v0.29.4` or `v0.29.4-fork.1`)
  - `name`, `body` (release notes; optional `version_code: <int>` line if present)
  - `html_url` (fallback link if no `.apk` asset exists)
  - `assets[]`: find the first non-unsigned `.apk` asset (`browser_download_url`, `size`, `name`) and optional matching `<apk>.sha256` asset.
- Version comparison rule:
  - If `version_code` is provided in release metadata, compare `remoteVersionCode > BuildConfig.VERSION_CODE` (primary source of truth).
  - Otherwise compare parsed semantic version (`major.minor.patch` plus optional trailing `-fork.N` suffix, ignoring leading `v`) against `BuildConfig.VERSION_NAME`, where a post-release fork suffix (`0.29.4-fork.1`) sorts **newer** than bare `0.29.4` (and `0.29.4-fork.2` > `0.29.4-fork.1`).
  - Publish `-fork.N` releases as **normal** GitHub Releases (not pre-releases or drafts), because `/releases/latest` ignores pre-releases.
  - Pure Kotlin helper with JVM unit tests covering equal, newer, older, `-fork.N` patch ordering, and missing-asset cases.
- Update `ReleaseVersionUtil.kt`:
  - Keep `isLastUpdateCheckExpired` and `coerceUpdateCheckExpiry` unchanged (6–72h caching via `expires`/default 6h).
  - Replace the TeamNewPipe-only cert check with `isUpdatableBuild`:
    - Auto-checks and consent prompt require `!BuildConfig.DEBUG && BuildConfig.APPLICATION_ID == "org.schabi.newpipe"` (excludes both `.debug*` and `.continuous*` builds, which inherit `release` with `DEBUG == false` and debug-key signing).
    - Add an optional `FORK_RELEASE_CERT_SHA256` constant (nullable/blank until the user creates their personal keystore); when populated, `isUpdatableBuild` also verifies `PackageInfoCompat.hasSignatures(...)` against it to prevent signature-mismatch prompts on foreign `org.schabi.newpipe` installs.
    - Manual checks (**Settings → Updates → Check for updates**) always run so the user can test update discovery on any build; if the installed build is debug/continuous or mismatched cert, clearly warn before attempting install.
- Keep `MainActivity.java`'s consent prompt working for non-debug builds (or gated by `isUpdatableBuild`), preserving `update_app_key` and `update_check_consent_key`.

### 2. In-App Download & Install Flow
- **Manifest & FileProvider:**
  - Add `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />`.
  - Add tiny `ApkUpdateFileProvider : FileProvider()` registered in `AndroidManifest.xml` with `android:authorities="${applicationId}.update_provider"`, `android:exported="false"`, `android:grantUriPermissions="true"`, pointing to `app/src/main/res/xml/update_provider_paths.xml`:
    ```xml
    <paths>
        <cache-path name="updates" path="updates/" />
    </paths>
    ```
- **Downloader (`AppUpdateDownloader`):**
  - Uses OkHttp (respecting redirects, connect/read timeouts, User-Agent header).
  - Writes to `cacheDir/updates/<sanitized-name>.apk.part`, reports `(bytesRead, totalBytes)` on the main thread, supports `cancel()` (deleting partial file).
  - If a `.sha256` asset URL is present, fetches the expected hex digest and verifies SHA-256 before renaming `.part` → `.apk`; deletes on mismatch and surfaces an error.
  - Cleans up old `.apk` / `.part` files in `cacheDir/updates/` before starting a new download (and on app startup if unused).
- **UI Entry Points:**
  - **Update notification:** tapping opens `UpdateDialogActivity` (or routes into `MainActivity` / `SettingsActivity`) showing the **Update Available** dialog instead of opening an external browser.
  - **Manual check in `UpdateSettingsFragment`:** shows checking toast/state, then either "up to date" toast, error toast, or opens the same **Update Available** dialog immediately.
  - **Update Available dialog:** displays current version → new version, release notes (scrolled, plain text/basic formatting), APK size, **Later**, and **Download & Install**.
    - During download: horizontal progress bar + MB/total + percentage + **Cancel**.
    - When ready: checks `packageManager.canRequestPackageInstalls()` on API 26+. If false, explains why and opens `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` (`package:<packageName>`); when returning with permission granted, lets the user tap **Install** (or launches automatically).
    - Launches `Intent(Intent.ACTION_VIEW)` with `application/vnd.android.package-archive`, `FileProvider` URI, `FLAG_GRANT_READ_URI_PERMISSION`, and `FLAG_ACTIVITY_NEW_TASK`.

### 3. Release Workflow (`.github/workflows/fork-release.yml`)
- Triggers on `push: tags: ['v*']` and `workflow_dispatch` (with optional `version_code` / `version_name_suffix` inputs).
- Checks that required secrets exist (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) and fails loudly with a clear message if missing.
- Sets version metadata consistently: uses `-DversionCodeOverride` when provided (or falls back to `NEWPIPE_VERSION_CODE` in `buildSrc/src/main/kotlin/ProjectConfig.kt`) and passes `-DversionNameSuffix` if the tag carries a `-fork.N` suffix that isn't already in `NEWPIPE_VERSION_NAME`. *(Builder ensures the workflow validates `versionCode` strictly increases vs. the previous tag or warns clearly.)*
- Builds `./gradlew :app:assembleRelease`, signs/verifies with `apksigner` (or Gradle signing env vars), renames to `NewPipe-fork-<version>.apk`, generates `NewPipe-fork-<version>.apk.sha256`, and creates/updates a normal (non-prerelease) GitHub Release via `gh release create` / `softprops/action-gh-release` including `version_code: <CODE>` in the release body.

### 4. Verification Criteria
- Unit tests (`./gradlew :app:testDebugUnitTest`):
  - Release JSON parsing (valid release, missing APK asset, optional `.sha256` asset, malformed JSON, `version_code` extraction).
  - Version comparison (`v0.29.4` vs `0.29.3`, equal, older, `-fork.1` suffixes, `version_code` precedence).
  - SHA-256 verification helper (matching digest, mismatched digest, empty/invalid digest).
  - Filename sanitization / cache cleanup helper.
- Build & linters:
  - `./gradlew :app:assembleDebug` passes Checkstyle, ktlint, `checkDependenciesOrder`, and compiles cleanly with `REQUEST_INSTALL_PACKAGES` + `ApkUpdateFileProvider`.
  - Release workflow YAML lints cleanly (syntax valid).
- Manual device checklist:
  1. Manual check in **Settings → Updates → Check for updates** when no release exists → shows clean "no release / up to date" feedback without crashing.
  2. Manual check against a published test release → dialog opens with version, notes, and APK size.
  3. **Download & Install** → progress bar fills, SHA-256 verifies, unknown-sources prompt works on API 26+, Android installer opens with the downloaded APK.
  4. Cancelling mid-download deletes the `.part` file cleanly.

## What's Left to the Builder

- Exact package placement (`org.schabi.newpipe.update` vs. alongside `NewVersionWorker.kt`).
- Whether the update dialog is hosted via a lightweight transparent `AppCompatActivity` (e.g., `UpdateDialogActivity` — cleanest for launching from notification pending intents when the app is closed) or a `DialogFragment` routed through `MainActivity`.
- Whether download runs via a coroutine/executor inside the dialog or a foreground/WorkManager task (keep it minimal and ensure rotation/cancel doesn't leak or corrupt the APK).
- Whether signing in `fork-release.yml` uses `apksigner` post-build (zero edits to `app/build.gradle.kts`) or Gradle `signingConfigs` env vars.
- Reusing existing localized update strings where they fit and adding only the minimal new English strings needed in `app/src/main/res/values/strings.xml`.
