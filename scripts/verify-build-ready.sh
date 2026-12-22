#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
fail=0
for f in settings.gradle.kts build.gradle.kts app/build.gradle.kts gradle/libs.versions.toml gradle/wrapper/gradle-wrapper.properties .env.example; do
  [[ -f "$f" ]] || { echo "MISSING: $f"; fail=1; }
done
[[ -d app/src/main ]] || { echo "MISSING: app/src/main"; fail=1; }
grep -q 'compileSdk = 37' app/build.gradle.kts || { echo "compileSdk not 37.x"; fail=1; }
grep -q 'targetSdk = 37' app/build.gradle.kts || { echo "targetSdk not 37"; fail=1; }
grep -q 'minSdk = 26' app/build.gradle.kts || { echo "minSdk not 26"; fail=1; }
grep -q 'isMinifyEnabled = true' app/build.gradle.kts || { echo "release minification disabled"; fail=1; }
grep -q 'usesCleartextTraffic="false"' app/src/main/AndroidManifest.xml || { echo "cleartext traffic not disabled"; fail=1; }
if grep -RInE 'SUPABASE_SERVICE_ROLE|sb_secret_|sk-proj-|BEGIN PRIVATE KEY' app/src/main --include='*.kt' --include='*.xml' >/dev/null; then
  echo "ERROR: privileged secret detected in app source"; fail=1
fi
if grep -RInE 'TODO|FIXME|NotImplementedException' app/src/main --include='*.kt' >/dev/null; then
  echo "WARNING: TODO/FIXME/NotImplementedException found"; grep -RInE 'TODO|FIXME|NotImplementedException' app/src/main --include='*.kt' || true
fi
if [[ -f gradlew ]]; then
  echo "Gradle launcher: present"
else
  echo "NOTE: gradlew is not bundled; Android Studio may use configured Gradle or regenerate wrapper."
fi
if [[ -n "${ANDROID_HOME:-}" && -d "${ANDROID_HOME}" ]]; then echo "ANDROID_HOME: $ANDROID_HOME"; else echo "NOTE: ANDROID_HOME not set in this environment"; fi
if [[ $fail -ne 0 ]]; then exit 1; fi
echo "BUILD-READY STATIC CHECK: PASS"
