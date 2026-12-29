# Changelog

All notable changes to Disc Flight School are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

Targeting Android `2.0.0` (`versionCode = 2`).

### Added
- Native Kotlin + Jetpack Compose Android client (`disc_golf_android/`, split into pure JVM `:core` and Android `:app` modules) with automatic one-time `FlutterSharedPreferences` upgrade migration.
- Plant throw phase mark and optional self-reported throw distance in Form Coach sessions (`PR #86`).
- `THIRD_PARTY_NOTICES.md` covering Apache 2.0, Google ML Kit ToS, GPLv2+CE (`desugar_jdk_libs`), and EPL 1.0 (`junit`) license obligations.
- `docs/studies/README.md` bibliographic index (DOIs/URLs and copyright attribution for all 11 Knowledge Base studies).
- `docs/data-safety-answers.md` reproducible Google Play Console Data Safety answer key and PR maintenance checklist.
- `CHANGELOG.md` and `.editorconfig` at the repository root.

### Changed
- Upgraded Android toolchain and dependencies: Gradle wrapper `9.9.4` (with verified `distributionSha256Sum` and Foojay toolchain resolver `1.0.0`), Android Gradle Plugin `9.5.3` (`compileSdk` `37.1`), Kotlin `2.5.0`, `kotlinx-serialization-json` `1.13.0`, Compose BOM `2026.12.00` (migrated dropdown call sites to Material 3 `1.5.0` `ExposedDropdownMenu` / `ExposedDropdownMenuAnchorType`), `core-ktx` `1.20.0`, `lifecycle-runtime-compose` `2.11.0`, `activity-compose` `1.13.0`, and `desugar_jdk_libs` `2.1.5` in the version catalog.
- Bumped Android app version to `versionCode = 2` and `versionName = "2.0.0"`.
- Completed accessibility, WCAG contrast, TalkBack, landscape video layout, Material 3 color-role, and predictive Back polish passes (`PR #58`, `PR #84`).
- Hardened GitHub Actions workflows (`.github/workflows/android-tests.yml`, `build.yml`, `release-build.yml`) with 40-character commit SHA action pins, `persist-credentials: false`, `concurrency`, `timeout-minutes: 30`, `:app:lintRelease` in CI, `pull_request` coverage on `build.yml`, `production` environment + `main`-only guard + pre-signing tests/lint + R8 `mapping.txt` upload on `release-build.yml`, and grouped Android/Gradle updates in `.github/dependabot.yml`.
- Updated `scripts/test_android.sh` to resolve the repository root via `BASH_SOURCE[0]` so it runs cleanly from any working directory, renamed `.github/PULL_REQUEST_TEMPLATE.MD` to `.github/pull_request_template.md`, and expanded root `.gitignore`.

### Removed
- Deprecated `androidx.security:security-crypto` dependency and unused `SecretStore` / `InMemorySecretStore` / `EncryptedSecretStore` / `AppContainer.secretStore` plumbing, plus 7 unused direct dependencies (`documentfile`, `lifecycle-runtime-ktx`, `lifecycle-viewmodel-compose`, `ui-tooling`, `ui-tooling-preview`, `androidx-junit`, `espresso-core`) and duplicate `kotlinx-serialization-json` declaration in `:app`.
- Flight tracking screens and Python `server/` training service (`PR #83`, archived for future rebuild in `docs/flight-tracking-rebuild-reference.md`).
- Claude-powered AI search; the Knowledge Base now searches the local bundled research JSON 100% offline.
- Redistributed third-party research PDFs and text extracts under `docs/studies/` (replaced by `docs/studies/README.md`), vendored `.claude/` and `.github/{hooks,agents,skills}/impeccable*` files (including opaque ELF binaries), and stale `.vscode/launch.json`.

## [1.1.0] - 2026-04-05

Published Flutter client release (tag `v1.1.0`, commit `a8be11a`).

## [1.0.0-beta] - 2026-03-27

Initial Flutter beta release (tag `v1.0.0-beta`, commit `1c7221c`).
