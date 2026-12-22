#!/usr/bin/env bash
# ============================================================================================
# Terapkan fase 65 & 66 ke proyek Supabase yang melayani aplikasi, lalu cetak laporan
# Stand Meter per pelanggan untuk periode berjalan.
#
# KEBUTUHAN KREDENSIAL — pilih SALAH SATU. Jangan tempel di chat: taruh di berkas `.env`
# (sudah masuk .gitignore) atau ekspor sebagai variabel lingkungan.
#
#   1) Koneksi database langsung (butuh psql) — paling akurat untuk berkas migrasi:
#        SUPABASE_DB_URL=postgresql://postgres.<ref>:<password>@<host>:5432/postgres
#
#   2) Token akses pribadi Supabase (tanpa psql):
#        SUPABASE_ACCESS_TOKEN=sbp_...        # Dashboard -> Account -> Access Tokens
#
# Pemakaian:
#   scripts/apply_phase65_66.sh apply     # terapkan fase 65 + 66 (idempotent)
#   scripts/apply_phase65_66.sh report    # laporan read-only periode berjalan
#   scripts/apply_phase65_66.sh all       # apply -> cek objek -> report (default)
#
# Skrip TIDAK PERNAH mencetak nilai kredensial. Status keluar diteruskan apa adanya.
# ============================================================================================
set -u -o pipefail

PROJECT_REF="${SUPABASE_PROJECT_REF:-pcvzfthpbytrydsvrhtg}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODE="${1:-all}"

PHASE65="$ROOT/supabase/migrations/phase_65_pitu_idpel_period_validation.sql"
PHASE66="$ROOT/supabase/migrations/phase_66_invoice_stand_meter.sql"
REPORT="$ROOT/scripts/phase66_stand_meter_report.sql"

for f in "$PHASE65" "$PHASE66" "$REPORT"; do
    [ -f "$f" ] || { echo "FATAL: berkas tidak ditemukan: $f" >&2; exit 2; }
done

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
DDL maupun membaca tabel terkunci (probe PostgREST: 42501 permission denied). Tambahkan salah
satu baris berikut ke .env (sudah gitignored), lalu jalankan ulang:

  SUPABASE_DB_URL=postgresql://postgres.<ref>:<password>@<host>:5432/postgres
  SUPABASE_ACCESS_TOKEN=sbp_...        # Dashboard -> Account -> Access Tokens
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
        # hilang (terbukti di lingkungan ini). Menangkapnya lewat pipe menghilangkan cacat itu.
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
  to_regclass('public.pitu_amount_reconciliation') is not null as tabel_reconciliation,
  to_regclass('public.bmax_latest_valid_audit')    is not null as view_audit_valid,
  to_regclass('public.invoice_billing_display')    is not null as view_invoice,
  exists (select 1 from information_schema.columns
           where table_schema='public' and table_name='billings' and column_name='stand_meter')
                                                   as kolom_billings_stand_meter,
  exists (select 1 from information_schema.columns
           where table_schema='public' and table_name='pitu_inquiry_audit' and column_name='stand_meter')
                                                   as kolom_audit_stand_meter,
  exists (select 1 from pg_proc p join pg_namespace n on n.oid=p.pronamespace
           where n.nspname='public' and p.proname='bmax_resolve_stand_meter')
                                                   as rpc_resolusi_stand_meter,
  exists (select 1 from pg_trigger where tgname='trg_bmax_guard_pitu_billing_write')
                                                   as trigger_penjaga,
  (select reloptions::text from pg_class where oid='public.bmax_latest_valid_audit'::regclass)
                                                   as opsi_view_audit;
SQL
}

check_objects () {
    local tmp out
    echo ""
    echo "=== cek keberadaan objek fase 65/66 ==="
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

# ---------------------------------------------------------------------------- jalankan
if [ "$MODE" = "apply" ] || [ "$MODE" = "all" ]; then
    run_sql_file "fase 65" "$PHASE65" || exit 1
    run_sql_file "fase 66" "$PHASE66" || exit 1
fi

if [ "$MODE" = "apply" ] || [ "$MODE" = "all" ]; then
    check_objects || exit 1
fi

if [ "$MODE" = "report" ] || [ "$MODE" = "all" ]; then
    echo ""
    echo "=== LAPORAN STAND METER (periode berjalan) ==="
    if [ "$TRANSPORT" = "api" ]; then
        out="$(api_run "$REPORT" true)" || exit 1
        printf '%s\n' "$out"
    else
        psql_run "$REPORT" || exit 1
    fi
fi

echo ""
echo "SELESAI (exit 0)"
