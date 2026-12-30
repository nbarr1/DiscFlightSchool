# DiscFlightSchool

DiscFlightSchool is a 100% offline, native Android disc golf analytics platform unifying **Form Coach**, **on-device Flight Tracking**, a **Personal Bag (356 offline molds)**, **Disc Roulette**, and a **research-backed Knowledge Base** — with zero user accounts, zero ads, and zero backend servers.

The client was a Flutter app until the Kotlin rewrite; `disc_golf_app/` is gone and its history is in git. This README describes only files and behavior that exist in this repository.

## Current repository status

### Android client (`disc_golf_android/`)

The Android app is the end-user application, written in Kotlin with Jetpack
Compose in a single permanent dark theme tuned for outdoor sunlight legibility.
`MainActivity` provides the process-wide `AppContainer` through a composition
local and hands off to `AppNavHost`, which routes first-time users through
onboarding before showing the home screen.

The Gradle project has two modules:

- **`:core`** — a plain Kotlin/JVM module with no Android dependencies. It holds
  3-D posture biomechanics, automatic 5-phase detection, composite target scoring,
  `TripodMotionDiscDetector` + `OcSortTracker` + `Trajectory` flight tracking,
  honest monocular `FlightMetricsAnalyzer`, `FormFlightInsights`, `ThrowHistoryAnalytics`,
  offline disc catalog & bag models, knowledge search, roulette scoring, and every
  persisted repository. Because it is Android-free, all of it runs under a normal JVM test task.
- **`:app`** — the Android module: Compose UI, ML Kit Pose Detection Accurate,
  Media3 playback, `SequentialFrameDecoder` (`MediaExtractor` + `MediaCodec` YUV420),
  `FlightTrackerEngine`, gzipped per-throw detail storage, and Compose `androidTest` UI suites.

Implemented client areas currently present in source:

- **Analyze Throw (Form Coach + Flight Tracking):** 1-tap automatic throw-window localization and 5-phase detection from 3/4 rear-oblique solo tripod video, 3-D composite target scoring (with optional pro baseline comparison), single-pass hardware-decoded on-device disc flight tracking (`Form` / `Flight` / `Both` video overlays + 1-tap keyframe spline touch-up), honest monocular flight metrics (hang time with left-frame truncation detection, 2-D flight curve, frame-relative launch band), Form ↔ Flight connection insights, top-3 prioritized drill-linked cues, optional trim/phase/pose fine-tuning, and unified Throw History (filterable by Throw Type, Bag Disc, and Flight Curve, with distance trends and video-less saved replay).
- **My Bag:** Pre-bundled offline 356-mold disc catalog (`disc_catalog.json`), fast search and tap-to-add, custom molds, disc-spec snapshots attached to every saved throw, and optional bag-aware Disc Roulette draws.
- **Disc Roulette:** Random shot challenges, weighted scored rounds, active-hole process-death recovery, live active-round resume on Home, and full in-app round/spin history with deletion.
- **Knowledge Base:** 38 offline curated articles and 6 step-by-step biomechanical drills linked directly from Form Coach and Flight Tracking cues, grounded in 11 peer-reviewed studies.
- **Privacy Policy:** In-app privacy policy screen reached from the Home app bar, verified byte-for-byte against `docs/privacy-policy.md` by `PrivacyPolicyTest`.

Screen-to-screen state that is too large to encode in a navigation route, such
as a pose analysis or tracked flight points, lives in `WorkbenchState` (with
lightweight draft persistence across process death); the routes themselves carry
only identifiers. Heavy per-throw pose and flight payloads are stored lazily as
gzipped JSON files under `filesDir/throws/<id>.json.gz`, keeping `SharedPreferences`
compact and startup fast.

Important client facts:

- Gradle project: `disc_golf_android/`, modules `:app` and `:core`, built with the committed Gradle wrapper (`9.9.4`, verified via `distributionSha256Sum`).
- Android Gradle Plugin `9.5.3`, Kotlin `2.5.0`, Compose BOM `2026.12.00`, all pinned in `disc_golf_android/gradle/libs.versions.toml`. AGP 9 compiles Kotlin itself, so the Kotlin Android plugin isn't applied.
- Android application ID: `com.discflightschool.app`.
- `versionCode = 2`, `versionName = "2.0.0"`, declared in `disc_golf_android/app/build.gradle.kts`.
- `compileSdk = 37.1`, `targetSdk = 37`, `minSdk = 24`.
- Java/Kotlin target 17 (auto-provisioned via Gradle's Foojay toolchain resolver on JDK 17+ hosts), with core library desugaring so `java.time` works at API 24.
- Release builds require a complete `disc_golf_android/key.properties` signing config; unsigned local testing should use debug builds. CI enforces a **< 100 MB** release AAB footprint budget in `.github/workflows/release-build.yml`.
- Bundled runtime assets live in `disc_golf_android/app/src/main/assets/data/`: `disc_catalog.json` (356 molds), `pro_baseline_db.json`, and `knowledge_base.json` (38 articles / 6 drills).
- `models/rfdetr/` under the assets folder stays git-ignored. If an earlier checkout downloaded the old 114 MB disc model there, delete the folder: Gradle still packages a file that git ignores.

#### Library choices carried over from the Flutter client

| Flutter package | Android replacement |
|---|---|
| `provider` | `AppContainer` + Compose state / `StateFlow` |
| `video_player` | Media3 ExoPlayer (`SeekParameters.EXACT` for frame-accurate scrubbing) |
| `ffmpeg_kit_flutter_new` | `MediaExtractor` + `MediaCodec` (`SequentialFrameDecoder`) & `MediaMetadataRetriever` (`FrameExtractor`) |
| `google_mlkit_pose_detection` | `com.google.mlkit:pose-detection-accurate` |
| `image_picker` / `file_picker` | `ActivityResultContracts.PickVisualMedia` / `CaptureVideo` (`FileProvider`, zero `CAMERA` permission) |
| `shared_preferences` | `SharedPreferences` + gzipped per-throw detail files (`GzipFileThrowDetailStore`) |

*(Legacy `flutter_secure_storage`, Flutter `SharedPreferences` migration, AI search, and training uploads were removed.)*

## Project layout

```text
DiscFlightSchool/
├── .github/workflows/          # GitHub Actions for the Android build, tests, and lint
├── disc_golf_android/          # Android application (Gradle)
│   ├── app/                    # Android module: Compose UI, ML Kit, Media3
│   │   └── src/main/assets/    # JSON data
│   ├── core/                   # Pure Kotlin/JVM module: posture, frame sampling,
│   │                           #   scoring, and the persisted models, with its tests
│   └── art/                    # Source artwork for the launcher icon and basket drawable
├── docs/                       # testing.md, data-safety-answers.md, the flight tracking
│   │                           #   rebuild reference, the privacy policy, and Google Play docs
│   └── studies/                # Bibliography and citations for the 11 studies in knowledge_base.json (README.md)
├── scripts/                    # Local test scripts
├── CHANGELOG.md                # Release and remediation history
├── THIRD_PARTY_NOTICES.md      # Third-party license attributions
└── .editorconfig               # Repository formatting rules
```

The Flutter client that preceded this one accumulated several layers of dead
code, all removed before the rewrite: a never-called prototype Flask service
and its bridge, a never-routed Flight Analysis screen with the services,
assets, models, and helpers behind it, and two other unrouted screens. One
more — `comparison_screen.dart`, which nothing navigated to — was found during
the port and deliberately not carried over. Recover any of it from git history
if you want to revive that path.

## Local development

### Android checks

```bash
./scripts/test_android.sh
```

The script can be run from any working directory and executes `:core:test` and
`:app:testDebugUnitTest` through the committed Gradle wrapper. Gradle's Foojay
toolchain resolver auto-provisions JDK 17 on any JDK 17+ host, so `:core` alone
needs only a JDK 17+ installation and `:app` additionally needs the Android SDK:

```bash
cd disc_golf_android
./gradlew :core:test
```

## Building a testable Android APK

Prerequisites:

1. Java 17 or newer (Gradle's Foojay resolver auto-provisions a JDK 17 toolchain when needed).
2. Android SDK with compile SDK 37.1 and build tools installed (`ANDROID_HOME`, or a `local.properties` naming `sdk.dir`).
3. Network access for first-time dependency resolution unless dependencies are already cached.

Recommended validation/build sequence:

```bash
cd disc_golf_android
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:lintDebug :app:lintRelease
./gradlew :app:assembleDebug
```

Expected debug APK output:

```text
disc_golf_android/app/build/outputs/apk/debug/app-debug.apk
```

For a signed release build, add `disc_golf_android/key.properties` with `keyAlias`, `keyPassword`, `storeFile`, and `storePassword`, then run:

```bash
cd disc_golf_android
./gradlew :app:assembleRelease     # APK
./gradlew :app:bundleRelease       # AAB, what Play Console takes
```

Without `key.properties` the release build has no signing config and fails; use `:app:assembleDebug` for local unsigned testing.

CI builds the minified release bundle on every pull request
(`.github/workflows/release-build.yml`, job `release-build-check`), signed
with a throwaway key, so an R8 shrinking break fails CI instead of a release.
To produce the bundle you upload to Google Play, run that workflow manually on
`main`: its `signed-bundle` job is gated behind the `production` GitHub
Environment, runs `:core:test`, `:app:testDebugUnitTest`, `:app:lintRelease`,
and `:app:bundleRelease`, signs with your upload key, and attaches both
`app-release.aab` and the R8 `mapping.txt` file to the run. Configure these
four secrets in the `production` GitHub Environment:

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | The upload keystore, base64-encoded: `base64 -w0 upload.jks`. |
| `RELEASE_STORE_PASSWORD` | The keystore password. |
| `RELEASE_KEY_ALIAS` | The key's alias in the keystore. |
| `RELEASE_KEY_PASSWORD` | The key's password. |

No workflow reads the legacy `CLIENT_API_KEY`, `DOCKERHUB_TOKEN`,
`DOCKERHUB_USERNAME`, or `ROBOFLOW_API_KEY` secrets any more. Delete all four
orphaned secrets from repository settings (see the Owner GitHub Governance
Checklist in `docs/google-play-readiness-plan.md`).

### The public privacy policy and Data Safety form

Google Play needs the privacy policy at a public URL.
`docs/privacy-policy.md` is that copy, ready to publish once the repository
owner enables GitHub Pages (currently disabled) or deploys it to another static
host. `PrivacyPolicyTest` fails when it differs from the in-app text in
`PrivacyPolicy.kt`, so change both together. Use `docs/data-safety-answers.md`
as the reproducible answer key for Google Play's Data Safety form.

### Bumping the app version for a release

`versionCode` and `versionName` live in `disc_golf_android/app/build.gradle.kts`. **Increment `versionCode` on every release submitted to an app store**, even for a patch that only changes `versionName`: Google Play rejects a re-upload whose version code doesn't strictly increase over the previous release.

## Current next steps

1. **Field beta & physical-device QA:** Run `./gradlew :app:connectedDebugAndroidTest` and walk through the outdoor 3/4-angle device QA checklist in `docs/field-beta-and-launch-checklist.md` across budget and flagship Android phones.
2. **Owner GitHub & Play Console governance:** Complete the owner-only release checklist in `docs/field-beta-and-launch-checklist.md` (enable GitHub Pages for `docs/privacy-policy.md`, remove the 4 orphaned legacy secrets, enable secret scanning/push protection, provision the `production` GitHub Environment keystore secrets, and submit the Play Console Data Safety form).
3. Keep docs synchronized with source whenever assets, build settings, or runtime services change.
