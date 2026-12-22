#!/usr/bin/env bash
# Dijalankan OTOMATIS oleh rotate-tunnel-token.sh di VPS.
# Jangan dijalankan manual kecuali TOKEN_SRC berisi token baru.
#
# Urutan handoff supaya tanpa downtime:
#   1. token baru ditulis ke file mode 600 (tidak masuk argv/env container),
#   2. connector baru dijalankan sebagai replica kedua dan menunggu
#      "Registered tunnel connection",
#   3. baru setelah itu connector lama dihentikan dan diganti namanya,
#   4. health publik diverifikasi, container lama dihapus.
set -euo pipefail

BASE="${REMOTE_DIR:-/opt/bmax-backoffice}"
NAME="${TUNNEL_CONTAINER:-bmax-cf-tunnel-prod}"
NEXT="$NAME-next"
IMAGE="${TUNNEL_IMAGE:-cloudflare/cloudflared:latest}"
TOKEN_FILE="$BASE/shared/cloudflared.token"
SRC="${TOKEN_SRC:?TOKEN_SRC belum diset}"
HEALTH_URL="${BACKOFFICE_HEALTH_URL:-https://backoffice.bmax.web.id/api/health}"
SUPABASE_URL="${SUPABASE_HEALTH_URL:-https://bmax.web.id/auth/v1/health}"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OLD="$NAME-old-$STAMP"

cleanup_src() {
  rm -f "$SRC"
}
trap cleanup_src EXIT

if ! docker inspect "$NAME" >/dev/null 2>&1; then
  echo "Container $NAME tidak ditemukan." >&2
  exit 2
fi
if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  echo "Image $IMAGE tidak ada di VPS." >&2
  exit 2
fi
if [ ! -s "$SRC" ]; then
  echo "File token baru kosong." >&2
  exit 2
fi

TOKEN="$(tr -d '\r\n' < "$SRC")"
case "$TOKEN" in
  eyJ*) ;;
  *)
    echo "Token baru tidak diawali 'eyJ'." >&2
    exit 2
    ;;
esac
if [ "${#TOKEN}" -lt 100 ]; then
  echo "Token baru terlalu pendek." >&2
  exit 2
fi

# Image cloudflared berjalan sebagai non-root (65532), jadi file token harus
# dimiliki UID itu. Direktori shared tetap 700 root sehingga user host lain
# tidak bisa membacanya.
RUN_UID="${TUNNEL_UID:-65532}"
RUN_GID="${TUNNEL_GID:-65532}"

echo "==> Menyimpan token baru ke $TOKEN_FILE (owner $RUN_UID, mode 400)"
install -d -m 700 "$BASE/shared"
printf '%s' "$TOKEN" > "$TOKEN_FILE.tmp"
chown "$RUN_UID:$RUN_GID" "$TOKEN_FILE.tmp"
chmod 400 "$TOKEN_FILE.tmp"
mv -f "$TOKEN_FILE.tmp" "$TOKEN_FILE"
unset TOKEN

echo "==> Menjalankan connector baru $NEXT (token-file, bukan argv)"
docker rm -f "$NEXT" >/dev/null 2>&1 || true
docker run -d --name "$NEXT" \
  --network host \
  --user "$RUN_UID:$RUN_GID" \
  --restart unless-stopped \
  --log-opt max-size=10m \
  --log-opt max-file=3 \
  -v "$TOKEN_FILE:/etc/cloudflared/token:ro" \
  "$IMAGE" tunnel --no-autoupdate run --token-file /etc/cloudflared/token >/dev/null

ready=0
for _ in $(seq 1 45); do
  if docker logs "$NEXT" 2>&1 | grep -q "Registered tunnel connection"; then
    ready=1
    break
  fi
  sleep 2
done

if [ "$ready" -ne 1 ]; then
  echo "Connector baru belum terdaftar ke Cloudflare. Log:" >&2
  docker logs --tail=40 "$NEXT" >&2 || true
  docker rm -f "$NEXT" >/dev/null 2>&1 || true
  echo "Container lama TIDAK diubah dan masih melayani." >&2
  exit 1
fi

echo "==> Connector baru terdaftar. Handoff: hentikan connector lama"
docker stop --time 15 "$NAME" >/dev/null
docker rename "$NAME" "$OLD"
docker rename "$NEXT" "$NAME"

echo "==> Verifikasi publik"
ok=0
code=""
for _ in $(seq 1 12); do
  code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$HEALTH_URL" || true)"
  if [ "$code" = "200" ]; then
    ok=1
    break
  fi
  sleep 5
done

if [ "$ok" -ne 1 ]; then
  echo "Health publik belum 200 (kode terakhir: ${code:-tanpa respons})." >&2
  docker logs --tail=50 "$NAME" >&2 || true
  echo "Connector lama $OLD sudah dihentikan; token lama tidak berlaku untuk koneksi baru." >&2
  exit 1
fi

curl -fsS --max-time 10 "$HEALTH_URL"
echo
supa_code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$SUPABASE_URL" || true)"
echo "Supabase gateway: HTTP ${supa_code:-tanpa respons} (200/401 = normal tanpa API key)"

echo "==> Menghapus container lama $OLD (token lama tidak tersimpan lagi)"
docker rm -f "$OLD" >/dev/null 2>&1 || true

echo "==> Argumen container sekarang:"
docker inspect -f '{{json .Config.Cmd}}' "$NAME"
docker ps --filter "name=$NAME" --format '{{.Names}} | {{.Status}}'
