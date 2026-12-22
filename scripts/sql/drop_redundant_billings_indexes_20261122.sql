-- ============================================================================
-- drop_redundant_billings_indexes_20261122.sql
--
-- Backup definisi + statistik indeks, lalu drop 3 indeks `billings` yang
-- redundant / nyaris tidak dipakai (statistik 2026-10-22 s/d 2026-11-22):
--
--   billings_period_source_synced_id_idx  50 MB,       8 scans
--     -> prefix (period, source, synced_at) sudah dilayani
--        idx_billings_status_engine (period, source, synced_at, customer_id)
--        yang dipakai 7.534 scans.
--
--   idx_billings_biller_id_period          4,6 MB, 48.335 scans
--     -> prefix (biller_id, period) sudah dilayani
--        billings_biller_period_status_idx (biller_id, period, status).
--
--   idx_billings_due_date                  3,4 MB,      6 scans
--     -> due_date tunggal hampir tidak dipakai; query status+due_date
--        dilayani billings_status_due_date_idx.
--
-- Tidak menyentuh idx_billings_customer_id (11 MB) karena masih dipakai
-- 9,17 juta scans; kandidat drop berikutnya setelah uji plan.
-- ============================================================================

\set ON_ERROR_STOP on
\pset pager off

create table if not exists public.billings_index_backup_20261122 (
  indexname text primary key,
  indexdef text not null,
  idx_scan bigint,
  idx_tup_read bigint,
  idx_tup_fetch bigint,
  size_bytes bigint,
  captured_at timestamptz not null default now()
);

insert into public.billings_index_backup_20261122
  (indexname, indexdef, idx_scan, idx_tup_read, idx_tup_fetch, size_bytes, captured_at)
select
  i.indexname,
  i.indexdef,
  s.idx_scan,
  s.idx_tup_read,
  s.idx_tup_fetch,
  pg_relation_size(s.indexrelid),
  now()
from pg_indexes i
join pg_stat_user_indexes s
  on s.schemaname = i.schemaname
 and s.relname = i.tablename
 and s.indexrelname = i.indexname
where i.schemaname = 'public'
  and i.tablename = 'billings'
  and i.indexname in (
    'billings_period_source_synced_id_idx',
    'idx_billings_biller_id_period',
    'idx_billings_due_date'
  )
on conflict (indexname) do update
set indexdef = excluded.indexdef,
    idx_scan = excluded.idx_scan,
    idx_tup_read = excluded.idx_tup_read,
    idx_tup_fetch = excluded.idx_tup_fetch,
    size_bytes = excluded.size_bytes,
    captured_at = excluded.captured_at;

select indexname, idx_scan, pg_size_pretty(size_bytes) size, captured_at
from public.billings_index_backup_20261122
order by size_bytes desc;

-- DROP INDEX CONCURRENTLY tidak boleh di dalam blok transaksi.
drop index concurrently if exists public.billings_period_source_synced_id_idx;
drop index concurrently if exists public.idx_billings_biller_id_period;
drop index concurrently if exists public.idx_billings_due_date;

select indexname, indexdef
from pg_indexes
where schemaname = 'public'
  and tablename = 'billings'
  and indexname in (
    'billings_period_source_synced_id_idx',
    'idx_billings_biller_id_period',
    'idx_billings_due_date'
  );
