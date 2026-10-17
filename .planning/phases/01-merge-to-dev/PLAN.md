# Phase 1 Plan: Merge to Dev with 403 Recovery & FOSS Cast

## Objective
Merge the completed FOSS Cast implementation (`feat/foss-cast` with video switching & queue navigation) and the HTTP 403 recovery solution (`fix/player-403-recovery`) into the active `dev` branch. Ensure clean integration with zero regressions, passing unit tests, and a production-grade debug APK.

---

## Context & Inputs
- **Current Branch:** `feat/foss-cast` (working tree clean, latest commit `ce4056d54`: `fix(cast): Fix video switching and queue navigation during active cast session`).
- **403 Recovery Branch:** `fix/player-403-recovery` (commit `39021abda`: `fix(player): Recover from PlaylistStuckException and auto-heal HTTP 403 stream expirations with safe mocking`).
- **Target Branch:** `dev` (tracking `fork/dev` and `origin/dev`).
- **Merge Dry-Run Status:** Verified zero conflicts between `dev`, `fix/player-403-recovery`, and `feat/foss-cast`.

---

## Detailed Tasks

### Task 1.1: Switch to `dev` Branch
- Check out `dev`.
- Pull latest changes if any or ensure `HEAD` matches `fork/dev`.

### Task 1.2: Merge `fix/player-403-recovery` into `dev`
- Execute:
  ```bash
  git merge --no-ff fix/player-403-recovery -m "Merge branch 'fix/player-403-recovery' into dev"
  ```
- Verify `Player.java`, `PlayerDataSource.java`, and `PlayerErrorRecoveryTest.java` are cleanly incorporated.

### Task 1.3: Merge `feat/foss-cast` into `dev`
- Execute:
  ```bash
  git merge --no-ff feat/foss-cast -m "Merge branch 'feat/foss-cast' into dev (FOSS Google Cast & Smart TV streaming)"
  ```
- Verify FOSS Cast drivers (`CastChannelSession.kt`, `LoungeSession.kt`, `CastPlayerUi.kt`), UI components (`CastButton`, `CastDeviceBottomSheet`), and zero Google Play Services dependencies remain intact.

### Task 1.4: Run Automated Tests
- Run test suite targeting Cast and Player error recovery:
  ```bash
  JAVA_HOME=/home/musahibkhan/jdk-21 ./gradlew testDebugUnitTest --tests "*Cast*" --tests "*Player*"
  ```

### Task 1.5: Build and Verify Debug APK on `dev`
- Assemble APK:
  ```bash
  JAVA_HOME=/home/musahibkhan/jdk-21 ./gradlew assembleDebug
  ```
- Verify output artifact `app/build/outputs/apk/debug/app-debug.apk` exists and is signed.

---

## Verification Criteria
1. `git log` on `dev` shows both `fix/player-403-recovery` and `feat/foss-cast` merged cleanly.
2. `PlayerErrorRecoveryTest` and Cast unit tests pass with exit code 0.
3. Gradle `assembleDebug` completes successfully with configuration cache reused.
