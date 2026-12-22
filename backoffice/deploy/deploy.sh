#!/usr/bin/env bash
# Deploy backoffice dari workstation ke VPS.
# Jalankan dari Git Bash:
#   DEPLOY_HOST=root@IP_VPS bash backoffice/deploy/deploy.sh
set -euo pipefail

BACKOFFICE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(cd "$BACKOFFICE_DIR/.." && pwd)"

HOST="${DEPLOY_HOST:-}"
PORT="${DEPLOY_PORT:-20241}"
KEY="${SSH_KEY:-$REPO_DIR/.work/bmax_deploy_key}"
REMOTE_DIR="${REMOTE_DIR:-/opt/bmax-backoffice}"
ENV_FILE="$BACKOFFICE_DIR/.env.local"
KNOWN_HOSTS="$BACKOFFICE_DIR/deploy/.deploy_known_hosts"
RELEASE="$(date -u +%Y%m%dT%H%M%SZ)"
TARBALL="/tmp/bmax-backoffice-$RELEASE.tgz"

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

cleanup() {
  rm -f "$TARBALL"
}
trap cleanup EXIT

echo "==> Membuat arsip rilis $RELEASE"
tar -czf "$TARBALL" -C "$BACKOFFICE_DIR" \
  --exclude=./node_modules \
  --exclude=./.next \
  --exclude=./.env.local \
  --exclude=./.env.production \
  --exclude=./tsconfig.tsbuildinfo \
  --exclude=./deploy/.deploy_known_hosts \
  --exclude=./.cloudflared.token* \
  --exclude=./.login-test.json \
  --exclude=./*.log \
  .

echo "==> Menyiapkan direktori di VPS"
ssh "${SSH_OPTS[@]}" "$HOST" \
  "mkdir -p '$REMOTE_DIR/releases' '$REMOTE_DIR/shared' && chmod 700 '$REMOTE_DIR/shared'"

if ! ssh "${SSH_OPTS[@]}" "$HOST" "test -s '$REMOTE_DIR/shared/.env.production'"; then
  if [ ! -f "$ENV_FILE" ]; then
    echo "Env produksi di VPS belum ada dan $ENV_FILE tidak ditemukan." >&2
    exit 2
  fi
  echo "==> Mengunggah env produksi (sekali saja, tidak dicetak)"
  scp -q "${SCP_OPTS[@]}" "$ENV_FILE" "$HOST:$REMOTE_DIR/shared/.env.production"
  ssh "${SSH_OPTS[@]}" "$HOST" "chmod 600 '$REMOTE_DIR/shared/.env.production'"
fi

echo "==> Mengunggah arsip"
scp -q "${SCP_OPTS[@]}" "$TARBALL" "$HOST:/tmp/bmax-backoffice-$RELEASE.tgz"

echo "==> Build dan start rilis $RELEASE"
ssh "${SSH_OPTS[@]}" "$HOST" \
  "RELEASE='$RELEASE' REMOTE_DIR='$REMOTE_DIR' bash -s" \
  < "$BACKOFFICE_DIR/deploy/remote-deploy.sh"

echo
echo "Selesai. Rilis: $RELEASE"
echo "Cek: https://backoffice.bmax.web.id/login"
echo "Health: https://backoffice.bmax.web.id/api/health"
