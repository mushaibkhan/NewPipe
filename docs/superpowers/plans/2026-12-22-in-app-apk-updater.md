# In-App APK Updater (GitHub Releases) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace NewPipe's upstream browser-only update checker with a GitHub Releases in-app APK updater targeting `mushaibkhan/NewPipe`, complete with OkHttp streaming download, optional SHA-256 verification, unknown-sources handling, `FileProvider` install trigger, and a signed GitHub Actions release workflow.

**Architecture:** Isolate pure logic (release JSON parsing, version comparison with `-fork.N` sorting, SHA-256 verification, filename sanitization) in `org.schabi.newpipe.update` for full JVM unit test coverage. Wire `NewVersionWorker`, `ReleaseVersionUtil`, `UpdateSettingsFragment`, and a lightweight `UpdateDialogActivity` to fetch, download (OkHttp), verify, and install the APK via a dedicated `ApkUpdateFileProvider` without touching the third-party filepicker provider. Add `.github/workflows/fork-release.yml` as a standalone workflow that fails loudly if signing secrets are absent.

**Tech Stack:** Android (Kotlin/Java), OkHttp 5.5.1, nanojson, WorkManager, AndroidX `FileProvider`, `PackageInfoCompat`, JUnit 4, GitHub Actions, `apksigner`.

**Spec:** [docs/superpowers/specs/2026-12-22-in-app-apk-updater-design.md](../specs/2026-12-22-in-app-apk-updater-design.md)

## Global Constraints

- Execute **after** `docs/superpowers/plans/2026-12-22-upstream-0.29.4-merge.md` on `merge/upstream-0.29.4`.
- Target public repo: `https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest` (no embedded tokens or secrets).
- `minSdk = 23`, `targetSdk = 35`, `compileSdk = 37`.
- Zero new third-party dependencies — reuse `libs.squareup.okhttp`, `libs.newpipe.nanojson`, WorkManager, AndroidX `FileProvider`.
- Do **not** modify `nnf_provider_paths.xml` or `.github/workflows/build-release-apk.yml`.
- Auto-checks and consent prompt require `!BuildConfig.DEBUG && BuildConfig.APPLICATION_ID == "org.schabi.newpipe"` (plus optional `FORK_RELEASE_CERT_SHA256` signature check once populated), excluding both `.debug*` and `.continuous*`.
- Post-release suffix `-fork.N` sorts **newer** than bare `major.minor.patch`; `-fork.N` releases publish as normal (non-prerelease) GitHub Releases.
- `fork-release.yml` fails loudly if `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, or `KEY_PASSWORD` is missing.
- Keep Checkstyle, ktlint, and `checkDependenciesOrder` green.

## Review Focus

1. **Corrupted or HTML error page returned instead of APK (e.g., captive portal / GitHub 502):** Downloader must check HTTP `2xx`, verify non-empty file and optional SHA-256 mismatch before renaming `.part` → `.apk`, deleting invalid files immediately — pinned in Task 2 tests.
2. **Release has only an unsigned APK or no `.apk` asset at all:** Parser must skip assets containing `unsigned` (case-insensitive) and return a valid `AppReleaseInfo` with `apkUrl = null` so the UI gracefully falls back to opening `html_url` instead of crashing — pinned in Task 1 tests.
3. **Debug/continuous build tries to install a release APK over itself:** `isUpdatableBuild` must return `false` for `.debug*` and `.continuous*` package IDs, and manual checks must show a clear warning before offering install — pinned in Task 3 tests.
4. **Malformed / path-traversal asset filename (`../../evil.apk`):** Filename sanitizer must strip path separators and unexpected characters before writing inside `cacheDir/updates/` — pinned in Task 2 tests.
5. **Infinite update loop when `version_code` matches or tag uses `-fork.N`:** `isNewerVersion` must prefer `version_code` when present and treat `0.29.4` == `v0.29.4` and `0.29.4-fork.1` > `0.29.4` (and `0.29.4-fork.2` > `0.29.4-fork.1`) — pinned in Task 1 tests.

---

### Task 1: Release Metadata Parser & Version Comparator (`org.schabi.newpipe.update`)

**Files:**
- Create: `app/src/main/java/org/schabi/newpipe/update/AppReleaseInfo.kt`
- Create: `app/src/main/java/org/schabi/newpipe/update/GitHubReleaseParser.kt`
- Create: `app/src/main/java/org/schabi/newpipe/update/VersionComparator.kt`
- Test: `app/src/test/java/org/schabi/newpipe/update/GitHubReleaseParserTest.kt`
- Test: `app/src/test/java/org/schabi/newpipe/update/VersionComparatorTest.kt`

**Interfaces:**
- Produces:
  - `data class AppReleaseInfo(val tagName: String, val versionName: String, val versionCode: Int?, val releaseNotes: String, val htmlUrl: String, val apkUrl: String?, val apkFileName: String?, val apkSizeBytes: Long, val sha256Url: String?) : Serializable`
  - `GitHubReleaseParser.parseLatestRelease(json: String): AppReleaseInfo?`
  - `VersionComparator.isNewer(remote: AppReleaseInfo, currentVersionName: String, currentVersionCode: Int): Boolean`

- [ ] **Step 1: Write failing unit tests for parser & comparator**

In `GitHubReleaseParserTest.kt`:
- `testParseValidReleaseWithApkAndChecksum`: asserts `tagName == "v0.29.4-fork.1"`, `versionName == "0.29.4-fork.1"`, `versionCode == 1019` (from `version_code: 1019` line in `body`), `apkUrl`, `apkFileName`, `apkSizeBytes`, and matching `sha256Url`.
- `testSkipsUnsignedApkAndHandlesMissingAsset`: asserts unsigned APK asset is ignored and `apkUrl == null` while `htmlUrl` is preserved.
- `testMalformedJsonReturnsNull`: asserts `"{not json"` returns `null` cleanly.

In `VersionComparatorTest.kt`:
- `testVersionCodeTakesPrecedence`: `versionCode = 1019` vs `1018` → `true`; `1018` vs `1018` → `false`; `1017` vs `1018` → `false` (even if `tagName` looks higher).
- `testSemverAndForkSuffixOrdering`:
  - `v0.29.4` vs `0.29.3` → `true`
  - `v0.29.4` vs `0.29.4` → `false`
  - `v0.29.4-fork.1` vs `0.29.4` → `true`
  - `v0.29.4-fork.2` vs `0.29.4-fork.1` → `true`
  - `v0.29.4` vs `0.29.4-fork.1` → `false`
  - `v0.29.5` vs `0.29.4-fork.9` → `true`

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests "org.schabi.newpipe.update.*"`
Expected: FAIL (`Unresolved reference`).

- [ ] **Step 3: Implement `AppReleaseInfo`, `GitHubReleaseParser`, and `VersionComparator`**

- `GitHubReleaseParser`: uses `com.grack.nanojson.JsonParser.object().from(json)`. Extracts `version_code` via regex `(?im)^\s*version_code\s*:\s*(\d+)\s*$`. Picks first `.apk` asset whose lowercase name does not contain `"unsigned"`, and matches `<apkName>.sha256` (or first `.sha256` asset).
- `VersionComparator`: strips leading `v`/`V`, parses `major.minor.patch` plus optional `-fork.<N>` (`Int`, default `0`), compares numerically in order `(major, minor, patch, forkPatch)`.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "org.schabi.newpipe.update.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add -- "app/src/main/java/org/schabi/newpipe/update/" "app/src/test/java/org/schabi/newpipe/update/"
git commit -m "feat(update): add GitHub Release parser and fork-aware version comparator"
```

---

### Task 2: SHA-256 Verifier, Cache Cleanup, and OkHttp `AppUpdateDownloader`

**Files:**
- Create: `app/src/main/java/org/schabi/newpipe/update/UpdateSecurityUtils.kt`
- Create: `app/src/main/java/org/schabi/newpipe/update/AppUpdateDownloader.kt`
- Test: `app/src/test/java/org/schabi/newpipe/update/UpdateSecurityUtilsTest.kt`
- Test: `app/src/test/java/org/schabi/newpipe/update/AppUpdateDownloaderTest.kt`

**Interfaces:**
- Produces:
  - `UpdateSecurityUtils.sanitizeApkFileName(rawName: String?): String`
  - `UpdateSecurityUtils.parseExpectedSha256(content: String?): String?` (extracts first 64-char hex digest, lowercase)
  - `UpdateSecurityUtils.verifyFileSha256(file: File, expectedHex: String): Boolean`
  - `UpdateSecurityUtils.cleanupUpdatesDir(updatesDir: File)`
  - `AppUpdateDownloader(private val client: OkHttpClient = DownloaderImpl.getInstance().okHttpClient())` with:
    - `fun download(release: AppReleaseInfo, updatesDir: File, onProgress: (bytesRead: Long, totalBytes: Long) -> Unit): Result<File>` (blocks on caller's background thread, throws/returns failure on HTTP non-2xx, empty body, SHA-256 mismatch, or cancellation; deletes `.part` on any failure)
    - `fun cancel()`

- [ ] **Step 1: Write failing unit tests**

In `UpdateSecurityUtilsTest.kt`:
- `testSanitizeApkFileNameStripsPathTraversal`: `"../../evil/app.apk"` → `"app.apk"`, `null` / `""` → `"newpipe-update.apk"`, enforces `.apk` suffix.
- `testParseExpectedSha256`: handles `"<64hex>  NewPipe-fork-0.29.4.apk\n"`, bare `"<64hex>"`, uppercase hex, and rejects invalid/short strings (`null`).
- `testVerifyFileSha256`: temp file with known content matches expected digest and fails on wrong digest.
- `testCleanupUpdatesDirDeletesStaleFiles`: removes `.apk` and `.part` files in temp directory.

In `AppUpdateDownloaderTest.kt` (using a mock/local `ServerSocket` or OkHttp `Interceptor` — zero new deps):
- `testNon2xxResponseFailsAndLeavesNoPartFile`: HTTP 502 returns `Result.failure` and `updatesDir` has no `.part`/`.apk`.
- `testSha256MismatchDeletesDownloadedFile`: body bytes + wrong `.sha256` response returns `Result.failure` and deletes file.
- `testSuccessfulDownloadWithMatchingSha256`: writes verified `.apk` and reports monotonically increasing `bytesRead`.

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests "org.schabi.newpipe.update.UpdateSecurityUtilsTest" --tests "org.schabi.newpipe.update.AppUpdateDownloaderTest"`
Expected: FAIL (`Unresolved reference`).

- [ ] **Step 3: Implement `UpdateSecurityUtils` and `AppUpdateDownloader`**

Note: check whether `DownloaderImpl` exposes its `OkHttpClient` getter; if not, build a clean `OkHttpClient` with connect/read timeouts (`30s` / `60s`, `followRedirects(true)`) so we don't mutate shared downloader behavior unnecessarily. Use `User-Agent: NewPipe-Fork-Updater`.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "org.schabi.newpipe.update.UpdateSecurityUtilsTest" --tests "org.schabi.newpipe.update.AppUpdateDownloaderTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add -- "app/src/main/java/org/schabi/newpipe/update/" "app/src/test/java/org/schabi/newpipe/update/"
git commit -m "feat(update): add OkHttp APK downloader, SHA-256 verification, and cache cleanup"
```

---

### Task 3: `ReleaseVersionUtil`, `NewVersionWorker`, and `UpdateSettingsFragment` Wiring

**Files:**
- Modify: `app/src/main/java/org/schabi/newpipe/util/ReleaseVersionUtil.kt`
- Modify: `app/src/main/java/org/schabi/newpipe/NewVersionWorker.kt`
- Modify: `app/src/main/java/org/schabi/newpipe/MainActivity.java` (check `isUpdatableBuild` reference if renamed; keep `isReleaseApk` delegating or update call site cleanly)
- Test: `app/src/test/java/org/schabi/newpipe/util/ReleaseVersionUtilTest.kt`

**Interfaces:**
- Consumes: `AppReleaseInfo`, `GitHubReleaseParser`, `VersionComparator` (Task 1).
- Produces:
  - `ReleaseVersionUtil.isUpdatableBuild(isDebug: Boolean, applicationId: String, certMatches: Boolean): Boolean` (pure helper)
  - `ReleaseVersionUtil.isReleaseApk` (property backed by `isUpdatableBuild` with optional `FORK_RELEASE_CERT_SHA256` constant, blank until user pins keystore)
  - `NewVersionWorker`: queries `https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest` with `Accept: application/vnd.github+json`, runs on manual check even for debug/continuous builds, respects `update_expiry_key` for auto checks, launches `UpdateDialogActivity` when notification tapped (and posts a local result/opens dialog directly on manual check when in foreground).

- [ ] **Step 1: Write failing unit tests in `ReleaseVersionUtilTest.kt`**

Test cases:
- `testReleaseExactPackageIdIsUpdatable`: `(isDebug = false, applicationId = "org.schabi.newpipe", certMatches = true) → true`.
- `testDebugBuildNotAutoUpdatable`: `(isDebug = true, applicationId = "org.schabi.newpipe.debug", certMatches = true) → false`.
- `testContinuousBuildNotAutoUpdatable`: `(isDebug = false, applicationId = "org.schabi.newpipe.continuous", certMatches = true) → false`.
- `testCertMismatchNotAutoUpdatable`: `(isDebug = false, applicationId = "org.schabi.newpipe", certMatches = false) → false`.

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests "org.schabi.newpipe.util.ReleaseVersionUtilTest"`
Expected: FAIL (`Unresolved reference: isUpdatableBuild`).

- [ ] **Step 3: Implement `ReleaseVersionUtil` and update `NewVersionWorker`**

- Keep `isLastUpdateCheckExpired` and `coerceUpdateCheckExpiry` unchanged.
- In `ReleaseVersionUtil.kt`, define `private const val FORK_RELEASE_CERT_SHA256 = ""` (comment explaining how to paste the release keystore SHA-256 fingerprint once created); when blank, `certMatches = true`.
- In `NewVersionWorker.kt`:
  - Replace `NEWPIPE_API_URL` with `"https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest"`.
  - Send `Accept: application/vnd.github+json`.
  - Handle HTTP 404 (no releases published yet) gracefully as "up to date / no release" toast on manual checks and silent success on auto checks.
  - Use `GitHubReleaseParser.parseLatestRelease` and `VersionComparator.isNewer`.
  - Point notification `PendingIntent` at `UpdateDialogActivity.createIntent(applicationContext, releaseInfo)`.
  - On manual check with a newer release found, also start `UpdateDialogActivity` directly if possible or pass release via broadcast/WorkManager output `Data` so `UpdateSettingsFragment` opens the dialog immediately (avoiding background-activity-launch blocks on Android 10+!). *Decision: pass parsed `AppReleaseInfo` JSON or fields back via `WorkManager.getWorkInfoByIdLiveData` observed in `UpdateSettingsFragment` for manual checks, AND attach `PendingIntent` to the notification for auto checks.*

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "org.schabi.newpipe.util.ReleaseVersionUtilTest" --tests "org.schabi.newpipe.update.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add -- "app/src/main/java/org/schabi/newpipe/util/ReleaseVersionUtil.kt" "app/src/main/java/org/schabi/newpipe/NewVersionWorker.kt" "app/src/test/java/org/schabi/newpipe/util/ReleaseVersionUtilTest.kt"
git commit -m "feat(update): point update checker at mushaibkhan/NewPipe GitHub Releases"
```

---

### Task 4: `ApkUpdateFileProvider`, `REQUEST_INSTALL_PACKAGES`, and `UpdateDialogActivity`

**Files:**
- Create: `app/src/main/java/org/schabi/newpipe/update/ApkUpdateFileProvider.kt`
- Create: `app/src/main/res/xml/update_provider_paths.xml`
- Create: `app/src/main/java/org/schabi/newpipe/update/UpdateDialogActivity.kt`
- Create: `app/src/main/res/layout/dialog_app_update.xml`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/java/org/schabi/newpipe/settings/UpdateSettingsFragment.java`
- Modify: `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: `AppReleaseInfo` (Task 1), `AppUpdateDownloader`, `UpdateSecurityUtils` (Task 2), `NewVersionWorker` / `ReleaseVersionUtil` (Task 3).
- Produces: complete in-app update dialog (version, release notes, APK size, debug/continuous warning banner, Download & Install progress + Cancel, SHA-256 failure message, unknown-sources permission flow, `FileProvider` install intent).

- [ ] **Step 1: Add manifest permission, `ApkUpdateFileProvider`, and `UpdateDialogActivity` registration**

- `AndroidManifest.xml`:
  - Add `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />`.
  - Add `<provider android:name=".update.ApkUpdateFileProvider" android:authorities="${applicationId}.update_provider" android:exported="false" android:grantUriPermissions="true">` with `@xml/update_provider_paths`.
  - Register `<activity android:name=".update.UpdateDialogActivity" android:exported="false" android:theme="@style/Theme.AppCompat.DayNight.Dialog.Alert" />` (or `ThemeHelper.getDialogTheme` compatible translucent theme).
- `update_provider_paths.xml`:
  ```xml
  <?xml version="1.0" encoding="utf-8"?>
  <paths>
      <cache-path name="updates" path="updates/" />
  </paths>
  ```
- Keep `nnf_provider_paths.xml` / existing `FileProvider` completely untouched.

- [ ] **Step 2: Implement `UpdateDialogActivity` and `dialog_app_update.xml`**

- Displays: current version → `release.versionName`, formatted APK size (if > 0), scrollable `release.releaseNotes`, warning text if `!ReleaseVersionUtil.isReleaseApk`, horizontal `ProgressBar` + MB/percent text while downloading.
- Buttons: **Later** / **Cancel** (cancels downloader and deletes `.part`), **Download & Install** (or **Open Release Page** if `release.apkUrl == null`).
- On download success:
  - On API 26+, if `!packageManager.canRequestPackageInstalls()`, prompt user and launch `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` (`package:$packageName`); when returning in `onResume()` with permission granted, show/trigger **Install**.
  - Launch `Intent(Intent.ACTION_VIEW)` with `FileProvider.getUriForFile(this, "$packageName.update_provider", apkFile)`, MIME `application/vnd.android.package-archive`, `FLAG_GRANT_READ_URI_PERMISSION or FLAG_ACTIVITY_NEW_TASK`.

- [ ] **Step 3: Wire `UpdateSettingsFragment.java` manual check to observe `WorkInfo` and open `UpdateDialogActivity`**

- Enqueue via `NewVersionWorker.enqueueNewVersionCheckingWork` (returning `UUID` or helper overload) and observe `WorkManager.getInstance(requireContext()).getWorkInfoByIdLiveData(id)` so when a manual check finds an update, `UpdateDialogActivity` opens directly from the foreground Fragment.
- Add minimal English strings in `app/src/main/res/values/strings.xml`.

- [ ] **Step 4: Run full verification (unit tests + debug build + Checkstyle + ktlint)**

Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL` (all tests, Checkstyle, ktlint, `checkDependenciesOrder`, manifest merge, and APK build succeed).

- [ ] **Step 5: Commit**

```bash
git add -- "app/src/main/AndroidManifest.xml" "app/src/main/java/org/schabi/newpipe/update/" "app/src/main/java/org/schabi/newpipe/settings/UpdateSettingsFragment.java" "app/src/main/res/layout/dialog_app_update.xml" "app/src/main/res/xml/update_provider_paths.xml" "app/src/main/res/values/strings.xml"
git commit -m "feat(update): add in-app APK download dialog and FileProvider installer"
```

---

### Task 5: Add Signed GitHub Actions Release Workflow (`.github/workflows/fork-release.yml`)

**Files:**
- Create: `.github/workflows/fork-release.yml`

**Interfaces:**
- Produces: tag/dispatch release workflow publishing normal GitHub Releases on `mushaibkhan/NewPipe` with signed APK, `.sha256` checksum asset, and `version_code: <CODE>` in the release body.

- [ ] **Step 1: Write `.github/workflows/fork-release.yml`**

Include:
- Triggers: `push: tags: ['v*']` and `workflow_dispatch` (optional inputs: `version_code`, `version_name_suffix`).
- Permissions: `contents: write`.
- Fail-loud step checking `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` are all non-empty (exits `1` with clear secret-setup instructions if any is missing).
- Java 21 (Temurin) + Gradle cache setup.
- Version resolution step: passes `-DversionCodeOverride` when provided (else reads `NEWPIPE_VERSION_CODE` from `buildSrc/src/main/kotlin/ProjectConfig.kt`) and passes `-DversionNameSuffix` if the tag carries a `-fork.N` suffix not already present.
- Builds `./gradlew :app:assembleRelease --stacktrace`, decodes keystore to runner temp path, signs with `apksigner sign` (and verifies with `apksigner verify`), renames to `NewPipe-fork-<version>.apk`, generates `NewPipe-fork-<version>.apk.sha256`, and prints the release cert SHA-256 fingerprint to `$GITHUB_STEP_SUMMARY` so the user can paste it into `ReleaseVersionUtil.FORK_RELEASE_CERT_SHA256`.
- Publishes a **normal** (non-prerelease) GitHub Release via `softprops/action-gh-release@v2` (or `gh release create`) with body containing `version_code: <CODE>` and both assets attached.
- Removes the temporary keystore file in an `if: always()` cleanup step.

- [ ] **Step 2: Validate workflow YAML syntax**

Run: `python3 -c "import yaml, pathlib; yaml.safe_load(pathlib.Path('.github/workflows/fork-release.yml').read_text()); print('YAML OK')"`
Expected: `YAML OK`.

- [ ] **Step 3: Leave `.github/workflows/build-release-apk.yml` untouched and verify git status**

Run: `git status -s`
Expected: Only `.github/workflows/fork-release.yml` is new/untracked.

- [ ] **Step 4: Commit**

```bash
git add -- ".github/workflows/fork-release.yml"
git commit -m "ci: add signed fork release workflow for GitHub Releases"
```

---

## Self-Review Check (Completed)
- **Spec coverage:** Parser & `-fork.N` comparator (Task 1), OkHttp downloader + SHA-256 + cleanup (Task 2), `ReleaseVersionUtil` exact package ID + optional cert pin + `NewVersionWorker` (Task 3), `ApkUpdateFileProvider` + `REQUEST_INSTALL_PACKAGES` + `UpdateDialogActivity` + Settings wiring (Task 4), `fork-release.yml` (Task 5). Zero gaps.
- **Type consistency:** `AppReleaseInfo`, `GitHubReleaseParser.parseLatestRelease`, `VersionComparator.isNewer`, `UpdateSecurityUtils`, `AppUpdateDownloader.download`, and `ReleaseVersionUtil.isUpdatableBuild` match across all tasks.
- **Review Focus:** All 5 uncovered failure modes have owning tasks and tests.
