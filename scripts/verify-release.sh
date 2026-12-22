#!/usr/bin/env bash
set -euo pipefail

required=(KEYSTORE_PATH STORE_PASSWORD KEY_PASSWORD)
for name in "${required[@]}"; do
  if [[ -z "${!name:-}" ]]; then
    echo "ERROR: $name is required for release signing." >&2
    exit 1
  fi
done

if [[ -z "${SUPABASE_URL:-}" || -z "${SUPABASE_ANON_KEY:-}" ]]; then
  echo "ERROR: SUPABASE_URL and SUPABASE_ANON_KEY must be provided through environment/.env." >&2
  exit 1
fi

echo "Release environment validation passed."
