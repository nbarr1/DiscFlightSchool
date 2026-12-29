# Product

<!-- impeccable:product-schema 1 -->

> Confirmed with the product owner on December 29, 2026. This record is the canonical source of product intent for Disc Flight School.

## Platform

android

## Users

- **Primary:** Self-taught beginner-to-intermediate disc golfers filming solo field work outdoors who want simple, actionable fixes to throw farther and cleaner.
- **Secondary:** Solo players and casual groups using Disc Roulette for scored shot challenges on the course.

## Product Purpose

Disc Flight School is a unified **flight-and-form analytics platform** for disc golf. Form Coach is step one, and on-device Flight Tracking plus a Personal Bag are core pillars being unified with it. Success means a solo player can set their phone on a tripod, film one throw, and immediately see both how their body moved and how the disc flew — backed by honest measurements, plain-language fixes, and actionable research-backed drills.

## Positioning

- **Strictly offline, on-device, zero-account, and free** (no ads, no paywalls, no backend server) — including when Flight Tracking returns.
- **Strict coaching honesty:** Never display synthetic or placeholder angles when pose detection fails; surface clear filming fixes and transparent 2D/camera-angle caveats instead.
- **Lean Play Store install footprint:** Optimize or quantize any on-device Flight Tracking model (keeping total download well below 150 MB) rather than shipping bloated weights.

## Operating Context

- Players record throws outdoors on a course or in a field, often in bright sunlight, and review them on the spot or later.
- **Standard capture setup:** One solo tripod video filmed from a **3/4 rear-oblique angle** (behind the tee and 25–35° to the thrower's open/chest side), capturing both the thrower's body and the disc's launch/flight downrange.
- Recording delegates to the **system camera app** via `FileProvider` URI grants (no `CAMERA` or `RECORD_AUDIO` permissions); picking uses the system photo picker.
- Pose skeletons and flight tracers are drawn as bright strokes over video, so the app runs in a single permanent dark theme optimized for outdoor contrast.

## Capabilities and Constraints

- **Launch gate:** Target is a real public Google Play release, **held until Flight Tracking and Personal Bag are built and unified with Form Coach** so the platform launches complete.
- **Form Coach (Backhand & Forehand, RH & LH; putting biomechanics deferred post-launch):**
  - Full automation is the goal (auto-detect throw window and phases, minimal/no manual scrubbing or joint editing). Manual trimming, phase nudging, and pose correction belong behind optional power-user overrides once automation lands.
  - Default to a single composite **target form range** for beginners (no forced pro selection), with individual pro comparisons optional.
- **Flight Tracking (Launch requirement):** On-device visual flight tracer overlay plus core actionable takeaways (**apparent launch angle, observed hyzer/anhyzer flight shape, hang time, and flight curve classification**), with throw distance optional/self-reported unless reliably estimable from a single camera. See `docs/flight-tracking-rebuild-reference.md`.
- **Personal Bag / Disc Library (Launch requirement):** Pre-bundled offline catalog of popular real-world disc molds (Innova, Discraft, MVP, etc.) so players tap to add discs without typing flight numbers, attaching mold/stability context to unified throw records.
- **Knowledge Base:** Offline curated research articles, tightened so Form Coach and Flight Tracking cues link directly to actionable drills and explanations.
- **Disc Roulette:** Distinct on-course/practice companion — feature-complete for launch (kept polished and bug-free rather than expanding scope).
- **Technical constraints:**
  - Native Android app in Kotlin and Jetpack Compose with Material 3 (`minSdk = 24`).
  - Single permanent dark theme (light mode and Dynamic Color are out of scope).
  - Legacy Flutter `SharedPreferences` upgrade migration is not needed (no public Flutter Play Store installs to preserve).
  - The in-app privacy policy (`PrivacyPolicy.kt`) must match `docs/privacy-policy.md`, enforced by `PrivacyPolicyTest`.
  - Date and time formats are pinned by `FormattingTest`.

## Brand Commitments

- The product name is "Disc Flight School."
- The app's mark is the basket drawable (`ic_disc_golf_basket`).
- Copy uses sentence case and plain language.

## Evidence on Hand

- `disc_golf_android/app/src/main/assets/data/pro_baseline_db.json` holds pro reference angles (note: predominantly 2D side-view reference frames across 5 right-handed pros; requires camera-plane reconciliation for 3/4 rear-oblique solo video).
- `disc_golf_android/app/src/main/assets/data/knowledge_base.json` holds the knowledge base articles and citations for 11 studies (`docs/studies/README.md`).
- No testimonials, user research, or usage data exist in the repository. Future work must not invent them.

## Accessibility & Inclusion

- Text meets WCAG 2.2 AA contrast, surfaces separate clearly from the background canvas outdoors, and interactive targets meet 48dp / 3:1 boundaries.
- Text uses the Material type scale in `sp`, honoring system font size.
- Hand-driven animations honor the system Remove animations setting.
