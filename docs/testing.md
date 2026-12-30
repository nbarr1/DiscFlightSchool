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
helpers in `:app`. Currently the repository contains **35 unit test files and
275 `@Test` methods** (`20` files / `192` tests in `:core` and `15` files / `83`
tests in `:app`).

#### `:core` (20 files, 192 tests)

| File | Covers |
|---|---|
| `PostureMathTest.kt` (42 tests) | lead/trail knee labelling per throw type, physiological-limit clamping (including 20° FH trunk lean) vs dropping, light 3-frame smoothing, pro deviation scoring, phase averaging |
| `AngleCalculatorTest.kt` (32 tests) | 2-D/3-D joint angles, X-factor sign and magnitude, camera-plane-invariant 3-D trunk inclination, Catmull-Rom control-point interpolation, anchor filling |
| `ScoringRepositoryTest.kt` (23 tests) | round persistence (including undo/re-enter duplicate-save regression), active hole draft persistence, round deletion and clear-all, corrupt-store resilience, statistics |
| `ProBaselineDatabaseTest.kt` (13 tests) | baseline parsing, phase mapping, fallback resolution, quality warnings, SD helpers |
| `FormHistoryRepositoryTest.kt` (10 tests) | session upserts, distance updates, 50-record cap, trend filtering, corrupt-store resilience |
| `FormSuggestionsTest.kt` (10 tests) | composite-target & pro coaching cues across BH/FH, plant-to-release bracing feedback, top-3 segment-deduplicated prioritization, xFactor normalization, KB drill integrity, insufficient-measurements handling |
| `RouletteTest.kt` (10 tests) | disc/power/shape generation, incompatible-combination filtering, difficulty weighting |
| `FormSessionDistanceTest.kt` (6 tests) | plant phase ordering, excluding plant from pro-baseline comparison, optional self-reported throw distance persistence and validation |
| `DateTimesTest.kt` (5 tests) | ISO-8601 parsing and formatting round trips |
| `FrameSamplingTest.kt` (5 tests) | which timestamps a trimmed clip is sampled at: trim start, span, frame cap, clip duration |
| `KnowledgeSearchTest.kt` (5 tests) | local keyword search: tokenizing, ranking, source citations, no-keyword and no-match messages |
| `AutoPhaseDetectorTest.kt` (4 tests) | automatic solo-tripod throw-window localization and chronological 5-phase kinematic detection across RH/LH BH/FH and elbow-only fallback |
| `BagRepositoryTest.kt` (4 tests) | personal bag catalog/custom add, active/shelf sorting, corrupt-store resilience, snapshot isolation, Roulette bag filtering |
| `DataContractsTest.kt` (4 tests) | persisted JSON round trips and rejecting legacy `isMock` placeholder frames |
| `ScoredRoundTest.kt` (4 tests) | scored round completion, raw/weighted scoring, active hole draft JSON round trips |
| `ThrowSessionRepositoryTest.kt` (4 tests) | unified throw summary/detail JSON round trips, 200-session eviction of lazy detail blobs, idempotent legacy form-history migration, filtering & trends |
| `CompositeFormTargetsTest.kt` (3 tests) | biomechanically validated 3-D composite target ranges across all 5 phases (including `plant` and forehand trunk lean) and unified range scoring |
| `DiscCatalogAssetTest.kt` (3 tests) | bundled `disc_catalog.json` schema, 356-mold flight number bounds, unique IDs, offline search ranking |
| `KnowledgeBaseAssetTest.kt` (3 tests) | bundled `knowledge_base.json` schema (38 articles including 6 step-by-step drills), categories, WCAG contrast, and citation integrity |
| `AppPreferencesTest.kt` (2 tests) | onboarding, handedness, preferred throw type, and Roulette bag toggle persistence |

#### `:app` (15 files, 83 tests)

`PostureAnalyzerTest.kt` (11), `SkeletonOverlayTest.kt` (11), `FormattingTest.kt` (8), `PostureAnalysisControllerTest.kt` (8), `PoseCorrectionEditorTest.kt` (7), `VideoLibraryTest.kt` (6), `AngleWaveformTest.kt` (5), `VideoTrimFrameCountTest.kt` (5), `WorkbenchStateTest.kt` (5), `FrameForFractionTest.kt` (4), `FrameIndexTest.kt` (4), `RoundPlayStateTest.kt` (3), `VideoPlaybackHelperTest.kt` (3), `GzipFileThrowDetailStoreTest.kt` (2), and `PrivacyPolicyTest.kt` (1 — verifies byte-for-byte parity between `PrivacyPolicy.kt` and `docs/privacy-policy.md`).

### What these tests deliberately do not cover

A JVM unit test cannot exercise anything that needs a real Android framework or
native library. The following are **not** covered and still need a device or
emulator:

- `PostureAnalyzer.analyze()` — needs ML Kit pose detection.
- Every Compose screen, and the navigation graph wiring them together.

### TODO: walk the app on a device

The Kotlin client has never been run. Assemble a debug APK and go through each
feature once, watching for the things a unit test cannot see: permission
prompts, video pickers returning a content URI the app has to copy, playback
seeking landing on the frame the analysis measured, and state surviving a
rotation or a trip through the background.
