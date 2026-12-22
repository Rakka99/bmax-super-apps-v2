#!/usr/bin/env bash
# Jalankan di VPS: ssh ... 'bash -s' < backoffice/deploy/healthcheck.sh
# atau langsung di VPS. Memeriksa container dan endpoint publik.
set -euo pipefail

LOCAL_URL="${LOCAL_URL:-http://127.0.0.1:3101/api/health}"
PUBLIC_URL="${PUBLIC_URL:-https://backoffice.bmax.web.id/api/health}"

check() {
  local name="$1" url="$2" body code
  body="$(mktemp)"
  code="$(curl -sS -o "$body" -w '%{http_code}' --max-time 8 "$url" 2>/dev/null || true)"
  echo "--- $name ($url) HTTP ${code:-000}"
  cat "$body" 2>/dev/null || true
  echo
  rm -f "$body"
  [ "$code" = "200" ]
}

if command -v docker >/dev/null 2>&1; then
  echo "--- container"
  docker inspect --format '{{.State.Status}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}} image={{.Config.Image}}' bmax-backoffice 2>/dev/null || echo "container tidak ditemukan"
  echo
fi

local_ok=0
public_ok=0
check "lokal" "$LOCAL_URL" && local_ok=1
check "publik" "$PUBLIC_URL" && public_ok=1

if [ "$local_ok" -eq 1 ] && [ "$public_ok" -eq 1 ]; then
  echo "OK: lokal dan publik sehat."
  exit 0
fi

echo "GAGAL: lokal=$local_ok publik=$public_ok" >&2
echo "Periksa: docker logs --tail=100 bmax-backoffice" >&2
exit 1
