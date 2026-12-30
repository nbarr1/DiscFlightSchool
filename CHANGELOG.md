# Changelog

All notable changes to Disc Flight School are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

Targeting Android `2.0.0` (`versionCode = 2`).

### Added
- Native Kotlin + Jetpack Compose Android client (`disc_golf_android/`, split into pure JVM `:core` and Android `:app` modules) unified around Form Coach, on-device Flight Tracking, Personal Bag, Disc Roulette, and Knowledge Base.
- **Personal Bag & Offline Disc Catalog (M1, PR #100):** Bundled 356-mold offline `disc_catalog.json`, `BagRepository`, `MyBagScreen`, optional bag-aware Disc Roulette draws, and unified `ThrowSessionRepository` with lazy gzipped per-throw storage (`GzipFileThrowDetailStore`, `filesDir/throws/<id>.json.gz`).
- **Automated 5-Phase Biomechanics & Drills (M2, PR #101):** Camera-plane-invariant 3-D trunk inclination (`AngleCalculator.trunkInclination3D`), 20° forehand spine ROM floor, crisp 3-frame smoothing, 5-phase `CompositeFormTargets` default scoring (including `plant` bracing), `AutoPhaseDetector` + `PostureAnalyzer.analyzeFormAuto` 1-tap automatic flow, top-3 prioritized cues, and 6 step-by-step drills in `knowledge_base.json` (38 articles total).
- **Single-Pass Video Engine & Lean On-Device Flight Tracking (M3, PR #102):** Single-pass `MediaExtractor` + `MediaCodec` YUV420 `SequentialFrameDecoder`, zero-weight release-seeded `TripodMotionDiscDetector` + pluggable `DiscDetectorBackend` + OC-SORT `FlightTrackingPipeline` (with velocity-aware fast-launch and airborne-vs-stationary fixes in `Trajectory`), honest monocular `FlightMetricsAnalyzer`, 1-tap `GeometricSplineTracker` keyframe touch-up, and `Form`/`Flight`/`Both` `FlightTrackOverlay`.
- **Unified Throw Review & History Analytics (M4, PR #103):** `FormFlightInsights` connecting body mechanics to flight outcomes, video-less Saved Replay Stage (`WorkbenchState.loadSavedSession`) so saved analytics survive deleting `.mp4` clips, multi-axis Throw History filters (`ThrowHistoryAnalytics`: Throw Type, Bag Disc, Flight Curve) with distance trends, and refreshed Home/Onboarding screens with live active-round resume.
- **Launch Readiness & Instrumented UI Tests (M5, PR #104):** 4 Compose `androidTest` UI suites (`OnboardingAndHomeUiTest`, `MyBagAndRoulettePersistenceUiTest`, `ThrowHistoryAndReviewUiTest`, `PrivacyPolicyUiTest`), CI `:app:assembleDebugAndroidTest` check, `< 100 MB` release AAB size guard in `.github/workflows/release-build.yml`, and `docs/field-beta-and-launch-checklist.md`.
- **Follow Flight v2 — All 3 Phases (Tracking Engine, WASB-Lite LiteRT, Broadcast Overlay):**
  - **Phase 1 (Core Tracking & High-Res Decode):** Raised `SequentialFrameDecoder` working resolution (`320` → `640`, max `1280`), added sparse block-matching `CameraMotionEstimator` (tripod shake & pan lock), upgraded `TripodMotionDiscDetector` (`TemporalMotionV2`) to camera-stabilized 3-frame temporal intersection + exposure-compensated background + moving-edge verification, replaced greedy tracking with `Trajectory.selectBestMultiHypothesisTrajectory` (bridging up to 14–16 frame tree occlusions), bidirectional RTS Kalman smoothing (`smoothDetectionsRts`), Catmull-Rom spline gap bridging (`interpolateDetectionsSpline`), 5-handle `FlightCurveEditor`, and `FlightDatasetExporter` (`wasb_clip_v1` JSON).
  - **Phase 2 (WASB-Lite LiteRT & Training Pipeline):** Integrated Google AI Edge LiteRT `CompiledModel` (`WasbLiteDiscDetector` + `WasbHeatmapCodec` + `HybridDiscDetectorBackend` auto-fallback) and built a complete MIT-licensed Python training + LiteRT FP16 export pipeline under `ml/wasb_lite/`.
  - **Phase 3 (Broadcast VFX Polish):** Upgraded `FlightTrackOverlay` to a JomezPro-inspired perspective-tapered 3-layer outdoor-readable ribbon with arc-length color gradient, camera-motion world locking, landing pulse marker, ML Kit Selfie Segmentation foreground thrower masking (`ThrowerMaskExtractor` + `BlendMode.DstOut`), and interactive 5-handle "Nudge" curve editing in `PostureAnalysisScreen`.
- `THIRD_PARTY_NOTICES.md`, `docs/studies/README.md`, `docs/data-safety-answers.md`, `PRODUCT.md`, `CHANGELOG.md`, and `.editorconfig`.

### Changed
- Eliminated synthetic `mockAngles`/`isMock` pose fallbacks in favor of honest failure diagnostics and filming tips, wired `WorkbenchState` and Disc Roulette `ActiveHoleDraft` process-death persistence, added in-app Delete Round UI, and removed `CAMERA`/`WRITE_EXTERNAL_STORAGE` manifest permissions (M0, PR #99).
- Upgraded Android toolchain and dependencies: Gradle wrapper `9.9.4`, AGP `9.5.3` (`compileSdk` `37.1`), Kotlin `2.5.0`, `kotlinx-serialization-json` `1.13.0`, Compose BOM `2026.12.00`, `core-ktx` `1.20.0`, `lifecycle-runtime-compose` `2.11.0`, `activity-compose` `1.13.0`, and `desugar_jdk_libs` `2.1.5`.
- Bumped Android app version to `versionCode = 2` and `versionName = "2.0.0"`.
- Hardened GitHub Actions workflows with 40-character SHA pins, `:app:lintRelease`, `:app:assembleDebugAndroidTest`, R8 `release-build-check`, `< 100 MB` AAB footprint guard, and `production`-gated `signed-bundle` upload.

### Removed
- Legacy Flutter `SharedPreferences` upgrade migration (`FlutterPreferences`, `migrateFlutterPreferences`), legacy single-`challenge` parsing, and `PostureMath.mockAngles` synthetic fallback (M0, PR #99).
- Deprecated `androidx.security:security-crypto`, unused direct dependencies, Python `server/` training service, Claude AI search, and redistributed third-party research PDFs.

## [1.1.0] - 2026-04-05

Published Flutter client release (tag `v1.1.0`, commit `a8be11a`).

## [1.0.0-beta] - 2026-03-27

Initial Flutter beta release (tag `v1.0.0-beta`, commit `1c7221c`).
