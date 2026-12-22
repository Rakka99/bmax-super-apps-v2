#!/usr/bin/env bash
# ============================================================================================
# VERIFIKASI LOKAL FASE 65 & 66 + LAPORAN STAND METER (Postgres sekali pakai)
# --------------------------------------------------------------------------------------------
# Membuat database sementara, memuat fixture, menerapkan fase 65 & 66, lalu menjalankan
# laporan Stand Meter per pelanggan untuk periode berjalan. TIDAK menyentuh database lain.
#
# Pemakaian (psql harus tersedia dan server Postgres sudah berjalan):
#   scripts/local_verify_phase65_66.sh
#
# Variabel koneksi (opsional, memakai default psql):
#   PGHOST PGPORT PGUSER PGPASSWORD   — sama seperti psql biasa
#   VERIFY_DB                          — nama database sementara (default ph6566_verify)
#
# Keluar dengan status ≠ 0 pada kegagalan pertama. Setiap langkah dicetak dengan penanda
# eksplisit agar status tidak tertukar dengan status pipeline.
# ============================================================================================
set -u -o pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DB="${VERIFY_DB:-ph6566_verify}"

FIXTURE="$ROOT/scripts/local_pg_fixture_phase65_66.sql"
PHASE65="$ROOT/supabase/migrations/phase_65_pitu_idpel_period_validation.sql"
PHASE66="$ROOT/supabase/migrations/phase_66_invoice_stand_meter.sql"
REPORT="$ROOT/scripts/phase66_stand_meter_report.sql"

for f in "$FIXTURE" "$PHASE65" "$PHASE66" "$REPORT"; do
    if [ ! -f "$f" ]; then echo "FATAL: tidak ada berkas $f" >&2; exit 2; fi
done

if ! command -v psql >/dev/null 2>&1; then
    echo "FATAL: psql tidak ditemukan di PATH" >&2
    exit 2
fi

log () { echo "----- $*"; }

apply_file () {
    local label="$1" file="$2"
    log "JALANKAN: $label"
    if psql -q -v ON_ERROR_STOP=1 --single-transaction -d "$DB" -f "$file"; then
        echo "HASIL    : $label -> OK"
    else
        echo "HASIL    : $label -> GAGAL (psql status $?)" >&2
        exit 1
    fi
}

log "siapkan database $DB"
psql -q -c "drop database if exists $DB" || exit 1
psql -q -c "create database $DB"    || exit 1
echo "HASIL    : database siap"

apply_file "fixture"  "$FIXTURE"
apply_file "phase_65" "$PHASE65"
apply_file "phase_66" "$PHASE66"

# Sanity: objek kunci benar-benar ada setelah migrasi (bukan sekadar 'tidak error').
log "cek keberadaan objek kunci (harus semua true)"
psql -q -tA -d "$DB" -c "
    select
      to_regclass('public.pitu_amount_reconciliation') is not null as tabel_reconciliation,
      to_regclass('public.bmax_latest_valid_audit')    is not null as view_audit,
      to_regclass('public.invoice_billing_display')    is not null as view_invoice,
      exists (select 1 from information_schema.columns
               where table_schema='public' and table_name='billings' and column_name='stand_meter')
                                                       as kolom_stand_meter,
      exists (select 1 from pg_proc p join pg_namespace n on n.oid=p.pronamespace
               where n.nspname='public' and p.proname='bmax_resolve_stand_meter')
                                                       as rpc_resolusi,
      exists (select 1 from pg_trigger where tgname='trg_bmax_guard_pitu_billing_write')
                                                       as trigger_penjaga
    " || exit 1

# --------------------------------------------------------------------------------------------
# Suntik satu inquiry VALID lewat RPC gerbang (bukan UPDATE langsung): hanya dengan begitu
# laporan punya satu pelanggan bersumber BILLING dan satu bersumber NONE — pembeda yang
# membuktikan query laporan benar-benar membaca jalur data Stand Meter.
# --------------------------------------------------------------------------------------------
log "suntik inquiry VALID lewat RPC bmax_record_pitu_inquiry (IDPEL 535110562204)"
psql -q -v ON_ERROR_STOP=1 -d "$DB" <<'SQL' || exit 1
select set_config('request.jwt.claim.sub', '11111111-1111-4111-8111-111111111111', false);
select public.bmax_record_pitu_inquiry(
    p_idpel           => '535110562204',
    p_period          => '202610',
    p_audit           => jsonb_build_object(
                             'validation_status', 'VALID',
                             'provider_status',    'PAID',
                             'provider_rescode',   '00',
                             'provider_amount',    17848,
                             'stand_meter',        '00004055-00004097',
                             'provider_period_text', 'SEP 2026 - OKT 2026 (2 Bulan)'
                         ),
    p_provider_months => array['202610']
) as hasil_rpc;
SQL
echo "HASIL    : inquiry tersuntik"

log "laporan Stand Meter (periode berjalan)"
psql -v ON_ERROR_STOP=1 -d "$DB" -f "$REPORT" || exit 1

echo ""
echo "SELESAI — semua langkah sukses (exit 0)"
