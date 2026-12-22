#!/usr/bin/env bash
# Untuk tunnel Cloudflare yang dikelola lewat FILE LOKAL (/etc/cloudflared/config.yml).
# VPS bmax.web.id memakai tunnel container dengan token/remote config, jadi
# JANGAN jalankan skrip ini di sana; tambahkan Published application route
# (tab Routes pada tunnel, dulu bernama Public Hostname) lewat dashboard.
#
# Jalankan DI VPS file-managed sebagai root, sekali saja:
#   ssh -i .work/bmax_deploy_key -p 20241 root@IP 'bash -s' < backoffice/deploy/configure-cloudflare.sh
#
# Skrip ini:
#   1. mencadangkan config cloudflared,
#   2. menambahkan hostname backoffice.bmax.web.id -> http://127.0.0.1:3101
#      sebagai aturan ingress pertama (di atas catch-all),
#   3. memvalidasi config sebelum mengganti file aktif,
#   4. membuat DNS route bila cert.pem tersedia,
#   5. merestart cloudflared dan memeriksa health publik.
set -euo pipefail

HOSTNAME_BACKOFFICE="${BACKOFFICE_HOSTNAME:-backoffice.bmax.web.id}"
SERVICE_URL="${BACKOFFICE_SERVICE_URL:-http://127.0.0.1:3101}"

if [ "$(id -u)" -ne 0 ]; then
  echo "Jalankan sebagai root." >&2
  exit 2
fi

if ! command -v cloudflared >/dev/null 2>&1; then
  echo "cloudflared tidak ditemukan di PATH." >&2
  exit 2
fi

CONFIG="${CLOUDFLARED_CONFIG:-}"
if [ -z "$CONFIG" ]; then
  for candidate in /etc/cloudflared/config.yml /etc/cloudflared/config.yaml /root/.cloudflared/config.yml; do
    if [ -f "$candidate" ]; then
      CONFIG="$candidate"
      break
    fi
  done
fi

if [ -z "$CONFIG" ] || [ ! -f "$CONFIG" ]; then
  echo "Config cloudflared tidak ditemukan. Set CLOUDFLARED_CONFIG=/path/config.yml" >&2
  exit 2
fi

echo "==> Config: $CONFIG"

if grep -qE "^[[:space:]]*-[[:space:]]*hostname:[[:space:]]*${HOSTNAME_BACKOFFICE//./\\.}[[:space:]]*$" "$CONFIG"; then
  echo "==> Ingress $HOSTNAME_BACKOFFICE sudah ada; tidak menambah duplikat."
else
  if ! grep -qE "^[[:space:]]*ingress:[[:space:]]*$" "$CONFIG"; then
    echo "Blok 'ingress:' tidak ditemukan (mungkin format inline). Tambahkan manual:" >&2
    echo "  - hostname: $HOSTNAME_BACKOFFICE" >&2
    echo "    service: $SERVICE_URL" >&2
    exit 2
  fi

  BACKUP="/root/cloudflared-config.bak-$(date -u +%Y%m%dT%H%M%SZ)"
  cp -a "$CONFIG" "$BACKUP"
  echo "==> Backup: $BACKUP"

  TMP="$(mktemp)"
  awk -v host="$HOSTNAME_BACKOFFICE" -v service="$SERVICE_URL" '
    { print }
    /^[[:space:]]*ingress:[[:space:]]*$/ && !done {
      print "  - hostname: " host
      print "    service: " service
      done = 1
    }
  ' "$CONFIG" > "$TMP"

  if ! cloudflared tunnel --config "$TMP" ingress validate >/dev/null 2>&1; then
    echo "Validasi ingress gagal; config lama tidak diubah." >&2
    rm -f "$TMP"
    exit 1
  fi

  cat "$TMP" > "$CONFIG"
  rm -f "$TMP"
  echo "==> Ingress ditambahkan."
fi

TUNNEL="$(awk -F': *' '/^tunnel:/{print $2; exit}' "$CONFIG" | tr -d '\r"')"
if [ -z "$TUNNEL" ]; then
  echo "Tunnel ID/nama tidak ditemukan di config; DNS harus dibuat manual." >&2
fi

CERT=""
for candidate in /root/.cloudflared/cert.pem /etc/cloudflared/cert.pem; do
  if [ -f "$candidate" ]; then
    CERT="$candidate"
    break
  fi
done

dns_ready=0
if [ -n "$TUNNEL" ] && [ -n "$CERT" ]; then
  if cloudflared tunnel route dns "$TUNNEL" "$HOSTNAME_BACKOFFICE"; then
    dns_ready=1
  else
    echo "Membuat DNS route gagal (mungkin record sudah ada)." >&2
    dns_ready=1
  fi
else
  echo
  echo "cert.pem Cloudflare tidak ditemukan. Buat record di Cloudflare Dashboard:"
  echo "  Type   : CNAME"
  echo "  Name   : backoffice"
  echo "  Target : ${TUNNEL:-<TUNNEL_ID>}.cfargotunnel.com"
  echo "  Proxy  : Proxied (oranye)"
  echo
fi

if systemctl is-active --quiet cloudflared 2>/dev/null; then
  systemctl restart cloudflared
  echo "==> cloudflared (systemd) direstart."
elif command -v docker >/dev/null 2>&1 && docker ps --format '{{.Names}}' | grep -qx cloudflared; then
  docker restart cloudflared >/dev/null
  echo "==> container cloudflared direstart."
else
  echo "cloudflared tidak berjalan via systemd/docker; restart manual diperlukan." >&2
fi

if [ "$dns_ready" -eq 1 ]; then
  echo "==> Menunggu health publik"
  for _ in $(seq 1 30); do
    if curl -fsS --max-time 6 "https://$HOSTNAME_BACKOFFICE/api/health" >/dev/null 2>&1; then
      curl -fsS --max-time 6 "https://$HOSTNAME_BACKOFFICE/api/health"
      echo
      exit 0
    fi
    sleep 3
  done
  echo "Health publik belum merespons; periksa DNS tunnel dan container." >&2
  exit 1
fi

echo "Ingress aktif. Setelah DNS dibuat, uji: curl -fsS https://$HOSTNAME_BACKOFFICE/api/health"
