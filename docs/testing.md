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

Everything ported out of Dart that can be tested without a device lives in
`:core`, which is why the suite concentrates there. Currently the repository
contains **13 unit test files and 132 `@Test` methods** (`9` files / `115`
tests in `:core` and `4` files / `17` tests in `:app`).

| File | Covers |
|---|---|
| `AngleCalculatorTest.kt` (31 tests) | 2-D/3-D joint angles, X-factor sign and magnitude, Catmull-Rom control-point interpolation, anchor filling |
| `PostureMathTest.kt` (32 tests) | lead/trail knee labelling per throw type, physiological-limit clamping vs dropping, angle and keypoint smoothing, pro deviation scoring |
| `ScoringRepositoryTest.kt` (14 tests) | round persistence (including the undo/re-enter duplicate-save regression), corrupt-store resilience, statistics |
| `FlutterPreferencesTest.kt` (10 tests) | migrating legacy `FlutterSharedPreferences` entries (onboarding, JSON and serialized lists, tagged doubles, plain strings, key filtering) |
| `RouletteTest.kt` (9 tests) | disc/power/shape generation, incompatible-combination filtering, difficulty weighting |
| `FormSessionDistanceTest.kt` (6 tests) | plant phase ordering, excluding plant from pro-baseline comparison, and optional self-reported throw distance persistence and validation |
| `FrameSamplingTest.kt` (5 tests) | which timestamps a trimmed clip is sampled at: the trim start, the span, the frame cap, and the clip duration |
| `DataContractsTest.kt` (4 tests) | the persisted formats — landmark keys, ISO timestamps, legacy fields — that an upgrading install still has to read |
| `KnowledgeSearchTest.kt` (4 tests) | local keyword search: tokenizing, ranking, source citations, and the no-keyword and no-match messages |

`:app`'s own unit tests (4 files, 17 `@Test` methods) cover the helpers that
are Android-free but live in the Android module: `FormattingTest.kt` (8 tests —
scorecard and history readouts), `FrameForFractionTest.kt` (4 tests) and
`FrameIndexTest.kt` (4 tests — timestamp-to-frame maths), and
`PrivacyPolicyTest.kt` (1 test — the in-app policy matches
`docs/privacy-policy.md`).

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
