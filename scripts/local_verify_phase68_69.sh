#!/usr/bin/env bash
# ============================================================================================
# VALIDASI LOKAL phase_68 + phase_69 (PostgreSQL WSL, tanpa root, tanpa PostGIS nyata).
#
# Membuktikan dua hal:
#   1. Bila objek PostGIS TIDAK di skema `public` (tata letak produksi, catatan phase_42),
#      phase_68 gagal dijalankan ("type geometry does not exist") walau pembuatannya sukses.
#   2. phase_69 menemukan skema PostGIS dari katalog, sehingga pencarian menghasilkan baris dari
#      DUA biller pada kedua tata letak (extensions maupun public).
#
# Prasyarat: klaster uji pada /tmp:55433 (initdb milik pengguna, lihat catatan di README fase ini).
# Pemakaian: wsl bash scripts/local_verify_phase68_69.sh
# ============================================================================================
set -u

PG_BIN=/usr/lib/postgresql/18/bin
PSQL="$PG_BIN/psql -h /tmp -p 55433 -U bmax -q"
REPO="$(cd "$(dirname "$0")/.." && pwd)"
DB_A=bmax_phase68_ext
DB_B=bmax_phase68_pub

if ! $PSQL -d postgres -tAc 'select 1' >/dev/null 2>&1; then
  echo "Klaster uji /tmp:55433 tidak berjalan. Jalankan:" >&2
  echo "  $PG_BIN/initdb -D ~/bmax_pg68 -U bmax --auth=trust" >&2
  echo "  $PG_BIN/pg_ctl -D ~/bmax_pg68 -o '-p 55433 -k /tmp -c listen_addresses=' -l ~/bmax_pg68.log start" >&2
  exit 2
fi

run_case() {
  local db="$1" schema="$2"
  $PSQL -d postgres -c "drop database if exists $db" -c "create database $db" >/dev/null
  sed "s/%%GEOM_SCHEMA%%/$schema/g" "$REPO/scripts/local_pg_fixture_phase68.sql" | $PSQL -d "$db" >/dev/null 2>&1
  echo "==================================================================="
  echo "### $db — PostGIS tiruan di skema '$schema'"
  $PSQL -d "$db" -f "$REPO/supabase/migrations/phase_68_global_customer_search.sql" >/dev/null 2>&1
  echo "--- SEBELUM phase_69 (badan phase_68 apa adanya) ---"
  $PSQL -d "$db" -f "$REPO/scripts/local_pg_test_phase68_69.sql" 2>&1 | grep -E "ERROR|baris|biller_berbeda" | head -6
  echo "--- terapkan phase_69 ---"
  $PSQL -d "$db" -f "$REPO/supabase/migrations/phase_69_fix_global_customer_search_geometry.sql" 2>&1 | grep -E "ERROR|NOTICE|phase_69|skema|kolom_staging" | head -8
  echo "--- SESUDAH phase_69 ---"
  $PSQL -d "$db" -f "$REPO/scripts/local_pg_test_phase68_69.sql" 2>&1 | grep -E "ERROR|baris|biller_berbeda" | head -6
}

run_case "$DB_A" extensions
run_case "$DB_B" public
echo "==================================================================="
echo "Selesai. Ekspektasi: kolom 'extensions' GAGAL sebelum phase_69 lalu BERHASIL (baris=4," \
     "biller_berbeda=2); kolom 'public' berhasil di kedua tahap."
