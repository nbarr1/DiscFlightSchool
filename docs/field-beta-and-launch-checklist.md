# Field Beta & Google Play Launch Checklist (v2.0.0)

This checklist closes the remaining physical-device QA and owner-only GitHub / Google Play Console steps required to take **Disc Flight School `2.0.0` (`versionCode = 2`)** from CI-verified code to public Google Play release.

---

## 1. Automated Verification Already Enforced in CI

- **Unit tests (`:core:test` + `:app:testDebugUnitTest`):** 45 test files / 365 `@Test` methods covering biomechanics, auto phase detection, zero-weight tripod disc detection + OC-SORT, honest monocular flight metrics, Form ↔ Flight insights, unified throw history, Personal Bag, Disc Roulette, Knowledge Base, and byte-for-byte `PrivacyPolicyTest` parity.
- **Compose Instrumented Test Packaging (`:app:assembleDebugAndroidTest`):** Verifies all 4 `androidTest` UI suites compile and package cleanly on every PR.
- **Android Lint (`:app:lintDebug` + `:app:lintRelease`):** Clean across debug and release builds.
- **Minified Release Bundle & Footprint Guard (`.github/workflows/release-build.yml`):** Verifies R8 shrinking/obfuscation (`:app:bundleRelease`) and enforces the **< 100 MB** AAB footprint budget on every PR.

---

## 2. Physical Device & Outdoor Field Beta Checklist

Run instrumented tests and manual outdoor field validation on **at least 2–3 real Android devices** (budget + flagship, spanning Android 10–15 / API 29–35+ and ideally an older API 24–28 device):

### Automated instrumented run
```bash
cd disc_golf_android
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:assembleDebug
```

### Manual outdoor walkthrough (3/4 rear-oblique tripod setup)
- [ ] **First-launch onboarding:** Verify all 4 pages render cleanly in direct sunlight, pagination dots are legible, Skip/Get started persists `onboarding_complete`, and relaunching lands directly on Home.
- [ ] **System camera & picker permissions:** Confirm recording via **Record a throw** opens the system camera app with **zero** `CAMERA` / `RECORD_AUDIO` / `WRITE_EXTERNAL_STORAGE` prompts from Disc Flight School, and picking a clip works via the system photo picker.
- [ ] **Auto Form + Flight flow (RHBH, LHBH, RHFH, LHFH):**
  - Import or record an uncut 10–20s solo tripod clip filmed from a **3/4 rear-oblique angle** (behind tee, 25–35° toward open/chest side).
  - Verify automatic throw-window localization and 5-phase detection (`reach_back`/`wind_up`, `plant`, `power_pocket`, `release`, `follow_through`) without manual trimming.
  - Tap **Track disc flight**, confirm `SequentialFrameDecoder` (`MediaCodec`) decodes smoothly with upright orientation on both portrait and landscape clips, and inspect `Form` / `Flight` / `Both` overlays + **Full arc** toggle.
  - Test **1-tap keyframe touch-up** on an occluded sky/tree clip and confirm the Catmull-Rom spline updates cleanly.
  - Verify **How your form shaped this flight**, **Top fixes**, and **Practice drill** links open the matching Knowledge Base drills.
- [ ] **Personal Bag & Unified Throw History:**
  - Add 3+ discs from the 356-mold offline catalog in **My Bag** (< 30s) and add 1 custom mold.
  - Tag a throw with a bag disc, enter an optional self-reported distance, delete the source `.mp4` in **Stored videos**, reopen the throw from **Throw history**, and confirm the video-less **Saved Replay Stage** still displays the skeleton, flight arc, disc strip, insights, and angles.
  - Filter **Throw history** by Throw Type, Bag Disc, and Flight Curve and verify the score + distance trend charts update accurately.
- [ ] **Disc Roulette & process-death recovery:**
  - Enable **"Use discs from My Bag"** in Disc Roulette, start a scored round, play 2 holes, force-stop/background-kill the app mid-hole, relaunch, and verify the **Resume active round** banner on Home restores both the round and active hole draft.
  - Verify deleting a saved round from Roulette History / Scorecard works cleanly.
- [ ] **Accessibility & R8 release smoke test:**
  - Test with system font scale at 130%+, TalkBack on Home / Throw Review / My Bag, and system **Remove animations** enabled (Roulette wheel skips spin animation).
  - Install and smoke-test a signed release build (`bundletool` / internal test track) to confirm R8 kept all `kotlinx.serialization`, ML Kit, and Media3 classes intact.

---

## 3. Owner-Only GitHub Governance Checklist

Verified against live repository settings on `nbarr1/DiscFlightSchool`:

- [ ] **Enable GitHub Pages** (`Settings → Pages`): publish `docs/privacy-policy.md` (branch `main`, `/docs` folder or custom static host) to obtain the public Privacy Policy URL required by Google Play Console.
- [ ] **Delete 4 orphaned legacy repository secrets** (`Settings → Secrets and variables → Actions`): remove `CLIENT_API_KEY`, `DOCKERHUB_TOKEN`, `DOCKERHUB_USERNAME`, and `ROBOFLOW_API_KEY` (no workflow reads them).
- [ ] **Enable repo security & branch hygiene** (`Settings → Code security` & `General`): enable **Secret scanning**, **Push protection**, and **Automatically delete head branches** (`delete_branch_on_merge`).
- [ ] **Protect `main` branch** (`Settings → Rules / Branches`): require PRs before merge, block force-push/deletion, and require `Unit tests`, `Android Lint`, `build-apk`, and `release-build-check`.
- [ ] **Generate upload keystore & provision `production` GitHub Environment** (`Settings → Environments → production`):
  1. Generate and securely back up the Play upload keystore locally (never commit it):
     ```bash
     keytool -genkey -v -keystore upload-keystore.jks \
       -keyalg RSA -keysize 2048 -validity 10000 -alias upload
     base64 -w0 upload-keystore.jks
     ```
  2. Restrict the `production` environment to `main` (optionally requiring manual approval) and add:
     - `RELEASE_KEYSTORE_BASE64`
     - `RELEASE_STORE_PASSWORD`
     - `RELEASE_KEY_ALIAS`
     - `RELEASE_KEY_PASSWORD`

---

## 4. Google Play Console Submission Steps

1. Run the **`Release Build`** workflow manually (`workflow_dispatch` on `main`) to produce the signed `app-release.aab` + R8 `mapping.txt` artifact (already checked against `< 100 MB` budget, unit tests, and `lintRelease`).
2. In **Google Play Console → App Content → Privacy Policy**, enter the public URL serving `docs/privacy-policy.md`.
3. In **Google Play Console → App Content → Data safety**, enter the reproducible answers from `docs/data-safety-answers.md` (re-verifying Google's current ML Kit Android Data Disclosure for `pose-detection-accurate`).
4. Upload `app-release.aab` and `mapping.txt` to **Internal testing** / **Closed beta**, complete the physical-device field beta above, and promote to **Production** once clean (remembering to increment `versionCode` in `disc_golf_android/app/build.gradle.kts` on every subsequent upload).
