#!/usr/bin/env bash
# Dijalankan OTOMATIS oleh deploy.sh di VPS. Jangan dijalankan manual kecuali
# arsip /tmp/bmax-backoffice-$RELEASE.tgz sudah ada.
set -euo pipefail

BASE="${REMOTE_DIR:-/opt/bmax-backoffice}"
RELEASE="${RELEASE:?RELEASE belum diset}"
TARBALL="/tmp/bmax-backoffice-$RELEASE.tgz"
ENV_FILE="$BASE/shared/.env.production"
REL_DIR="$BASE/releases/$RELEASE"

if [ ! -f "$TARBALL" ]; then
  echo "Arsip tidak ditemukan: $TARBALL" >&2
  exit 2
fi
if [ ! -s "$ENV_FILE" ]; then
  echo "Env produksi tidak ditemukan: $ENV_FILE" >&2
  exit 2
fi

echo "==> Ekstrak ke $REL_DIR"
mkdir -p "$REL_DIR"
tar -xzf "$TARBALL" -C "$REL_DIR"
rm -f "$TARBALL"
cd "$REL_DIR"

export IMAGE_TAG="$RELEASE"

echo "==> Build image bmax-backoffice:$RELEASE"
docker compose -f docker-compose.prod.yml --env-file "$ENV_FILE" build --pull

echo "==> Start container"
docker compose -f docker-compose.prod.yml --env-file "$ENV_FILE" up -d --remove-orphans

echo "==> Menunggu healthcheck lokal"
healthy=0
for _ in $(seq 1 40); do
  if curl -fsS --max-time 5 http://127.0.0.1:3101/api/health >/dev/null 2>&1; then
    healthy=1
    break
  fi
  sleep 2
done

if [ "$healthy" -ne 1 ]; then
  echo "Healthcheck gagal. Log terakhir:" >&2
  docker compose -f docker-compose.prod.yml --env-file "$ENV_FILE" logs --tail=80 >&2 || true
  echo "Rilis TIDAK dijadikan current. Jalankan rollback bila perlu." >&2
  exit 1
fi

ln -sfn "$REL_DIR" "$BASE/current"

echo "==> Memasang pembersih data uji CRUD"
install -m 755 "$REL_DIR/deploy/cleanup-crud-test-data.sh" "$BASE/shared/cleanup-crud-test-data.sh"
cat > /etc/cron.d/bmax-crud-test-cleanup <<EOF
SHELL=/bin/bash
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
*/5 * * * * root $BASE/shared/cleanup-crud-test-data.sh >/dev/null 2>>/var/log/bmax-crud-test-cleanup.log
EOF
chmod 644 /etc/cron.d/bmax-crud-test-cleanup

# Simpan 5 rilis terakhir; rilis yang baru dibuat tidak boleh ikut terhapus
# meskipun mtime direktori hasil ekstrak lebih lama dari rilis sebelumnya.
ls -1dt "$BASE"/releases/* 2>/dev/null | grep -v -F -x "$REL_DIR" | tail -n +5 | xargs -r rm -rf
# Image lama sengaja tidak dihapus agar rollback tetap bisa.

curl -fsS --max-time 5 http://127.0.0.1:3101/api/health
echo
echo "==> Rilis $RELEASE aktif"
