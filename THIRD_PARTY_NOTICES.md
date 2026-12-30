# Third-Party Notices

Disc Flight School is licensed under the MIT License (see [`LICENSE`](LICENSE)).

This project includes or depends on the following third-party software components, each governed by its own license terms. Because Android APK/AAB packaging excludes duplicate `/META-INF/{AL2.0,LGPL2.1}` files, this notice file serves as the canonical attribution inventory for retained runtime, test, and build dependencies pinned in `disc_golf_android/gradle/libs.versions.toml` and `disc_golf_android/settings.gradle.kts`.

---

## 1. Apache License 2.0

The following components are licensed under the **Apache License, Version 2.0** (https://www.apache.org/licenses/LICENSE-2.0):

### AndroidX / Jetpack Runtime Libraries (Copyright The Android Open Source Project)
- `androidx.core:core-ktx:1.20.0`
- `androidx.lifecycle:lifecycle-runtime-compose:2.11.0`
- `androidx.activity:activity-compose:1.13.0`
- `androidx.compose:compose-bom:2026.12.00` (managing `androidx.compose.ui:ui`, `androidx.compose.ui:ui-graphics`, `androidx.compose.material3:material3`, and `androidx.compose.material:material-icons-extended`)
- `androidx.navigation:navigation-compose:2.10.2`
- `androidx.media3:media3-exoplayer:1.11.1`
- `androidx.media3:media3-ui:1.11.1`
- `androidx.media3:media3-common:1.11.1`

### Kotlin & Kotlinx Libraries (Copyright JetBrains s.r.o. and Kotlin contributors)
- `org.jetbrains.kotlin:kotlin-stdlib:2.5.0`
- `org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0`
- `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0`
- `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0`
- `org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0` *(test dependency only)*

### Build-Time Toolchain & Plugins (not packaged into release binaries)
- Gradle `9.9.4` (Copyright Gradle Inc.)
- Android Gradle Plugin `com.android.application:9.5.3` (Copyright The Android Open Source Project)
- Kotlin Gradle Plugins `org.jetbrains.kotlin.jvm`, `org.jetbrains.kotlin.plugin.compose`, `org.jetbrains.kotlin.plugin.serialization` `2.5.0` (Copyright JetBrains s.r.o.)
- `org.gradle.toolchains.foojay-resolver-convention:1.0.0` (Copyright Gradle Inc. / Foojay)

---

## 2. Google ML Kit Terms of Service (Proprietary)

- **Component:** `com.google.mlkit:pose-detection-accurate:18.0.0-beta5` (Copyright Google LLC)
- **Terms:** Subject to the [Google APIs Terms of Service](https://developers.google.com/terms) and the [Google ML Kit Terms of Service](https://developers.google.com/ml-kit/terms).
- **Notes:**
  - Bundled on-device pose estimation model; video frames are processed locally and never uploaded.
  - Beta artifact (`18.0.0-beta5`, provided without an SLA).
  - Includes Google Play Services / ML Kit technical diagnostic telemetry as documented in Google's [ML Kit Android Data Disclosure](https://developers.google.com/ml-kit/android-data-disclosure) and reflected in `docs/data-safety-answers.md`.

---

## 3. GNU General Public License v2.0 with Classpath Exception (`GPL-2.0-with-classpath-exception`)

- **Component:** `com.android.tools:desugar_jdk_libs:2.1.5` (Copyright Oracle / OpenJDK contributors and Google LLC)
- **Upstream Source:** https://github.com/google/desugar_jdk_libs
- **License:** [GNU General Public License, Version 2.0 with the Classpath Exception](https://openjdk.org/legal/gplv2+ce.html)
- **Notes:** Compiled into the Android DEX output via `coreLibraryDesugaring` to provide `java.time` APIs on Android API 24–25. The Classpath Exception permits linking and distributing this library alongside MIT-licensed application code without imposing GPL copyleft obligations on Disc Flight School.

---

## 4. Eclipse Public License 1.0 (`EPL-1.0`)

- **Component:** `junit:junit:4.13.2` (Copyright JUnit contributors)
- **Upstream Source:** https://junit.org/junit4/
- **License:** [Eclipse Public License, Version 1.0](https://www.eclipse.org/legal/epl-v10.html)
- **Notes:** Unit test dependency only (`testImplementation` in `:core` and `:app`); not packaged into release APK/AAB artifacts.

---

## 5. Disc Manufacturer Names & Trademarks (Non-Affiliation Notice)

The bundled offline disc catalog (`disc_golf_android/app/src/main/assets/data/disc_catalog.json`) lists publicly published disc manufacturer names, mold names, and four-number flight ratings solely for nominative identification so players can log the discs in their personal bag. All manufacturer and mold names are trademarks or registered trademarks of their respective owners (including Innova Champion Discs, Discraft, MVP Disc Sports / Axiom / Streamline, Latitude 64, Dynamic Discs, Westside Discs, Discmania, Kastaplast, Prodigy Disc, Clash Discs, Thought Space Athletics, Gateway, Mint Discs, Trash Panda, Infinite Discs, and Legacy Discs). Disc Flight School is not affiliated with, endorsed by, or sponsored by any disc golf manufacturer, and bundles no manufacturer logos, stamp artwork, or copyrighted descriptions.
