#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAVA_DIR="$ROOT/app/src/main/java"
fail=0
for p in "service_role" "sb_secret_" "sk-proj-" "AIzaSy"; do
  if grep -R -n --exclude-dir=build --exclude-dir=.git --exclude-dir=build --exclude='*.md' --exclude='*verify*' --exclude='phase33-static-gate.sh' "$p" "$ROOT/app/src/main" >/dev/null 2>&1; then
    echo "FAIL: possible secret pattern: $p"; fail=1
  fi
done
if grep -R -n 'Rahmat K\|BUDI SANTOSO\|SITI NURHALIZA\|MEI / 2024\|20 Mei 2024' "$JAVA_DIR" --exclude='AppDatabase.kt' >/dev/null 2>&1; then
  echo "FAIL: production fake-data fallback detected"; fail=1
fi
if grep -R -n 'android:allowBackup="true"\|usesCleartextTraffic="true"' "$ROOT/app/src/main/AndroidManifest.xml" >/dev/null 2>&1; then
  echo "FAIL: insecure Android manifest setting"; fail=1
fi
if [[ $fail -ne 0 ]]; then exit 1; fi
echo "PASS: Phase 33 static source gate"
