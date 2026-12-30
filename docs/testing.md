# Testing

## Running the suites

```bash
./scripts/test_android.sh          # :core:test + :app:testDebugUnitTest
```

`:core` is a plain Kotlin/JVM module, so `./gradlew :core:test` alone needs
no Android SDK. Gradle's Foojay toolchain resolver auto-provisions JDK 17 on
any JDK 17+ host, and `scripts/test_android.sh` can be run from any working
directory.

CI runs unit tests and Android Lint (`:app:lintDebug` and `:app:lintRelease`)
on every pull request (`.github/workflows/android-tests.yml`), and
`release-build.yml` builds the minified release bundle.

## Android coverage

Everything that can be tested without a device lives in `:core` or in pure-JVM
helpers in `:app`. Currently the repository contains **45 unit test files and
365 `@Test` methods** (`29` files / `276` tests in `:core` and `16` files / `89`
tests in `:app`).

#### `:core` (29 files, 276 tests)

| File | Covers |
|---|---|
| `PostureMathTest.kt` (42 tests) | lead/trail knee labelling per throw type, physiological-limit clamping (including 20° FH trunk lean) vs dropping, light 3-frame smoothing, pro deviation scoring, phase averaging |
| `AngleCalculatorTest.kt` (32 tests) | 2-D/3-D joint angles, X-factor sign and magnitude, camera-plane-invariant 3-D trunk inclination, Catmull-Rom control-point interpolation, anchor filling |
| `DiscDetectionTest.kt` (26 tests) | candidate selection, velocity-aware spatial coherence filtering (fast launch & airborne vs stationary walk-up), smoothing, gap interpolation, unified `FlightTrackPoint` conversion |
| `ScoringRepositoryTest.kt` (23 tests) | round persistence (including undo/re-enter duplicate-save regression), active hole draft persistence, round deletion and clear-all, corrupt-store resilience, statistics |
| `DetectionQualityTest.kt` (20 tests) | honest automatic tracking quality flags (`TOO_FEW_DETECTIONS`, `LOW_COVERAGE`, `MOSTLY_INTERPOLATED`, `WEAK_MATCHES`) and seed sampling |
| `ProBaselineDatabaseTest.kt` (13 tests) | baseline parsing, phase mapping, fallback resolution, quality warnings, SD helpers |
| `WorldAnchorTest.kt` (12 tests) | similarity transforms and world-locked trail projection across camera pan |
| `FormHistoryRepositoryTest.kt` (10 tests) | session upserts, distance updates, 50-record cap, trend filtering, corrupt-store resilience |
| `FormSuggestionsTest.kt` (10 tests) | composite-target & pro coaching cues across BH/FH, plant-to-release bracing feedback, top-3 segment-deduplicated prioritization, xFactor normalization, KB drill integrity, insufficient-measurements handling |
| `RouletteTest.kt` (10 tests) | disc/power/shape generation, incompatible-combination filtering, difficulty weighting |
| `FlightMetricsAnalyzerTest.kt` (6 tests) | honest monocular hang time & left-frame truncation detection, 2-D flight curve classification (Straight, Hyzer Arc, Turnover, S-Curve, Flex) across RH/LH BH/FH, frame-relative launch bands, and KB article ID integrity |
| `FormSessionDistanceTest.kt` (6 tests) | plant phase ordering, excluding plant from pro-baseline comparison, optional self-reported throw distance persistence and validation |
| `TrackerTest.kt` (6 tests) | `FrameIndexing` trim-space conversions and `GeometricSplineTracker` Catmull-Rom spline generation |
| `DateTimesTest.kt` (5 tests) | ISO-8601 parsing and formatting round trips |
| `FrameSamplingTest.kt` (5 tests) | which timestamps a trimmed clip is sampled at: trim start, span, frame cap, clip duration |
| `KnowledgeSearchTest.kt` (5 tests) | local keyword search: tokenizing, ranking, source citations, no-keyword and no-match messages |
| `AutoPhaseDetectorTest.kt` (4 tests) | automatic solo-tripod throw-window localization and chronological 5-phase kinematic detection across RH/LH BH/FH and elbow-only fallback |
| `BagRepositoryTest.kt` (4 tests) | personal bag catalog/custom add, active/shelf sorting, corrupt-store resilience, snapshot isolation, Roulette bag filtering |
| `DataContractsTest.kt` (4 tests) | persisted JSON round trips and rejecting legacy `isMock` placeholder frames |
| `FormFlightInsightsTest.kt` (4 tests) | plain-language body-mechanics to flight-outcome correlations (nose-up + spine, early hyzer + knee brace/driver speed, BH/FH turnover + elbow mechanics, S-curve positive reinforcement) and KB ID integrity |
| `OcSortTrackerTest.kt` (4 tests) | OC-SORT Kalman + observation-centric association parity against golden `ocsort_fixture.json` |
| `ScoredRoundTest.kt` (4 tests) | scored round completion, raw/weighted scoring, active hole draft JSON round trips |
| `ThrowSessionRepositoryTest.kt` (4 tests) | unified throw summary/detail JSON round trips, 200-session eviction of lazy detail blobs, idempotent legacy form-history migration, filtering & trends |
| `CompositeFormTargetsTest.kt` (3 tests) | biomechanically validated 3-D composite target ranges across all 5 phases (including `plant` and forehand trunk lean) and unified range scoring |
| `DiscCatalogAssetTest.kt` (3 tests) | bundled `disc_catalog.json` schema, 356-mold flight number bounds, unique IDs, offline search ranking |
| `KnowledgeBaseAssetTest.kt` (3 tests) | bundled `knowledge_base.json` schema (38 articles including 6 step-by-step drills), categories, WCAG contrast, and citation integrity |
| `ThrowHistoryAnalyticsTest.kt` (3 tests) | multi-axis throw filtering (throw type, bag disc, flight curve), chronological form score & distance trends, summary stats, and video-deleted session retention |
| `TripodMotionDiscDetectorTest.kt` (3 tests) | end-to-end zero-weight `TripodMotionDiscDetector` + `OcSortTracker` + `FlightTrackingPipeline` tracking on synthetic tripod scenes with thrower distractors and occlusion gaps |
| `AppPreferencesTest.kt` (2 tests) | onboarding, handedness, preferred throw type, and Roulette bag toggle persistence |

#### `:app` (16 files, 89 tests)

`PostureAnalyzerTest.kt` (11), `SkeletonOverlayTest.kt` (11), `PostureAnalysisControllerTest.kt` (9), `FormattingTest.kt` (8), `PoseCorrectionEditorTest.kt` (7), `VideoLibraryTest.kt` (6), `WorkbenchStateTest.kt` (6), `AngleWaveformTest.kt` (5), `VideoTrimFrameCountTest.kt` (5), `FlightTrackerEngineTest.kt` (4), `FrameForFractionTest.kt` (4), `FrameIndexTest.kt` (4), `RoundPlayStateTest.kt` (3), `VideoPlaybackHelperTest.kt` (3), `GzipFileThrowDetailStoreTest.kt` (2), and `PrivacyPolicyTest.kt` (1 — verifies byte-for-byte parity between `PrivacyPolicy.kt` and `docs/privacy-policy.md`).

#### `:app` instrumented UI tests (`src/androidTest`, 4 files, 6 tests)

Compiled and packaged on every PR by CI (`:app:assembleDebugAndroidTest`) and run on a connected Android device or emulator via:

```bash
cd disc_golf_android && ./gradlew :app:connectedDebugAndroidTest
```

| File | Covers |
|---|---|
| `OnboardingAndHomeUiTest.kt` (2 tests) | first-launch onboarding walkthrough completion -> unified Home hub, and live `"Resume active round"` banner visibility |
| `MyBagAndRoulettePersistenceUiTest.kt` (2 tests) | offline 356-mold disc catalog search/add in `MyBagScreen`, and Disc Roulette `ScoredRound` + `ActiveHoleDraft` recovery across `AppContainer` restart on real Android `SharedPreferences` |
| `ThrowHistoryAndReviewUiTest.kt` (1 test) | seeded unified throw with deleted `.mp4` (`videoPath = null`) -> `FormHistoryScreen` badges -> 1-tap reopen into `PostureAnalysisScreen` video-less Saved Replay Stage |
| `PrivacyPolicyUiTest.kt` (1 test) | Home app bar Privacy Policy navigation and canonical section rendering |

### What JVM tests deliberately do not cover

A JVM unit test cannot exercise hardware codecs, ML Kit native models, or system intents. The following require a physical device or emulator (covered by `connectedDebugAndroidTest` and the outdoor checklist in `docs/field-beta-and-launch-checklist.md`):

- `PostureAnalyzer.analyzeFormAuto()` with live ML Kit pose detection on real throws.
- `SequentialFrameDecoder` (`MediaExtractor` + `MediaCodec` YUV420) across phone camera encodings and portrait/landscape rotations.
- System camera capture via `FileProvider` (`CaptureVideo`), system photo picker (`PickVisualMedia`), and outdoor sunlight legibility.
