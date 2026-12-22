#!/usr/bin/env bash
# Rollback ke rilis sebelumnya (image sudah ada di VPS).
#   DEPLOY_HOST=root@IP_VPS bash backoffice/deploy/rollback.sh
set -euo pipefail

BACKOFFICE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(cd "$BACKOFFICE_DIR/.." && pwd)"
HOST="${DEPLOY_HOST:-}"
PORT="${DEPLOY_PORT:-20241}"
KEY="${SSH_KEY:-$REPO_DIR/.work/bmax_deploy_key}"
REMOTE_DIR="${REMOTE_DIR:-/opt/bmax-backoffice}"
KNOWN_HOSTS="$BACKOFFICE_DIR/deploy/.deploy_known_hosts"

if [ -z "$HOST" ]; then
  echo "DEPLOY_HOST belum diset. Contoh: DEPLOY_HOST=root@1.2.3.4" >&2
  exit 2
fi

ssh -i "$KEY" \
  -p "$PORT" \
  -o IdentitiesOnly=yes \
  -o StrictHostKeyChecking=accept-new \
  -o UserKnownHostsFile="$KNOWN_HOSTS" \
  -o ConnectTimeout=15 \
  "$HOST" "REMOTE_DIR='$REMOTE_DIR' bash -s" <<'REMOTE'
set -euo pipefail
BASE="${REMOTE_DIR:-/opt/bmax-backoffice}"
ENV_FILE="$BASE/shared/.env.production"
CURRENT="$(readlink -f "$BASE/current" 2>/dev/null || true)"
# Pilih rilis yang lebih lama dari current berdasarkan nama timestamp, bukan mtime.
TARGET="$(ls -1d "$BASE"/releases/* 2>/dev/null | sort | awk -v cur="$CURRENT" '$0 < cur { prev = $0 } END { if (prev) print prev }')"

if [ -z "$TARGET" ]; then
  echo "Tidak ada rilis sebelumnya untuk rollback." >&2
  exit 2
fi

TAG="$(basename "$TARGET")"
if ! docker image inspect "bmax-backoffice:$TAG" >/dev/null 2>&1; then
  echo "Image bmax-backoffice:$TAG tidak ada; rollback tidak bisa dilakukan." >&2
  exit 2
fi

echo "==> Rollback ke $TAG"
cd "$TARGET"
IMAGE_TAG="$TAG" docker compose -f docker-compose.prod.yml --env-file "$ENV_FILE" up -d --remove-orphans

healthy=0
for _ in $(seq 1 30); do
  if curl -fsS --max-time 5 http://127.0.0.1:3101/api/health >/dev/null 2>&1; then
    healthy=1
    break
  fi
  sleep 2
done

if [ "$healthy" -ne 1 ]; then
  echo "Rollback start tetapi healthcheck gagal. Periksa: docker logs bmax-backoffice" >&2
  exit 1
fi

ln -sfn "$TARGET" "$BASE/current"
curl -fsS --max-time 5 http://127.0.0.1:3101/api/health
echo
echo "==> Rollback selesai: $TAG"
REMOTE
