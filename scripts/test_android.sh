#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

# The Gradle wrapper downloads its own distribution and Foojay provisions
# JDK 17 on any JDK 17+ host; the :app module also requires the Android SDK.
pushd "$REPO_ROOT/disc_golf_android" >/dev/null
./gradlew :core:test :app:testDebugUnitTest
popd >/dev/null
