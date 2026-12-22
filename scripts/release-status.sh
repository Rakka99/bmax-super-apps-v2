#!/usr/bin/env bash
# ============================================================================================
# STATUS BUILD RILIS — ringkasan cepat dari log rilis proyek ini:
#   build/release-*.log     log Gradle mentah (tahap terakhir, BUILD SUCCESSFUL/FAILED, GRADLE_EXIT)
#   build-release-*.log     log wrapper scripts/release.sh (RELEASE_EXIT, RILIS SELESAI/GAGAL)
# Keduanya dipasangkan per versi supaya status satu rilis terbaca utuh dalam satu perintah.
#
# Tidak membangun apa pun dan tidak mengubah berkas; hanya membaca log, APK, dan dist/.
#
# Per log Gradle (terbaru lebih dulu) ditampilkan:
#   - kapan log terakhir diubah
#   - tahap terakhir yang tercatat (baris "> Task :...")
#   - penanda akhir: BUILD SUCCESSFUL / BUILD FAILED / tidak ada
#   - GRADLE_EXIT
#   - APK di app/build/outputs/apk/release: ukuran, waktu, baru atau lama
#   - versi APK (aapt2, bila build-tools tersedia) dan versi di app/build.gradle.kts
#   - log wrapper yang cocok versinya: RELEASE_EXIT + RILIS SELESAI/GAGAL/DITOLAK
#   - artefak hasil di dist/ (APK + .sha256 + catatan rilis)
#
# Pemakaian:
#   scripts/release-status.sh              # 5 log Gradle terbaru
#   scripts/release-status.sh --all        # semua log
#   scripts/release-status.sh -n 2         # jumlah log yang ditampilkan
#   scripts/release-status.sh <berkas.log> # log Gradle tertentu
# ============================================================================================
set -u -o pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

LIMIT=5
ALL=0
LOGS=()

while [ $# -gt 0 ]; do
    case "$1" in
        --all)   ALL=1; shift ;;
        -n)      LIMIT="${2:-5}"; shift 2 ;;
        -h|--help) sed -n '3,26p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
        -*)      echo "opsi tidak dikenal: $1 (gunakan --help)" >&2; exit 2 ;;
        *)       LOGS+=("$1"); shift ;;
    esac
done

if [ ${#LOGS[@]} -eq 0 ]; then
    while IFS= read -r f; do LOGS+=("$f"); done < <(ls -1t build/release-*.log 2>/dev/null)
fi

WLOGS=()
while IFS= read -r f; do WLOGS+=("$f"); done < <(ls -1t build-release*.log 2>/dev/null)

if [ ${#LOGS[@]} -eq 0 ] && [ ${#WLOGS[@]} -eq 0 ]; then
    echo "Tidak ada log build/release-*.log maupun build-release-*.log — belum pernah ada build rilis."
    exit 0
fi

TOTAL=${#LOGS[@]}
[ $ALL -eq 1 ] && LIMIT=$TOTAL

# ---------------------------------------------------------------- perkakas & versi di gradle
GRADLE_FILE="$ROOT/app/build.gradle.kts"
GR_NAME="$(grep -E '^[[:space:]]*versionName[[:space:]]*=' "$GRADLE_FILE" 2>/dev/null | head -1 | sed -E 's/.*"([^"]*)".*/\1/')"
GR_CODE="$(grep -E '^[[:space:]]*versionCode[[:space:]]*=' "$GRADLE_FILE" 2>/dev/null | head -1 | grep -oE '[0-9]+' | head -1)"

SDK_DIRS=()
[ -f "$ROOT/local.properties" ] && {
    d="$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" | head -1 | tr -d '\r')"
    # Jalur Windows (E:\dev\...) perlu diterjemahkan sebelum dipakai bash.
    [ -n "$d" ] && SDK_DIRS+=("$(printf '%s' "$d" | sed -E 's/\\\\/\//g; s/^([A-Za-z]):/\/\L\1/')")
}
for base in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$LOCALAPPDATA/Android/Sdk" "$HOME/AppData/Local/Android/Sdk" "${SDK_DIRS[@]:-}"; do
    [ -n "$base" ] && [ -d "$base/build-tools" ] || continue
    cand="$(ls -1 "$base/build-tools" 2>/dev/null | sort -V | tail -1)"
    if [ -n "$cand" ] && [ -x "$base/build-tools/$cand/aapt2.exe" -o -x "$base/build-tools/$cand/aapt2" ]; then
        BT="$base/build-tools/$cand"
        break
    fi
done
AAPT2=""
if [ -n "${BT:-}" ]; then
    [ -x "$BT/aapt2.exe" ] && AAPT2="$BT/aapt2.exe" || AAPT2="$BT/aapt2"
fi

APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
NOW=$(date +%s)

age() { # umur dalam bentuk ramah
    local d=$(( ($NOW - $1) / 60 ))
    [ $d -lt 1 ] && { echo "baru saja"; return; }
    [ $d -lt 60 ] && { echo "$d menit lalu"; return; }
    echo "$((d / 60)) jam $((d % 60)) menit lalu"
}

# Versi dari nama log Gradle: release-2.5.0.log / release-2.5.0b.log -> 2.5.0
rel_version() { basename "$1" | sed -E 's/^release-//; s/\.log$//; s/[^0-9.]+$//; s/\.$//'; }
# Versi dari nama log wrapper: build-release-2.5.0.log / build-release-2.5.0-run2.log -> 2.5.0
wrap_version() { basename "$1" | sed -E 's/^build-release-?//; s/\.log$//; s/-run[0-9]+$//; s/[^0-9.]+$//; s/\.$//'; }

# ------------------------------------------------------------------------------- log wrapper
wrapper_verdict() { # $1 = berkas wrapper
    if grep -aq 'RILIS SELESAI' "$1"; then echo "RILIS SELESAI"
    elif grep -aq 'FATAL:' "$1"; then echo "FATAL (pra-pemeriksaan gagal)"
    elif grep -aq 'GAGAL:' "$1"; then echo "GAGAL (build/verifikasi)"
    elif grep -aq 'DITOLAK:' "$1"; then echo "DITOLAK (tidak ada yang perlu diubah)"
    else echo "tanpa penanda akhir — mungkin masih berjalan atau terputus"
    fi
}

wrapper_exit() { grep -ao 'RELEASE_EXIT=[0-9]*' "$1" | tail -1 | cut -d= -f2; }  # kosong bila tidak ada
wrapper_exit_txt() { local e; e="$(wrapper_exit "$1")"; echo "${e:-tidak ada}"; }

wrapper_info() { # $1 = versi rilis
    local v="$1" f wv found=0 ec verdict restored
    for f in "${WLOGS[@]}"; do
        wv="$(wrap_version "$f")"
        [ "$wv" = "$v" ] || continue
        found=1
        verdict="$(wrapper_verdict "$f")"
        printf '  wrapper        : %s — %s, RELEASE_EXIT=%s\n' \
            "$(basename "$f")" "$verdict" "$(wrapper_exit_txt "$f")"
        restored="$(grep -ao 'versi dikembalikan ke [0-9.]* (kode [0-9]*)' "$f" | tail -1)"
        [ -n "$restored" ] && printf '  rollback versi : %s\n' "$restored"
    done
    [ $found -eq 0 ] && echo "  wrapper        : tidak ada build-release-*.log untuk versi $v"
    return 0
}

# ------------------------------------------------------------------------------------ dist/
dist_info() { # $1 = versi
    local v="$1" apk parts notes e
    apk="$(ls -1t dist/id.bmax.smdk-v"$v"-*.apk 2>/dev/null | head -1)"
    if [ -z "$apk" ]; then
        echo "  dist           : belum ada artefak untuk versi $v"
        return
    fi
    parts="$(basename "$apk")"
    [ -f "$apk.sha256" ] && parts="$parts + .sha256"
    notes="${apk%.apk}.release-notes.md"
    [ -f "$notes" ] && parts="$parts + .release-notes.md"
    e="$(stat -c %Y "$apk")"
    printf '  dist           : %s (%s byte, %s)\n' "$parts" "$(wc -c < "$apk" | tr -d ' ')" "$(date -d "@$e" '+%d %b %Y %H:%M')"
}

# ----------------------------------------------------------------------------------- APK
apk_info() {
    APK_STATE=missing
    if [ ! -f "$APK" ]; then
        echo "  APK            : belum ada ($APK tidak ditemukan)"
        return
    fi
    local e size quando status
    e="$(stat -c %Y "$APK")"
    size="$(wc -c < "$APK" | tr -d ' ')"
    quando="$(date -d "@$e" '+%d %b %Y %H:%M')"
    # APK dianggap hasil build ini bila ditulis di jendela sekitar akhir build:
    # paling lama 60 menit sebelum log selesai, paling lambat 5 menit sesudahnya.
    if [ "$e" -ge $((LOG_E - 3600)) ] && [ "$e" -le $((LOG_E + 300)) ]; then
        status="BARU (kemungkinan hasil build ini)"; APK_STATE=new
    elif [ "$e" -lt $((LOG_E - 3600)) ]; then
        status="LAMA (lebih tua dari log ini, selisih $(( (LOG_E - e) / 60 )) menit)"
    else
        status="LAMA (lebih baru dari build ini, ditulis $(( (e - LOG_E) / 60 )) menit sesudahnya)"
    fi
    echo "  APK            : app-release.apk, $size byte, $quando — $status"
    if [ -n "$AAPT2" ]; then
        local pkg name code
        pkg="$("$AAPT2" dump badging "$APK" 2>/dev/null | tr -d '\r' | grep -m1 '^package:')"
        name="$(printf '%s' "$pkg" | sed -E "s/.*versionName='([^']*)'.*/\1/")"
        code="$(printf '%s' "$pkg" | sed -E "s/.*versionCode='([^']*)'.*/\1/")"
        [ -n "$name" ] && echo "  versi APK      : $name (kode $code)"
        printf '%s' "$pkg" | grep -q 'application-debuggable' && echo "  PERINGATAN     : APK ditandai debuggable"
    else
        echo "  versi APK      : tidak dibaca (build-tools/aapt2 tidak ditemukan)"
    fi
}

i=0
for log in "${LOGS[@]}"; do
    i=$((i + 1))
    [ $i -gt $LIMIT ] && break

    echo "=============================================================="
    if [ ! -f "$log" ]; then echo "$log — TIDAK ADA"; continue; fi

    VER="$(rel_version "$log")"
    LOG_E="$(stat -c %Y "$log")"
    echo "$(basename "$log")  ($(wc -c < "$log" | tr -d ' ') byte, diubah $(age "$LOG_E"))"

    LAST_TASK="$(grep -aE '^> Task ' "$log" | tail -1 | tr -d '\r' | sed -E 's/^> Task //')"
    echo "  tahap terakhir : ${LAST_TASK:-(belum ada task tercatat)}"

    RELEASE_EXIT="$(grep -ao 'RELEASE_EXIT=[0-9]*' "$log" | tail -1 | cut -d= -f2)"
    GRADLE_EXIT="$(grep -ao 'GRADLE_EXIT=[0-9]*' "$log" | tail -1 | cut -d= -f2)"

    if grep -aq 'BUILD SUCCESSFUL' "$log"; then END="BUILD SUCCESSFUL"
    elif grep -aq 'BUILD FAILED' "$log"; then END="BUILD FAILED"
    elif [ -n "${GRADLE_EXIT:-}" ] || [ -n "${RELEASE_EXIT:-}" ]; then END="tanpa penanda BUILD ... (proses berhenti tidak normal)"
    else END="tidak ada penanda akhir — belum selesai atau menggantung"
    fi
    echo "  penanda akhir  : $END"
    echo "  GRADLE_EXIT    : ${GRADLE_EXIT:-tidak ada}"
    [ -n "${RELEASE_EXIT:-}" ] && echo "  RELEASE_EXIT   : $RELEASE_EXIT"

    apk_info
    [ -n "$VER" ] && wrapper_info "$VER"
    [ -n "$VER" ] && dist_info "$VER"

    # Kesimpulan singkat per log.
    case "$END" in
        "BUILD SUCCESSFUL")
            if [ "$APK_STATE" = new ]; then VERDICT="build selesai, APK di disk berasal dari build ini"
            else VERDICT="build selesai, tetapi APK di disk sekarang bukan dari build ini (sudah ditimpa build lain)"; fi ;;
        "BUILD FAILED")     VERDICT="build gagal — baca 40 baris terakhir log" ;;
        *)                  VERDICT="belum selesai; kalau APK belum berubah lama, curigai R8 menggantung" ;;
    esac
    echo "  kesimpulan     : $VERDICT"
done

[ $TOTAL -gt $LIMIT ] && echo "(menampilkan $LIMIT dari $TOTAL log Gradle; pakai --all untuk semuanya)"

# --------------------------------------------- wrapper tanpa log Gradle yang bisa dipasangkan
orphan=0
for f in "${WLOGS[@]}"; do
    wv="$(wrap_version "$f")"
    matched=0
    for log in "${LOGS[@]}"; do
        [ "$(rel_version "$log")" = "$wv" ] && { matched=1; break; }
    done
    [ $matched -eq 1 ] && continue
    if [ $orphan -eq 0 ]; then
        echo "=============================================================="
        echo "log wrapper tanpa log Gradle yang cocok:"
    fi
    orphan=$((orphan + 1))
    printf '  %s  (%s, diubah %s)\n' "$(basename "$f")" "$(wc -c < "$f" | tr -d ' ') byte" "$(age "$(stat -c %Y "$f")")"
    printf '    RELEASE_EXIT : %s\n' "$(wrapper_exit_txt "$f")"
    printf '    kesimpulan   : %s\n' "$(wrapper_verdict "$f")"
done

echo "versi di app/build.gradle.kts: ${GR_NAME:-?} (kode ${GR_CODE:-?})"
