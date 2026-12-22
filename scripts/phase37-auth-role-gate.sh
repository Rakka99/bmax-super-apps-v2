#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

# Production login must resolve roles from profiles/get_current_user_context(), not auth metadata.
if grep -RInE 'app_metadata|appMetadata|user_metadata.*role|metadata\.role' app/src/main/java --include='*.kt' >/tmp/bmax_phase37_role_scan.txt; then
  echo 'ERROR: obsolete auth metadata role dependency detected in Android production source:'
  cat /tmp/bmax_phase37_role_scan.txt
  exit 1
fi

if grep -RInE 'Role akun belum ditetapkan di app_metadata|YOUR_PROJECT\.supabase\.co' app/src/main/java --include='*.kt' >/tmp/bmax_phase37_placeholder_scan.txt; then
  echo 'ERROR: obsolete role/placeholder runtime path detected:'
  cat /tmp/bmax_phase37_placeholder_scan.txt
  exit 1
fi

for required in \
  'get_current_user_context' \
  'OperationalRoleMapper' \
  'get_biller_login_verification_summary'; do
  if ! grep -RIn "$required" app/src/main/java supabase/migrations --include='*.kt' --include='*.sql' >/dev/null; then
    echo "ERROR: required Phase37 component missing: $required"
    exit 1
  fi
done

echo 'PHASE 37 AUTH/ROLE STATIC GATE: PASS'
