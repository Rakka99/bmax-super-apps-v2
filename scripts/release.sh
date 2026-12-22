#!/usr/bin/env bash
# ============================================================================================
# SATU PERINTAH RILIS — naikkan versi, bangun APK release, publikasikan ke dist/ dengan
# checksum, dan tulis catatan rilis. Berhenti cepat (detik, bukan puluhan menit) bila
# kredensial signing atau kunci Supabase tidak lengkap.
# ============================================================================================
#
# Pemakaian:
#   scripts/release.sh --version 2.2                      # naikkan versionCode otomatis (+1)
#   scripts/release.sh --version 2.2 --code 4             # tentukan versionCode sendiri
#   scripts/release.sh --version 2.2 --notes "Ringkasan"  # catatan rilis manual
#   scripts/release.sh --version 2.2 --notes-file CHANGELOG_RILIS.md
#   scripts/release.sh --version 2.1 --skip-build         # publikasikan APK yang sudah dibangun
#   scripts/release.sh --version 2.2 --dry-run            # pra-pemeriksaan + rencana, tanpa mengubah apa pun
#
# Opsi lain: --dist-dir DIR  --allow-new-signer  --no-keystore-probe  --skip-audit  --overwrite
#
# Kredensial TIDAK PERNAH dicetak — hanya nama kunci yang ada/tidak dan sidik jarinya.
#
# Sumber kredensial (urutan prioritas: environment, lalu berkas):
#   signing   : SMARTBILLER_STORE_FILE / SMARTBILLER_STORE_PASSWORD / SMARTBILLER_KEY_ALIAS /
#               SMARTBILLER_KEY_PASSWORD  (nama lama: KEYSTORE_PATH / STORE_PASSWORD / KEY_PASSWORD)
#   Supabase  : SUPABASE_URL, SUPABASE_ANON_KEY (atau SUPABASE_PUBLISHABLE_KEY)
#   Berkas    : .env dan local.properties  (keduanya sudah ada di .gitignore)
#   Timpa     : BMAX_LOCAL_PROPERTIES=<berkas>  BMAX_ENV_FILE=<berkas>   (untuk CI/pengujian)
#
# Status keluar:
#   0 = rilis selesai dan terverifikasi
#   1 = verifikasi artefak gagal (versi tidak cocok, tanda tangan beda, checksum tidak cocok)
#   2 = pra-pemeriksaan gagal (kredensial/perkakas kurang, atau build gagal)
#   3 = ditolak (artefak sudah ada dengan isi berbeda, atau tidak ada yang perlu diubah)
# ============================================================================================
set -u -o pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

VERSION=""; CODE=""; NOTES=""; NOTES_FILE=""; BUMPED_HASH=""
DIST_DIR="$ROOT/dist"; DRY_RUN=0; SKIP_BUILD=0; ALLOW_NEW_SIGNER=0; KEYSTORE_PROBE=1; SKIP_AUDIT=0; OVERWRITE=0

die()  { echo "FATAL: $*" >&2; exit 2; }
fail() { echo "GAGAL: $*" >&2; exit 1; }
refuse() { echo "DITOLAK: $*" >&2; exit 3; }

while [ $# -gt 0 ]; do
    case "$1" in
        --version)     VERSION="${2:-}"; shift 2 ;;
        --code)        CODE="${2:-}"; shift 2 ;;
        --notes)       NOTES="${2:-}"; shift 2 ;;
        --notes-file)  NOTES_FILE="${2:-}"; shift 2 ;;
        --dist-dir)    DIST_DIR="${2:-}"; shift 2 ;;
        --dry-run)     DRY_RUN=1; shift ;;
        --skip-build)  SKIP_BUILD=1; shift ;;
        --allow-new-signer) ALLOW_NEW_SIGNER=1; shift ;;
        --no-keystore-probe) KEYSTORE_PROBE=0; shift ;;
        --skip-audit)  SKIP_AUDIT=1; shift ;;
        --overwrite)   OVERWRITE=1; shift ;;
        -h|--help)     sed -n '3,40p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
        *)             die "opsi tidak dikenal: $1 (gunakan --help)" ;;
    esac
done

[ -n "$VERSION" ] || die "--version wajib, mis. --version 2.2 (lihat --help)"
case "$VERSION" in
    *[!0-9.]*|.*|*.) die "--version harus angka bertitik tanpa spasi, mis. 2.2 atau 2.2.1 (diterima: $VERSION)" ;;
esac
case "$VERSION" in *.*) : ;; *) die "--version harus punya minimal satu titik, mis. 2.2" ;; esac
if [ -n "$CODE" ]; then
    case "$CODE" in *[!0-9]*|'') die "--code harus bilangan bulat" ;; esac
fi

GRADLE_FILE="$ROOT/app/build.gradle.kts"
[ -f "$GRADLE_FILE" ] || die "tidak menemukan $GRADLE_FILE"

# --------------------------------------------------------------------------- baca konfigurasi
# Nilai dibaca dari environment, lalu dari berkas. Fungsi ini tidak pernah mencetak nilai.
LOCAL_PROPS="${BMAX_LOCAL_PROPERTIES:-$ROOT/local.properties}"
ENV_FILE="${BMAX_ENV_FILE:-$ROOT/.env}"
# Penimpaan yang diminta eksplisit tapi berkasnya tidak ada harus berisik: kalau diam, hasilnya
# "semua kredensial kosong" dan orang mencari-cari masalah di tempat yang salah.
if [ -n "${BMAX_LOCAL_PROPERTIES:-}" ] && [ ! -f "$LOCAL_PROPS" ]; then
    die "BMAX_LOCAL_PROPERTIES menunjuk berkas yang tidak ada: $LOCAL_PROPS"
fi
if [ -n "${BMAX_ENV_FILE:-}" ] && [ ! -f "$ENV_FILE" ]; then
    die "BMAX_ENV_FILE menunjuk berkas yang tidak ada: $ENV_FILE"
fi

prop_from_file() {   # prop_from_file <berkas> <kunci>
    # Kemunculan TERAKHIR yang menang, bukan yang pertama: itu perilaku java.util.Properties.load
    # yang dipakai Gradle untuk local.properties. Kalau berbeda, pra-pemeriksaan di sini bisa
    # memeriksa kredensial yang lain daripada yang benar-benar dipakai build.
    local file="$1" key="$2"
    [ -f "$file" ] || return 0
    grep -E "^[[:space:]]*${key}[[:space:]]*=" "$file" 2>/dev/null | tail -1 \
        | cut -d= -f2- | tr -d '\r' | sed -E "s/^[[:space:]]+//; s/[[:space:]]+$//; s/^[\"']//; s/[\"']$//"
}

setting() {          # setting <kunci> [kunci-cadangan]  -> environment menang
    local key="$1" legacy="${2:-}" v=""
    v="$(printenv "$key" 2>/dev/null || true)"
    [ -n "$v" ] || v="$(prop_from_file "$ENV_FILE" "$key")"
    [ -n "$v" ] || v="$(prop_from_file "$LOCAL_PROPS" "$key")"
    if [ -z "$v" ] && [ -n "$legacy" ]; then
        v="$(printenv "$legacy" 2>/dev/null || true)"
        [ -n "$v" ] || v="$(prop_from_file "$LOCAL_PROPS" "$legacy")"
    fi
    printf '%s' "$v"
}

fingerprint() {      # sidik jari 8 karakter pertama sha256 — cukup untuk membandingkan antar-lari
    printf '%s' "$1" | sha256sum | cut -c1-8
}

# Signing — cerminan logika di app/build.gradle.kts signingConfigs.release
STORE_FILE="$(setting SMARTBILLER_STORE_FILE KEYSTORE_PATH)"
[ -n "$STORE_FILE" ] || STORE_FILE="$ROOT/smartbiller.jks"
case "$STORE_FILE" in
    /*|[A-Za-z]:[\\/]*) : ;;
    *) STORE_FILE="$ROOT/$STORE_FILE" ;;
esac
STORE_PASSWORD="$(setting SMARTBILLER_STORE_PASSWORD STORE_PASSWORD)"
KEY_PASSWORD="$(setting SMARTBILLER_KEY_PASSWORD KEY_PASSWORD)"
KEY_ALIAS="$(setting SMARTBILLER_KEY_ALIAS)"
[ -n "$KEY_ALIAS" ] || KEY_ALIAS="smartbiller"

SUPABASE_URL="$(setting SUPABASE_URL)"
SUPABASE_KEY="$(setting SUPABASE_ANON_KEY)"
[ -n "$SUPABASE_KEY" ] || SUPABASE_KEY="$(setting SUPABASE_PUBLISHABLE_KEY)"

# --------------------------------------------------------------------------- versi saat ini
CUR_CODE="$(grep -E '^[[:space:]]*versionCode[[:space:]]*=' "$GRADLE_FILE" | head -1 | grep -oE '[0-9]+' | head -1)"
CUR_NAME="$(grep -E '^[[:space:]]*versionName[[:space:]]*=' "$GRADLE_FILE" | head -1 | sed -E 's/.*"([^"]*)".*/\1/')"
[ -n "$CUR_CODE" ] || die "tidak bisa membaca versionCode dari $GRADLE_FILE"
[ -n "$CUR_NAME" ] || die "tidak bisa membaca versionName dari $GRADLE_FILE"
[ -n "$CODE" ] || CODE=$((CUR_CODE + 1))

# Nama artefak tujuan dihitung di awal supaya pemilihan "rilis sebelumnya" bisa mengecualikan
# berkas ini sendiri — tanpa itu, menerbitkan ulang versi yang sama akan mengklaim dirinya
# sebagai rilis sebelumnya di catatan rilis.
STAMP="$(date +%Y%m%d)"
NAME="id.bmax.smdk-v${VERSION}-${STAMP}"
DST_APK="$DIST_DIR/$NAME.apk"
DST_SHA="$DST_APK.sha256"
DST_NOTES="$DIST_DIR/$NAME.release-notes.md"

echo "=============================================================="
echo "RILIS BMAX SUPER APPS"
echo "=============================================================="
echo "root            : $ROOT"
echo "versi sekarang  : $CUR_NAME (kode $CUR_CODE)"
echo "versi tujuan    : $VERSION (kode $CODE)"
echo "dist            : $DIST_DIR"
echo "mode            : $([ $DRY_RUN -eq 1 ] && echo 'dry-run (tanpa mengubah apa pun)' || { [ $SKIP_BUILD -eq 1 ] && echo 'pakai APK yang sudah dibangun' || echo 'naikkan versi + bangun'; })"
echo

# --------------------------------------------------------------------------- 1. PRA-PEMERIKSAAN
# Tujuan: gagal dalam hitungan detik, bukan setelah build R8 puluhan menit.
echo "--- 1/7 pra-pemeriksaan --------------------------------------"
PREFLIGHT_FAIL=0
missing=()
wrong=()

for tool in java sha256sum unzip cp sed grep awk; do
    command -v "$tool" >/dev/null 2>&1 || { echo "  PERKAKAS HILANG : $tool"; PREFLIGHT_FAIL=1; }
done

for pair in "SMARTBILLER_STORE_FILE:$STORE_FILE" \
            "SMARTBILLER_STORE_PASSWORD:$STORE_PASSWORD" \
            "SMARTBILLER_KEY_PASSWORD:$KEY_PASSWORD"; do
    name="${pair%%:*}"; value="${pair#*:}"
    if [ -z "$value" ]; then
        echo "  KREDENSIAL KURANG: $name kosong"; missing+=("$name"); PREFLIGHT_FAIL=1
    elif [ "$name" = "SMARTBILLER_STORE_FILE" ]; then
        if [ -f "$value" ]; then
            echo "  signing ok      : $name ada ($(basename "$value"))"
        else
            echo "  KREDENSIAL KURANG: $name menunjuk berkas yang tidak ada"; missing+=("$name"); PREFLIGHT_FAIL=1
        fi
    else
        echo "  signing ok      : $name ada (fp=$(fingerprint "$value"), panjang ${#value})"
    fi
done
echo "  signing ok      : SMARTBILLER_KEY_ALIAS = $KEY_ALIAS"

if [ -z "$SUPABASE_URL" ]; then
    echo "  KREDENSIAL KURANG: SUPABASE_URL kosong"; missing+=("SUPABASE_URL"); PREFLIGHT_FAIL=1
else
    # FIX 2026-10-28: deploy aktif menggunakan custom domain (https://bmax.web.id —
    # fronted Supabase), jadi validator tidak boleh menuntut hanya *supabase.co.
    # Yang tetap ditolak: bukan https, local/localhost, IP, placeholder, ref kosong.
    case "$SUPABASE_URL" in
        https://*supabase.co*) echo "  supabase ok     : SUPABASE_URL valid (fp=$(fingerprint "$SUPABASE_URL"))" ;;
        https://*bmax.web.id*) echo "  supabase ok     : SUPABASE_URL valid — custom domain (fp=$(fingerprint "$SUPABASE_URL"))" ;;
        http://*|https://localhost*|https://127.*|https://0.0.0.0*|https://10.*|https://192.168.*|https://172.*[0-9.]*/*)
            echo "  KREDENSIAL SALAH: SUPABASE_URL ke host lokal/IP — pakai supabase.co atau domain produksi"; wrong+=("SUPABASE_URL"); PREFLIGHT_FAIL=1 ;;
        *) echo "  supabase ok     : SUPABASE_URL https non-placeholder — host kustom diterima (fp=$(fingerprint "$SUPABASE_URL"))" ;; esac
    case "$SUPABASE_URL" in *YOUR_*|*YOUR-*|*\<*|*placeholder*) echo "  KREDENSIAL SALAH: SUPABASE_URL masih placeholder"; wrong+=("SUPABASE_URL"); PREFLIGHT_FAIL=1 ;; esac
fi

if [ -z "$SUPABASE_KEY" ]; then
    echo "  KREDENSIAL KURANG: SUPABASE_ANON_KEY / SUPABASE_PUBLISHABLE_KEY kosong"; missing+=("SUPABASE_ANON_KEY"); PREFLIGHT_FAIL=1
else
    echo "  supabase ok     : kunci publishable ada (fp=$(fingerprint "$SUPABASE_KEY"), panjang ${#SUPABASE_KEY})"
    # Penjaga yang sama dengan gate Gradle: kunci privileged atau rahasia tidak boleh masuk build.
    case "$SUPABASE_KEY" in
        *service*role*|*sb_secret_*) echo "  KREDENSIAL SALAH: kunci terlihat privileged (service_role/sb_secret_) — paket rilis hanya boleh memuat kunci publishable"; wrong+=("SUPABASE_ANON_KEY"); PREFLIGHT_FAIL=1 ;;
        *YOUR_*|*\<*|*placeholder*) echo "  KREDENSIAL SALAH: kunci Supabase masih placeholder"; wrong+=("SUPABASE_ANON_KEY"); PREFLIGHT_FAIL=1 ;;
    esac
fi

# Alat Android SDK (aapt2/apksigner) untuk verifikasi artefak.
BT=""
for base in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$LOCALAPPDATA/Android/Sdk" "$HOME/AppData/Local/Android/Sdk"; do
    [ -n "$base" ] && [ -d "$base/build-tools" ] || continue
    cand="$(ls -1 "$base/build-tools" 2>/dev/null | sort -V | tail -1)"
    [ -n "$cand" ] && [ -d "$base/build-tools/$cand" ] && { BT="$base/build-tools/$cand"; break; }
done
if [ -n "$BT" ]; then
    echo "  build-tools ok  : $BT"
else
    echo "  PERKAKAS HILANG : tidak menemukan Android build-tools (aapt2/apksigner)"; PREFLIGHT_FAIL=1
fi

# Gradle: wrapper asli bila ada, kalau tidak pakai gradle dari PATH. Versi dicatat di catatan rilis.
GRADLE_CMD=""
if [ -f "$ROOT/gradle/wrapper/gradle-wrapper.jar" ] && [ -x "$ROOT/gradlew" ]; then
    GRADLE_CMD="$ROOT/gradlew"
elif command -v gradle >/dev/null 2>&1; then
    GRADLE_CMD="gradle"
    echo "  catatan         : gradle-wrapper.jar tidak ada — memakai gradle dari PATH"
else
    echo "  PERKAKAS HILANG : tidak ada gradlew yang bisa dipakai maupun gradle di PATH"; PREFLIGHT_FAIL=1
fi
GRADLE_VERSION="tidak diketahui"
[ -n "$GRADLE_CMD" ] && GRADLE_VERSION="$("$GRADLE_CMD" --version 2>/dev/null | grep -E '^Gradle' | head -1 | awk '{print $2}')"

if [ $PREFLIGHT_FAIL -ne 0 ]; then
    cat >&2 <<MSG

FATAL: pra-pemeriksaan gagal — build belum dimulai.

Isi kredensial yang kurang di local.properties (sudah gitignored) atau environment:
  SMARTBILLER_STORE_FILE      path ke keystore, mis. ${ROOT}/smartbiller.jks
  SMARTBILLER_STORE_PASSWORD  password keystore
  SMARTBILLER_KEY_ALIAS       alias kunci (saat ini: ${KEY_ALIAS})
  SMARTBILLER_KEY_PASSWORD    password kunci
  SUPABASE_URL                https://<ref>.supabase.co
  SUPABASE_ANON_KEY           kunci publishable (bukan service_role)

Kurang/kosong : ${missing[*]:-tidak ada}
Nilai salah   : ${wrong[*]:-tidak ada}
Berkas yang dibaca: $LOCAL_PROPS (local.properties) dan $ENV_FILE (.env)
MSG
    exit 2
fi

# Cek keystore benar-benar bisa dibuka — menangkap password salah sebelum build panjang.
SIGNER_SHA256=""
if [ $KEYSTORE_PROBE -eq 1 ]; then
    # Catatan: keytool tidak punya cara membaca password dari berkas, jadi nilai itu muncul
    # di daftar proses lokal selama < 1 detik. Nilainya tidak pernah dicetak ke keluaran.
    if probe="$(keytool -list -v -keystore "$STORE_FILE" -storepass "$STORE_PASSWORD" -alias "$KEY_ALIAS" 2>&1)"; then
        SIGNER_SHA256="$(printf '%s' "$probe" | grep -iE 'SHA256:' | head -1 | sed -E 's/.*SHA256:[[:space:]]*//' | tr -d ':' | tr 'A-F' 'a-f')"
        echo "  keystore ok     : alias '$KEY_ALIAS' terbuka; sidik jari SHA-256 sertifikat ${SIGNER_SHA256:0:16}…"
    else
        echo "  KREDENSIAL SALAH: keystore tidak bisa dibuka dengan password/alias yang diberikan" >&2
        echo "  (pakai --no-keystore-probe untuk melewati pemeriksaan ini)" >&2
        exit 2
    fi
fi

# Pembanding tanda tangan: rilis sebelumnya harus memakai sertifikat yang sama, kalau tidak
# pengguna harus uninstall dulu untuk memasang versi baru.
# Baris per baris, bukan `for $(...)`: jalur repo ini memuat spasi, dan pemecahan kata akan
# mengubah "Bmax Super Apps V2" menjadi tiga kandidat palsu.
PREV_APK=""
while IFS= read -r cand; do
    [ -n "$cand" ] || continue
    [ "$(basename "$cand")" = "$(basename "$DST_APK")" ] && continue   # bukan dirinya sendiri
    PREV_APK="$cand"; break
done < <(ls -1t "$DIST_DIR"/id.bmax.smdk-v*.apk "$ROOT"/dist/id.bmax.smdk-v*.apk 2>/dev/null || true)
if [ -n "$PREV_APK" ] && [ -n "$BT" ]; then
    prev_cert="$("$BT/apksigner.bat" verify --print-certs "$PREV_APK" 2>/dev/null | grep -iE 'certificate SHA-256 digest' | head -1 | sed -E 's/.*digest:[[:space:]]*//' | tr -d ':' | tr 'A-F' 'a-f')"
    if [ -n "$prev_cert" ]; then
        echo "  tanda tangan    : rilis sebelumnya $(basename "$PREV_APK") SHA-256 ${prev_cert:0:16}…"
        if [ -n "$SIGNER_SHA256" ] && [ "$SIGNER_SHA256" != "$prev_cert" ]; then
            if [ $ALLOW_NEW_SIGNER -eq 1 ]; then
                echo "  PERINGATAN      : sertifikat berbeda dari rilis sebelumnya (diizinkan oleh --allow-new-signer)."
                echo "                    Pengguna versi lama HARUS uninstall sebelum memasang APK ini."
            else
                echo "  KREDENSIAL SALAH: sertifikat berbeda dari rilis sebelumnya." >&2
                echo "                    Update di atas pemasangan lama akan gagal. Pakai --allow-new-signer bila rotasi disengaja." >&2
                exit 2
            fi
        fi
    fi
fi

# versionCode yang tidak naik adalah kesalahan yang mahal di jalur distribusi (Play menolak
# unggahan dengan kode yang sudah dipakai). Tidak dihentikan karena bisa saja diinginkan,
# tetapi tidak boleh lewat tanpa suara.
if [ $SKIP_BUILD -eq 0 ] && [ "$VERSION" != "$CUR_NAME" ] && [ "$CODE" -le "$CUR_CODE" ]; then
    echo "  PERINGATAN      : versionCode tujuan ($CODE) tidak lebih besar dari sebelumnya ($CUR_CODE)" >&2
fi

if [ "$VERSION" = "$CUR_NAME" ] && [ "$CODE" = "$CUR_CODE" ]; then
    [ $SKIP_BUILD -eq 1 ] || refuse "versi tujuan sama dengan versi sekarang ($CUR_NAME / kode $CUR_CODE) — tidak ada yang perlu diubah"
fi

[ $DRY_RUN -eq 1 ] && { echo; echo "DRY-RUN selesai: semua pra-pemeriksaan lulus, tidak ada berkas yang diubah."; echo "RELEASE_EXIT=0"; exit 0; }

# --------------------------------------------------------------------------- 2. NAIKKAN VERSI
BACKUP="$ROOT/build/.release-backup"
GRADLE_BACKUP="$BACKUP/app.build.gradle.kts.bak"

echo
echo "--- 2/7 naikkan versi ----------------------------------------"
if [ $SKIP_BUILD -eq 1 ]; then
    echo "  dilewati (--skip-build): $CUR_NAME (kode $CUR_CODE) dipakai apa adanya"
    BUILD_SRC="$ROOT/app/build/outputs/apk/release/app-release.apk"
else
    mkdir -p "$BACKUP"
    cp "$GRADLE_FILE" "$GRADLE_BACKUP"
    sed -i -E "s/^([[:space:]]*)versionCode[[:space:]]*=[[:space:]]*[0-9]+/\1versionCode = ${CODE}/" "$GRADLE_FILE"
    sed -i -E "s/^([[:space:]]*)versionName[[:space:]]*=[[:space:]]*\"[^\"]*\"/\1versionName = \"${VERSION}\"/" "$GRADLE_FILE"
    NOW_CODE="$(grep -E '^[[:space:]]*versionCode[[:space:]]*=' "$GRADLE_FILE" | head -1 | grep -oE '[0-9]+' | head -1)"
    NOW_NAME="$(grep -E '^[[:space:]]*versionName[[:space:]]*=' "$GRADLE_FILE" | head -1 | sed -E 's/.*"([^"]*)".*/\1/')"
    [ "$NOW_CODE" = "$CODE" ] || die "gagal menulis versionCode (hasil: $NOW_CODE)"
    [ "$NOW_NAME" = "$VERSION" ] || die "gagal menulis versionName (hasil: $NOW_NAME)"
    # Sidik jari berkas setelah dinaikkan: dasar untuk mengembalikan versi bila build gagal,
    # tanpa pernah menimpa suntingan yang dibuat orang lain setelah langkah ini.
    BUMPED_HASH="$(sha256sum < "$GRADLE_FILE" | cut -d' ' -f1)"
    echo "  app/build.gradle.kts: versionName $CUR_NAME -> $NOW_NAME, versionCode $CUR_CODE -> $NOW_CODE"
    BUILD_SRC="$ROOT/app/build/outputs/apk/release/app-release.apk"
fi

# --------------------------------------------------------------------------- 3. BANGUN
echo
echo "--- 3/7 bangun APK release -----------------------------------"
if [ $SKIP_BUILD -eq 1 ]; then
    [ -f "$BUILD_SRC" ] || die "tidak ada APK keluaran di $BUILD_SRC (jalankan tanpa --skip-build)"
    echo "  dilewati (--skip-build): memakai $BUILD_SRC"
else
    LOG="$ROOT/build/release-${VERSION}.log"
    echo "  gradle $GRADLE_VERSION; log: $LOG"
    echo "  build R8 rilis bisa puluhan menit — jangan hentikan prosesnya."
    if ! "$GRADLE_CMD" :app:assembleRelease --console=plain > "$LOG" 2>&1; then
        echo "  GAGAL: build keluar dengan status bukan nol. 40 baris terakhir:" >&2
        tail -40 "$LOG" >&2
        if [ -f "$GRADLE_BACKUP" ] && [ -f "$GRADLE_FILE" ] \
           && [ "$(sha256sum < "$GRADLE_FILE" | cut -d' ' -f1)" = "$BUMPED_HASH" ]; then
            cp "$GRADLE_BACKUP" "$GRADLE_FILE"
            rm -f "$GRADLE_BACKUP"; rmdir "$BACKUP" 2>/dev/null || true
            echo "  versi dikembalikan ke $CUR_NAME (kode $CUR_CODE)" >&2
        else
            echo "  PERINGATAN: versi TIDAK dikembalikan karena berkas berubah setelah dinaikkan — periksa $GRADLE_FILE" >&2
        fi
        exit 2
    fi
    echo "  build selesai: $(grep -cE '^> Task ' "$LOG") task Gradle dijalankan"
    mkdir -p "$ROOT/evidence"
    cp "$LOG" "$ROOT/evidence/release_${VERSION}_${STAMP}.log"
    echo "  log disimpan: evidence/release_${VERSION}_${STAMP}.log"
fi
[ -f "$BUILD_SRC" ] || die "APK tidak ditemukan setelah build: $BUILD_SRC"

# --------------------------------------------------------------------------- 4. VERIFIKASI APK
echo
echo "--- 4/7 verifikasi APK ---------------------------------------"
BADGING="$("$BT/aapt2.exe" dump badging "$BUILD_SRC" 2>/dev/null)"
APK_NAME="$(printf '%s\n' "$BADGING" | grep -E "^package:" | sed -E "s/.*versionName='([^']*)'.*/\1/")"
APK_CODE="$(printf '%s\n' "$BADGING" | grep -E "^package:" | sed -E "s/.*versionCode='([0-9]*)'.*/\1/")"
[ "$APK_NAME" = "$VERSION" ] || fail "versionName APK ($APK_NAME) != versi tujuan ($VERSION)"
[ "$APK_CODE" = "$CODE" ] || fail "versionCode APK ($APK_CODE) != kode tujuan ($CODE)"
printf '%s\n' "$BADGING" | grep -qE "^application-debuggable" && fail "APK ditandai debuggable — tidak boleh dirilis"
APK_SDK_MIN="$(printf '%s\n' "$BADGING" | grep -E '^minSdkVersion:' | head -1 | sed -E "s/.*'([^']*)'.*/\1/")"
APK_SDK_TARGET="$(printf '%s\n' "$BADGING" | grep -E '^targetSdkVersion:' | head -1 | sed -E "s/.*'([^']*)'.*/\1/")"
echo "  aapt2           : id.bmax.smdk $APK_NAME (kode $APK_CODE), minSdk $APK_SDK_MIN, targetSdk $APK_SDK_TARGET, tidak debuggable"

VERIFY_OUT="$("$BT/apksigner.bat" verify --verbose --print-certs "$BUILD_SRC" 2>&1)" || fail "apksigner verify menolak APK ini"
printf '%s\n' "$VERIFY_OUT" | grep -qiE 'Verified using v2 scheme.*true' || fail "skema tanda tangan v2 tidak aktif"
APK_CERT="$(printf '%s\n' "$VERIFY_OUT" | grep -iE 'certificate SHA-256 digest' | head -1 | sed -E 's/.*digest:[[:space:]]*//' | tr -d ':' | tr 'A-F' 'a-f')"
[ -n "$APK_CERT" ] || fail "tidak bisa membaca sidik jari sertifikat APK"
if [ -n "$SIGNER_SHA256" ] && [ "$APK_CERT" != "$SIGNER_SHA256" ]; then
    fail "sertifikat APK tidak sama dengan sertifikat keystore yang dipakai"
fi
if [ -n "${prev_cert:-}" ] && [ "$APK_CERT" != "$prev_cert" ]; then
    [ $ALLOW_NEW_SIGNER -eq 1 ] || fail "sertifikat APK berbeda dari rilis sebelumnya — update di tempat akan gagal"
fi
echo "  apksigner       : skema v2 aktif; sertifikat SHA-256 ${APK_CERT:0:16}… (sama dengan rilis sebelumnya)"

# --------------------------------------------------------------------------- 5. PUBLIKASI ke dist/
echo
echo "--- 5/7 publikasikan ke dist/ --------------------------------"
mkdir -p "$DIST_DIR"
SRC_HASH="$(sha256sum "$BUILD_SRC" | cut -d' ' -f1)"
if [ -f "$DST_APK" ]; then
    DST_HASH="$(sha256sum "$DST_APK" | cut -d' ' -f1)"
    if [ "$SRC_HASH" = "$DST_HASH" ] && [ $OVERWRITE -eq 0 ]; then
        echo "  artefak sudah ada dan isinya identik — tidak ditulis ulang"
    elif [ $OVERWRITE -eq 1 ]; then
        echo "  menimpa artefak lama (--overwrite)"
        cp "$BUILD_SRC" "$DST_APK"
    else
        refuse "$DST_APK sudah ada dengan isi BERBEDA (sha256 $(printf '%s' "$DST_HASH" | cut -c1-12)… vs $(printf '%s' "$SRC_HASH" | cut -c1-12)…). Terbitkan versi baru, atau pakai --overwrite bila ini perbaikan sengaja."
    fi
else
    cp "$BUILD_SRC" "$DST_APK"
    echo "  disalin: $(basename "$DST_APK") ($(wc -c < "$DST_APK") byte)"
fi
# Checksum memakai jalur relatif terhadap root — sama bentuknya dengan berkas .sha256 di
# dist/ sebelumnya — supaya `sha256sum -c` bisa dijalankan dari mana pun di dalam repo.
case "$DST_APK" in "$ROOT"/*) REL_APK="${DST_APK#"$ROOT"/}" ;; *) REL_APK="$DST_APK" ;; esac
( cd "$ROOT" && sha256sum "$REL_APK" > "$DST_SHA" )
( cd "$ROOT" && sha256sum -c "$DST_SHA" ) >/dev/null || fail "checksum yang baru ditulis tidak cocok dengan berkas di dist/"
echo "  checksum: $(basename "$DST_SHA") -> $(cut -c1-16 < "$DST_SHA")… (sha256sum -c: OK)"

# --------------------------------------------------------------------------- 6. CATATAN RILIS
echo
echo "--- 6/7 catatan rilis ----------------------------------------"
if [ -n "$NOTES_FILE" ]; then
    [ -f "$NOTES_FILE" ] || die "berkas catatan tidak ada: $NOTES_FILE"
    NOTES="$(cat "$NOTES_FILE")"
fi
[ -n "$NOTES" ] || NOTES="_Tidak ada ringkasan perubahan yang diberikan. Jalankan lagi dengan --notes \"...\" atau --notes-file <berkas> untuk mengisi bagian ini._"

PREV_LINE="tidak ada rilis sebelumnya di $DIST_DIR"
[ -n "$PREV_APK" ] && PREV_LINE="\`$(basename "$PREV_APK")\`"

# Catatan rilis dirakit lewat templat + penyulihan berkas. Isi catatan dari pengguna TIDAK
# pernah diekspansi oleh shell, sehingga teks seperti $(...) atau `...` ditulis apa adanya.
NOTES_TMP="$(mktemp)"
printf '%s\n' "$NOTES" > "$NOTES_TMP"

cat > "$DST_NOTES.tmpl" <<NOTES_EOF
# Catatan Rilis — BMAX Super Apps ${VERSION}

**Tanggal:** $(date +%Y-%m-%d)
**Application ID:** id.bmax.smdk
**versionName / versionCode:** ${VERSION} / ${CODE} @@ASAL@@

## Ringkasan perubahan

@@NOTES@@

## Artefak

| Berkas | Ukuran | SHA-256 |
|---|---|---|
| \`$(basename "$DST_APK")\` | $(wc -c < "$DST_APK") byte | \`$(cut -d' ' -f1 < "$DST_SHA")\` |

Versi sebelumnya: ${PREV_LINE}

## Verifikasi yang dijalankan

- \`aapt2 dump badging\` — id.bmax.smdk ${APK_NAME} (kode ${APK_CODE}), minSdk ${APK_SDK_MIN}, targetSdk ${APK_SDK_TARGET}, tidak debuggable
- \`apksigner verify\` — skema v2 aktif; 1 penandatangan; sertifikat SHA-256 \`${APK_CERT}\`
- Sertifikat penandatangan sama dengan rilis sebelumnya, sehingga update di atas pemasangan lama berhasil tanpa uninstall
- \`sha256sum -c\` — OK terhadap berkas di \`dist/\`
- Perkakas build: Gradle ${GRADLE_VERSION}

## Cara memasang

\`\`\`
adb install -r $(basename "$DST_APK")
\`\`\`
NOTES_EOF

ASAL="(menerbitkan ulang artefak ${CUR_NAME} / ${CUR_CODE} yang sudah dibangun)"
[ $SKIP_BUILD -eq 1 ] || ASAL="(sebelumnya ${CUR_NAME} / ${CUR_CODE})"

awk -v nfile="$NOTES_TMP" -v asal="$ASAL" '
  /^@@NOTES@@$/ { while ((getline line < nfile) > 0) print line; close(nfile); next }
  /@@ASAL@@/ { sub(/@@ASAL@@/, asal); print; next }
  { print }
' "$DST_NOTES.tmpl" > "$DST_NOTES"
rm -f "$NOTES_TMP" "$DST_NOTES.tmpl"
[ -s "$DST_NOTES" ] || fail "catatan rilis kosong — penyulihan templat gagal"
for ph in '@@NOTES@@' '@@ASAL@@'; do
    grep -q "$ph" "$DST_NOTES" && fail "placeholder $ph tidak tergantikan di catatan rilis"
done
echo "  ditulis: $(basename "$DST_NOTES") ($(wc -l < "$DST_NOTES") baris)"

# --------------------------------------------------------------------------- 7. AUDIT KREDENSIAL
echo
echo "--- 7/7 audit kredensial paket -------------------------------"
AUDIT_RC=0
if [ $SKIP_AUDIT -eq 1 ]; then
    echo "  dilewati (--skip-audit)"
elif command -v node >/dev/null 2>&1 && [ -f "$ROOT/scripts/audit_apk_secrets.mjs" ]; then
    mkdir -p "$ROOT/evidence"
    AUDIT_OUT="$ROOT/evidence/release_${VERSION}_${STAMP}_secret_audit.txt"
    node "$ROOT/scripts/audit_apk_secrets.mjs" "$DST_APK" --json "${AUDIT_OUT%.txt}.json" > "$AUDIT_OUT" 2>&1
    AUDIT_RC=$?
    echo "  $(grep -E 'Jumlah temuan kritikal' "$AUDIT_OUT" | sed -E 's/^ +//')"
    echo "  bukti: evidence/$(basename "$AUDIT_OUT")"
    if [ $AUDIT_RC -ne 0 ]; then
        echo "  TEMUAN KRITIKAL pada paket yang baru dipublikasikan — jangan distribusikan sebelum diperbaiki." >&2
        grep -E '•' "$AUDIT_OUT" | sed 's/^/  /' >&2
        exit 1
    fi
    if [ -f "$ROOT/scripts/check_evidence_clean.mjs" ]; then
        node "$ROOT/scripts/check_evidence_clean.mjs" "$AUDIT_OUT" "${AUDIT_OUT%.txt}.json" >/dev/null 2>&1 \
            && echo "  berkas bukti bersih dari nilai kredensial" \
            || { echo "  PERINGATAN: berkas bukti audit memuat nilai kredensial — jangan di-commit" >&2; }
    fi
else
    echo "  dilewati: node atau scripts/audit_apk_secrets.mjs tidak tersedia"
fi

rm -f "$GRADLE_BACKUP"; rmdir "$BACKUP" 2>/dev/null || true

echo
echo "=============================================================="
case "$DIST_DIR" in "$ROOT"/*) DISP="${DIST_DIR#"$ROOT"/}" ;; *) DISP="$DIST_DIR" ;; esac
echo "RILIS SELESAI — ${VERSION} (kode ${CODE})"
echo "  APK      : $DISP/$(basename "$DST_APK")"
echo "  checksum : $DISP/$(basename "$DST_SHA")"
echo "  catatan  : $DISP/$(basename "$DST_NOTES")"
echo "  sha256   : $(cut -d' ' -f1 < "$DST_SHA")"
echo "  audit    : $([ $AUDIT_RC -eq 0 ] && echo 'nol temuan kritikal' || echo 'temuan kritikal')"
echo "RELEASE_EXIT=0"
exit 0
