#!/usr/bin/env bash
# Membersihkan sisa data uji CRUD di produksi.
# Penanda yang aman dihapus: IDPEL berawalan UJI dan periode sintetis 209912.
# Dijalankan oleh /etc/cron.d/bmax-crud-test-cleanup setiap 5 menit.
set -euo pipefail

# Hindari tumpang tindih bila satu run lebih lama dari interval cron.
exec 9>/run/bmax-crud-test-cleanup.lock
flock -n 9 || exit 0

docker exec -i supabase-db psql -U postgres -d postgres -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
begin;
delete from public.billings where period = '209912';
delete from public.billings b
 using public.customers c
 where b.customer_id = c.id and c.id_pelanggan ilike 'UJI%';
delete from public.customers where id_pelanggan ilike 'UJI%';
commit;
SQL
