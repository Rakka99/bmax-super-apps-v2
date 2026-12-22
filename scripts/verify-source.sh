#!/usr/bin/env bash
set -euo pipefail
if grep -RniE 'service_role|SUPABASE_SERVICE_ROLE|eyJ[a-zA-Z0-9_-]{20,}' app/src app/build.gradle.kts --exclude-dir=build; then
  echo "ERROR: possible secret found in Android source." >&2
  exit 1
fi
if grep -Rni 'http://' app/src/main/java app/src/main/kotlin 2>/dev/null; then
  echo "ERROR: cleartext HTTP endpoint found in source." >&2
  exit 1
fi
echo "Source security scan passed."
