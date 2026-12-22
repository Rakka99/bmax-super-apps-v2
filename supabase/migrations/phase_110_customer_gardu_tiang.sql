-- Phase 110: kolom gardu/tiang pada customers untuk halaman Pelanggan & Tagihan.
-- Nilai diambil dari customer_search_mv yang sudah memuat data staging.

alter table public.customers
  add column if not exists gardu text;

alter table public.customers
  add column if not exists tiang text;

-- Backfill massal tidak boleh membuat 200 ribu baris audit.
set session_replication_role = replica;

update public.customers c
set
  gardu = mv.gardu,
  tiang = mv.tiang
from public.customer_search_mv mv
where mv.server_id = c.id
  and (
    c.gardu is distinct from mv.gardu
    or c.tiang is distinct from mv.tiang
  );

set session_replication_role = origin;
