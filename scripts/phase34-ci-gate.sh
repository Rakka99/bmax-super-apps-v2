#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

bash scripts/verify-build-ready.sh

for f in app/src/main/java/com/example/SupabaseClient.kt app/src/main/java/com/example/BmaxRepository.kt; do
  [[ -f "$f" ]] || echo "NOTE: expected source path not found: $f"
done

if grep -RInE 'SUPABASE_SERVICE_ROLE|SUPABASE_SERVICE_KEY|sb_secret_|BEGIN PRIVATE KEY' app/src/main --include='*.kt' --include='*.xml' >/dev/null; then
  echo 'ERROR: privileged secret detected in Android source'
  exit 1
fi

if grep -RInE 'https?://[^ ]*(service_role|secret)' app/src/main --include='*.kt' --include='*.xml' >/dev/null; then
  echo 'ERROR: suspicious privileged URL detected in Android source'
  exit 1
fi

echo 'PHASE 34 CI STATIC GATE: PASS'
