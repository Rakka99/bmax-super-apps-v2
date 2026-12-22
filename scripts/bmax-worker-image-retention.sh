#!/bin/bash
# Retensi image worker BMAX.
# Menyisakan N versi terbaru (default 2) + semua image yang sedang dipakai container.
# Pemakaian: bmax-worker-image-retention.sh [repo]   (default bmax-worker-phase74)
set -uo pipefail

REPO="${1:-bmax-worker-phase74}"
KEEP="${KEEP_VERSIONS:-2}"
LOG="${LOG_FILE:-/var/log/bmax-worker-image-retention.log}"
LOCK=/var/lock/bmax-image-retention.lock
TS=$(date -u +%FT%TZ)

mkdir -p "$(dirname "$LOG")"
exec 9>"$LOCK"
flock -n 9 || exit 0

# Rotasi sederhana: simpan satu arsip bila log > 2 MB.
if [ -f "$LOG" ] && [ "$(stat -c%s "$LOG")" -gt 2097152 ]; then
  mv -f "$LOG" "$LOG.1"
fi

{
  echo "=== $TS repo=$REPO keep=$KEEP ==="

  mapfile -t tags < <(docker images "$REPO" --format '{{.Tag}}' 2>/dev/null | grep -v '^<none>$' | sort -Vr)
  if [ "${#tags[@]}" -eq 0 ]; then
    echo "NO_IMAGES"
    echo "=== selesai ==="
    exit 0
  fi

  mapfile -t running_ids < <(docker ps -q | xargs -r docker inspect --format '{{.Image}}' 2>/dev/null | sort -u)

  freed=0
  idx=0
  for tag in "${tags[@]}"; do
    img="$REPO:$tag"
    id=$(docker image inspect --format '{{.Id}}' "$img" 2>/dev/null) || continue
    running=0
    for rid in "${running_ids[@]:-}"; do
      [ "$rid" = "$id" ] && running=1 && break
    done

    if [ "$idx" -lt "$KEEP" ] || [ "$running" -eq 1 ]; then
      echo "KEEP $img id=${id#sha256:} running=$running"
    else
      size=$(docker image inspect --format '{{.Size}}' "$img" 2>/dev/null || echo 0)
      if docker image rm "$img" >/dev/null 2>&1; then
        echo "REMOVED $img id=${id#sha256:} size=$size"
        freed=$((freed + size))
      else
        echo "SKIP_IN_USE_OR_ERROR $img id=${id#sha256:} size=$size"
      fi
    fi
    idx=$((idx + 1))
  done

  echo "FREED_BYTES=$freed"
  echo "=== selesai ==="
} >>"$LOG" 2>&1
