#!/usr/bin/env bash
# ============================================================================================
# Terapkan phase_68 (PENCARIAN PELANGGAN GLOBAL / RPC `search_global_customers`) ke proyek
# Supabase yang melayani aplikasi, lalu buktikan fungsinya ADA di database (bukan hanya
# "tidak ada error") dan minta PostgREST memuat ulang cache skema.
#
# KEBUTUHAN KREDENSIAL — pilih SALAH SATU. Jangan tempel di chat: taruh di berkas `.env`
# (sudah masuk .gitignore) atau ekspor sebagai variabel lingkungan.
#
#   1) Koneksi database langsung (butuh psql) — paling akurat untuk berkas migrasi:
#        SUPABASE_DB_URL=postgresql://postgres.<ref>:<password>@<host>:5432/postgres
#   2) Token akses pribadi Supabase (tanpa psql):
#        SUPABASE_ACCESS_TOKEN=sbp_...        # Dashboard -> Account -> Access Tokens
#
# Pemakaian:
#   scripts/apply_phase_68.sh apply     # terapkan phase_68 (idempotent) + cek objek + reload cache
#   scripts/apply_phase_68.sh check     # hanya cek objek (read-only)
#
# Catatan: fungsi ini SECURITY DEFINER dan sengaja TIDAK membatasi baris ke biller pemanggil —
# itulah esensinya (biller boleh menemukan IDPEL/nama/RBM/gardu/tiang pelanggan biller lain).
# Hak eksekusi hanya untuk `authenticated`; `anon` dicabut oleh migrasi.
#
# Skrip TIDAK PERNAH mencetak nilai kredensial. Status keluar diteruskan apa adanya.
# ============================================================================================
set -u -o pipefail

PROJECT_REF="${SUPABASE_PROJECT_REF:-pcvzfthpbytrydsvrhtg}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODE="${1:-apply}"

PHASE68="$ROOT/supabase/migrations/phase_68_global_customer_search.sql"
[ -f "$PHASE68" ] || { echo "FATAL: berkas tidak ditemukan: $PHASE68" >&2; exit 2; }

# ---------------------------------------------------------------------------- kredensial
# Ambil dari environment; bila kosong, baca dari .env tanpa mencetak nilainya.
if [ -z "${SUPABASE_ACCESS_TOKEN:-}" ] && [ -f "$ROOT/.env" ]; then
    SUPABASE_ACCESS_TOKEN="$(grep -E '^SUPABASE_ACCESS_TOKEN=' "$ROOT/.env" | head -1 | cut -d= -f2- | tr -d '\r' | sed -E 's/^["'"'"']|["'"'"']$//g')"
fi
if [ -z "${SUPABASE_DB_URL:-}" ] && [ -f "$ROOT/.env" ]; then
    SUPABASE_DB_URL="$(grep -E '^SUPABASE_DB_URL=' "$ROOT/.env" | head -1 | cut -d= -f2- | tr -d '\r' | sed -E 's/^["'"'"']|["'"'"']$//g')"
fi

if [ -n "${SUPABASE_DB_URL:-}" ]; then
    TRANSPORT=psql          # koneksi langsung lebih akurat; diutamakan
elif [ -n "${SUPABASE_ACCESS_TOKEN:-}" ]; then
    TRANSPORT=api
else
    cat >&2 <<'MSG'
FATAL: tidak ada kredensial server-side.

Yang tersedia di workspace hanya publishable/anon key, dan kunci itu TIDAK bisa menjalankan
DDL maupun memanggil fungsi yang belum ada. Tambahkan salah satu baris berikut ke .env
(sudah gitignored), lalu jalankan ulang:

  SUPABASE_DB_URL=postgresql://postgres.<ref>:<password>@<host>:5432/postgres
  SUPABASE_ACCESS_TOKEN=sbp_...        # Dashboard -> Account -> Access Tokens

Alternatif tanpa kredensial di workspace: jalankan isi berkas migrasi lewat Supabase
Dashboard -> SQL Editor (lihat PANDUAN_SQL_PHASE_68.md).
MSG
    exit 2
fi

echo "transport : $TRANSPORT"
echo "project   : $PROJECT_REF"
echo "mode      : $MODE"

# ---------------------------------------------------------------------------- transport
# api_run <berkas-sql> <read_only:true|false>
api_run () {
    local file="$1" ro="$2" payload http rc body
    payload="$(mktemp)"
    if ! node -e '
        const fs = require("fs");
        const [file, ro] = process.argv.slice(1);
        process.stdout.write(JSON.stringify({ query: fs.readFileSync(file, "utf8"), read_only: ro === "true" }));
    ' "$file" "$ro" > "$payload"; then
        rm -f "$payload"; echo "FATAL: gagal menyusun payload JSON" >&2; return 2
    fi

    http="$(curl -sS -m 240 -o "${payload}.out" -w '%{http_code}' \
        -X POST "https://api.supabase.com/v1/projects/${PROJECT_REF}/database/query" \
        -H "Authorization: Bearer ${SUPABASE_ACCESS_TOKEN}" \
        -H "Content-Type: application/json" \
        --data-binary "@${payload}")"
    rc=$?
    body="$(cat "${payload}.out" 2>/dev/null)"
    rm -f "$payload" "${payload}.out"

    if [ $rc -ne 0 ]; then echo "FATAL: panggilan Management API gagal (curl rc=$rc)" >&2; return $rc; fi
    if [ "$http" != "201" ] && [ "$http" != "200" ]; then
        echo "FATAL: Management API HTTP $http" >&2
        printf '%s\n' "$body" | head -c 1500 >&2; echo >&2
        return 1
    fi
    printf '%s\n' "$body"
}

# psql_run <berkas-sql>
psql_run () {
    local file="$1"
    if command -v psql >/dev/null 2>&1; then
        psql "$SUPABASE_DB_URL" -v ON_ERROR_STOP=1 --single-transaction -f "$file"
        return $?
    fi
    if command -v wsl.exe >/dev/null 2>&1; then
        local wpath
        # cygpath -m (garis miring maju) lebih aman daripada -w: backslash bisa hilang saat
        # argumen menyeberang ke WSL.
        wpath="$(MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*' wsl.exe -d Ubuntu -u root -- \
                 wslpath -a "$(cygpath -m "$file" 2>/dev/null || printf '%s' "$file")" | tr -d '\r')" \
            || { echo "FATAL: gagal menerjemahkan jalur ke WSL" >&2; return 2; }
        # URL diteruskan lewat WSLENV supaya tidak muncul di baris perintah.
        # Keluaran wsl.exe ditangkap lebih dulu (pipe), BUKAN diwariskan langsung ke fd skrip:
        # saat stdout berupa berkas, wsl.exe memotong berkas itu sehingga log bagian awal
        # hilang. Menangkapnya lewat pipe menghilangkan cacat itu.
        local out rc
        out="$(WSLENV="${WSLENV:+$WSLENV:}SUPABASE_DB_URL" \
               MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*' \
               wsl.exe -d Ubuntu -u root -- bash -lc \
                 "psql \"\$SUPABASE_DB_URL\" -v ON_ERROR_STOP=1 --single-transaction -f \"$wpath\"" 2>&1)"
        rc=$?
        printf '%s\n' "$out"
        return $rc
    fi
    echo "FATAL: psql tidak tersedia dan WSL tidak ditemukan" >&2
    return 2
}

run_sql_file () {
    local label="$1" file="$2" ro="${3:-false}" out
    echo ""
    echo "=== $label ($(basename "$file")) ==="
    if [ "$TRANSPORT" = "api" ]; then
        out="$(api_run "$file" "$ro")" || return 1
        printf '%s\n' "$out" | head -c 3000; echo
    else
        psql_run "$file" || return 1
    fi
    echo "--- $label: OK ---"
}

# ---------------------------------------------------------------------------- cek objek
# Terpasangnya migrasi bukan dibuktikan oleh "tidak ada error", melainkan oleh objeknya ada.
existence_query () {
    cat <<'SQL'
select
  exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname='public' and p.proname='search_global_customers')
                                                   as rpc_pencarian_global_ada,
  coalesce((select pg_get_function_identity_arguments(p.oid) from pg_proc p
             join pg_namespace n on n.oid = p.pronamespace
            where n.nspname='public' and p.proname='search_global_customers' limit 1), '-')
                                                   as argumen,
  case when exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                     where n.nspname='public' and p.proname='search_global_customers')
       then has_function_privilege('authenticated',
              'public.search_global_customers(text, integer, integer)', 'EXECUTE')
       else false end                              as boleh_dipakai_authenticated,
  coalesce((select p.prosecdef from pg_proc p join pg_namespace n on n.oid = p.pronamespace
            where n.nspname='public' and p.proname='search_global_customers' limit 1), false)
                                                   as security_definer;
SQL
}

check_objects () {
    local tmp out
    echo ""
    echo "=== cek keberadaan objek phase_68 ==="
    tmp="$(mktemp --suffix=.sql 2>/dev/null || mktemp)"
    existence_query > "$tmp"
    if [ "$TRANSPORT" = "api" ]; then
        out="$(api_run "$tmp" true)" || { rm -f "$tmp"; return 1; }
        printf '%s\n' "$out"
    else
        psql_run "$tmp" || { rm -f "$tmp"; return 1; }
    fi
    rm -f "$tmp"
}

# PostgREST menyimpan cache skema; setelah DDL, minta muat ulang supaya RPC langsung dikenali.
reload_schema_cache () {
    local tmp
    echo ""
    echo "=== minta PostgREST memuat ulang cache skema ==="
    tmp="$(mktemp --suffix=.sql 2>/dev/null || mktemp)"
    printf "%s\n" "notify pgrst, 'reload schema';" > "$tmp"
    if [ "$TRANSPORT" = "api" ]; then
        api_run "$tmp" false >/dev/null || { rm -f "$tmp"; return 1; }
    else
        psql_run "$tmp" >/dev/null || { rm -f "$tmp"; return 1; }
    fi
    rm -f "$tmp"
    echo "--- reload: OK ---"
}

# ---------------------------------------------------------------------------- jalankan
if [ "$MODE" = "apply" ] || [ "$MODE" = "all" ]; then
    run_sql_file "fase 68" "$PHASE68" || exit 1
    reload_schema_cache || exit 1
fi

check_objects || exit 1

echo ""
echo "SELESAI (exit 0)"
echo "Langkah berikutnya: buka aplikasi sekali (probe otomatis), lalu jalankan"
echo "  node scripts/e2e_device_search_receipt.mjs"
echo "untuk membuktikan pencarian lintas-biller (kartu menampilkan ≥2 biller berbeda)."
