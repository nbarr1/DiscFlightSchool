# Google Play Data Safety Answers

This document is the reproducible answer key for the Google Play Console **App Content -> Data safety** form for Disc Flight School (`com.discflightschool.app`).

> **Maintenance rule:** Any pull request that adds an HTTP client, a third-party SDK, or a permission touching user content **must** update `docs/data-safety-answers.md`, `disc_golf_android/app/src/main/kotlin/com/discflightschool/app/ui/screens/settings/PrivacyPolicy.kt`, and `docs/privacy-policy.md` together. (`PrivacyPolicyTest` enforces byte-for-byte parity between `PrivacyPolicy.kt` and `docs/privacy-policy.md`.)

## Top-level Play Console answers

| Question | Answer | Basis in source |
|---|---|---|
| Does your app collect or share any of the required user data types? | **Yes** | Solely due to Google ML Kit's built-in technical diagnostics transmitted via Google Play Services (`com.google.mlkit:pose-detection-accurate:18.0.0-beta5`). The app itself has no backend, no user accounts, no analytics SDK, and no first-party data collection. |
| Is all of the user data collected by your app encrypted in transit? | **Yes** | Google ML Kit / Google Play Services telemetry uses HTTPS, and the app declares `cleartextTrafficPermitted="false"` in `disc_golf_android/app/src/main/res/xml/network_security_config.xml`. |
| Do you provide a way for users to request that their data is deleted? / Account creation | **No account system** | The app does not offer accounts, login, or server-side user profiles. All user-generated data lives locally on the device. |

## Data types table

| Play Console Data Type | Collected | Shared | Purpose | Source & technical notes |
|---|---|---|---|---|
| **App info and performance -> Diagnostics** | **Yes** | **No** | Analytics, App functionality | `com.google.mlkit:pose-detection-accurate:18.0.0-beta5`. Per Google's official [ML Kit Android Data Disclosure](https://developers.google.com/ml-kit/android-data-disclosure), ML Kit collects API initialization, inference latency, and error diagnostics via Google Play Services. Media frames themselves are never transmitted. |
| **Device or other IDs** | **Yes** | **No** | Analytics, App functionality | App-scoped Firebase Installations / ML Kit instance identifier used by ML Kit diagnostic transport (not linked to personal identity and never used for advertising or cross-app tracking). |
| **Photos and videos** | **No** | **No** | — | Picked or captured throw clips are copied into app-private storage (`context.filesDir/videos/` in `VideoLibrary.kt`) and analyzed 100% on-device using the statically bundled ML Kit pose model and pure-Kotlin/Android `MediaCodec` flight tracking (`SequentialFrameDecoder.kt` + `TripodMotionDiscDetector.kt` — zero extra third-party SDKs). Videos never leave the device. |
| **Audio** | **No** | **No** | — | `RECORD_AUDIO` is not declared in `AndroidManifest.xml`. Video capture delegates to the system camera app and clips stay on-device. |
| **Personal info** (name, email, etc.) | **No** | **No** | — | Player names entered in Disc Roulette stay in local `SharedPreferences` only; never transmitted. |
| **Financial info** | **No** | **No** | — | No payments, billing SDK, or ads. |
| **Location** | **No** | **No** | — | No location permissions or APIs. |
| **Contacts / Messages / Calendar** | **No** | **No** | — | Not accessed. |
| **App activity (in-app search history)** | **No** | **No** | — | Knowledge Base searches the bundled local `knowledge_base.json` asset offline only. (AI search was removed.) |

## Local on-device storage inventory (never transmitted)

1. **`SharedPreferences`** (`"disc_flight_school"`, `Context.MODE_PRIVATE` in `AppContainer.kt`):
   - User preferences (`AppPreferences.kt`): `onboarding_complete`, `is_left_handed`, `preferred_throw_type`, `roulette_use_bag`.
   - Personal Bag (`BagRepository.kt`): `personal_bag` (user-owned disc specs, plastic/weight/notes, active/shelf flag).
   - Active drafts: `workbench_draft` (`WorkbenchState.kt`), `active_scored_round`, `active_scored_player`, `active_hole_draft` (`ScoringRepository.kt`).
   - Saved history & rounds: `throw_session_index`, `throw_session_legacy_migrated` (`ThrowSessionRepository.kt`), `saved_rounds.list` (`ScoringRepository.kt`), `form_session_history.list` (`FormHistoryRepository.kt`), `roulette_spin_history` (`RouletteHistoryRepository.kt`).
   - `android:allowBackup="false"` and Android 12+ `data_extraction_rules.xml` (`disc_golf_android/app/src/main/res/xml/data_extraction_rules.xml`) both exclude app data from cloud backup and device transfer.
2. **App-private throw detail files** (`context.filesDir/throws/*.json.gz` in `GzipFileThrowDetailStore.kt`):
   - Compressed per-throw JSON payloads storing pose frames, phase marks, and tracked flight points outside `SharedPreferences`. Automatically cleaned up when sessions are deleted, cleared, or evicted past the 200-session cap.
3. **App-private video files** (`context.filesDir/videos/` in `VideoLibrary.kt`):
   - Imported clips (`throw_<timestamp>.mp4`) and captured clips (`capture_<timestamp>.mp4`, exposed strictly to the system camera app via `FileProvider` authority `${applicationId}.fileprovider`).
   - Not added to the system media gallery. Removed in-app via Form Coach -> **Stored videos** (`StoredVideosDialog.kt`, which preserves saved analytics and flight tracers while freeing disk space), or when the user clears app storage or uninstalls the app.
   - Completed Roulette rounds and spins can be deleted in-app in **Roulette history** (and on saved **Scorecards**); individual or all throws can be deleted in-app in **Throw history**; bag discs can be edited or removed in **My Bag**.

## Permissions snapshot (`AndroidManifest.xml`)

- `android.permission.INTERNET` — required by Google ML Kit / Google Play Services diagnostic transport; the app makes zero first-party HTTP requests.
- `android.permission.READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`) — fallback for video picking on Android 12 and lower.
- `android.permission.CAMERA`, `android.permission.RECORD_AUDIO`, `android.permission.WRITE_EXTERNAL_STORAGE`, and `android.permission.READ_MEDIA_VIDEO` — deliberately omitted (`ActivityResultContracts.CaptureVideo` delegates recording to the system camera app via `FileProvider` URI grants, and `PickVisualMedia` uses the system photo picker).

## Pre-submission owner checklist

1. Re-verify Google's latest [ML Kit Android Data Disclosure](https://developers.google.com/ml-kit/android-data-disclosure) for `pose-detection-accurate` before submitting to Google Play.
2. Confirm `PrivacyPolicyTest` passes so `PrivacyPolicy.kt` and `docs/privacy-policy.md` remain byte-for-byte identical.
3. Publish `docs/privacy-policy.md` at a public URL (for example, by enabling GitHub Pages on this repository) and enter that URL in **Google Play Console -> App Content -> Privacy Policy**.
4. Walk through `docs/field-beta-and-launch-checklist.md` for final outdoor device QA and owner GitHub/Play Console steps.
