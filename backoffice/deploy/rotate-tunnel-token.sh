#!/usr/bin/env bash
# Rotasi token Cloudflare Tunnel (remote-managed) tanpa downtime.
#
# Prasyarat: token BARU dari dashboard Cloudflare sudah disimpan satu baris di
# backoffice/.cloudflared.token (atau TOKEN_FILE=/path/ke/token).
# Jangan menempelkan token ke chat, commit, atau argumen command line.
#
# Contoh:
#   DEPLOY_HOST=root@103.119.237.34 DEPLOY_PORT=20241 \
#     bash backoffice/deploy/rotate-tunnel-token.sh
set -euo pipefail

BACKOFFICE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(cd "$BACKOFFICE_DIR/.." && pwd)"

HOST="${DEPLOY_HOST:-}"
PORT="${DEPLOY_PORT:-20241}"
KEY="${SSH_KEY:-$REPO_DIR/.work/bmax_deploy_key}"
REMOTE_DIR="${REMOTE_DIR:-/opt/bmax-backoffice}"
TOKEN_FILE="${TOKEN_FILE:-${1:-$BACKOFFICE_DIR/.cloudflared.token}}"
KNOWN_HOSTS="$BACKOFFICE_DIR/deploy/.deploy_known_hosts"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
REMOTE_TMP="/tmp/bmax-cf-token-$STAMP"

if [ ! -f "$TOKEN_FILE" ]; then
  echo "File token tidak ditemukan: $TOKEN_FILE" >&2
  echo "Simpan token baru (satu baris, diawali eyJ) lalu jalankan ulang." >&2
  exit 2
fi

# Ambil token 'eyJ...' dari file. Boleh hanya token, boleh seluruh perintah
# instalasi dari dashboard (token diekstrak otomatis).
RAW="$(tr -d '\r\n' < "$TOKEN_FILE")"
TOKEN="$(printf '%s' "$RAW" | grep -oE 'eyJ[A-Za-z0-9._-]{60,}' | head -n1 || true)"
unset RAW
if [ -z "$TOKEN" ]; then
  echo "Tidak menemukan token 'eyJ...' di $TOKEN_FILE." >&2
  echo "Salin token tunnel (bukan API token) dari dashboard, satu baris." >&2
  exit 2
fi
if [ "${#TOKEN}" -lt 100 ] || [ "${#TOKEN}" -gt 4096 ]; then
  echo "Panjang token tidak wajar (${#TOKEN} karakter)." >&2
  exit 2
fi

if [ "${DRY_RUN:-0}" = "1" ]; then
  echo "==> DRY_RUN: token valid (${#TOKEN} karakter), tidak diunggah."
  exit 0
fi

if [ -z "$HOST" ]; then
  echo "DEPLOY_HOST belum diset. Contoh: DEPLOY_HOST=root@1.2.3.4" >&2
  exit 2
fi
if [ ! -f "$KEY" ]; then
  echo "Private key tidak ditemukan: $KEY" >&2
  exit 2
fi

SSH_OPTS=(
  -i "$KEY"
  -p "$PORT"
  -o IdentitiesOnly=yes
  -o StrictHostKeyChecking=accept-new
  -o UserKnownHostsFile="$KNOWN_HOSTS"
  -o ConnectTimeout=15
)
SCP_OPTS=(
  -i "$KEY"
  -P "$PORT"
  -o IdentitiesOnly=yes
  -o StrictHostKeyChecking=accept-new
  -o UserKnownHostsFile="$KNOWN_HOSTS"
  -o ConnectTimeout=15
)

TMP_TOKEN="$(mktemp)"
cleanup() {
  rm -f "$TMP_TOKEN"
}
trap cleanup EXIT

chmod 600 "$TMP_TOKEN"
printf '%s' "$TOKEN" > "$TMP_TOKEN"
unset TOKEN

echo "==> Mengunggah token baru ke VPS (tidak dicetak)"
scp -q "${SCP_OPTS[@]}" "$TMP_TOKEN" "$HOST:$REMOTE_TMP"

echo "==> Rotasi connector di VPS"
ssh "${SSH_OPTS[@]}" "$HOST" \
  "chmod 600 '$REMOTE_TMP' && REMOTE_DIR='$REMOTE_DIR' TOKEN_SRC='$REMOTE_TMP' bash -s" \
  < "$BACKOFFICE_DIR/deploy/remote-rotate-tunnel-token.sh"

echo
echo "Selesai. Token lama sudah tidak dipakai container mana pun."
echo "Health: https://backoffice.bmax.web.id/api/health"
