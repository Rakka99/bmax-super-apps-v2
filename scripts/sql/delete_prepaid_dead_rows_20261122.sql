-- Hapus 2 baris tagihan 202611 yang dead untuk IDPEL prabayar:
--   535110062603 (UDUNG HERYADI)  amount 386.942 + penalty 3.000
--   535110183619 (EMAN SULAEMAN)  amount 279.458 + penalty 3.000
--
-- Dasar: provider HTTP 200 tanpa tagihan / "Please report this endpoint to
-- support@pitucode.com"; queue DEAD setelah 5 percobaan. IDPEL dikonfirmasi
-- prabayar, sehingga tidak boleh diproses inquiry pascabayar.
--
-- Yang dihapus HANYA periode 202611 + artefak antrean/auditnya.
-- Baris historis 202608, 202609, 202610 yang punya bukti provider TIDAK dihapus.
--
-- Semua baris yang dihapus disimpan dulu ke:
--   public.billing_prepaid_dead_rows_backup_20261122

\set ON_ERROR_STOP on

begin;

create table if not exists public.billing_prepaid_dead_rows_backup_20261122 (
    backup_id    bigserial primary key,
    captured_at  timestamptz not null default now(),
    source_table text not null,
    row_data     jsonb not null
);

create temp table _dead_billing_ids on commit drop as
select b.id
from public.billings b
join public.customers c on c.id = b.customer_id
where c.id_pelanggan in ('535110062603','535110183619')
  and b.period = '202611';

do $$
declare n integer;
begin
    select count(*) into n from _dead_billing_ids;
    if n <> 2 then
        raise exception 'Safety check failed: expected 2 billing rows, found %', n;
    end if;
end $$;

insert into public.billing_prepaid_dead_rows_backup_20261122 (source_table, row_data)
select 'billings', to_jsonb(b)
from public.billings b
where b.id in (select id from _dead_billing_ids);

insert into public.billing_prepaid_dead_rows_backup_20261122 (source_table, row_data)
select 'pitu_inquiry_audit', to_jsonb(a)
from public.pitu_inquiry_audit a
where a.period = '202611'
  and a.idpel in ('535110062603','535110183619');

insert into public.billing_prepaid_dead_rows_backup_20261122 (source_table, row_data)
select 'pitu_sync_retry_queue', to_jsonb(q)
from public.pitu_sync_retry_queue q
where q.period = '202611'
  and q.idpel in ('535110062603','535110183619');

insert into public.billing_prepaid_dead_rows_backup_20261122 (source_table, row_data)
select 'pitu_requeue_backup_20261121', to_jsonb(r)
from public.pitu_requeue_backup_20261121 r
where r.billing_id in (select id from _dead_billing_ids);

insert into public.billing_prepaid_dead_rows_backup_20261122 (source_table, row_data)
select 'pitu_sync_retry_queue_revive_bak_20261113', to_jsonb(r)
from public.pitu_sync_retry_queue_revive_bak_20261113 r
where r.billing_id in (select id from _dead_billing_ids);

insert into public.billing_prepaid_dead_rows_backup_20261122 (source_table, row_data)
select 'pitu_sync_retry_queue_revive_bak_20261114', to_jsonb(r)
from public.pitu_sync_retry_queue_revive_bak_20261114 r
where r.billing_id in (select id from _dead_billing_ids);

-- Hapus artefak dulu (beberapa tabel backup tidak punya FK).
delete from public.pitu_sync_retry_queue
where period = '202611'
  and idpel in ('535110062603','535110183619');

delete from public.pitu_inquiry_audit
where period = '202611'
  and idpel in ('535110062603','535110183619');

delete from public.pitu_requeue_backup_20261121
where billing_id in (select id from _dead_billing_ids);

delete from public.pitu_sync_retry_queue_revive_bak_20261113
where billing_id in (select id from _dead_billing_ids);

delete from public.pitu_sync_retry_queue_revive_bak_20261114
where billing_id in (select id from _dead_billing_ids);

delete from public.billings
where id in (select id from _dead_billing_ids);

-- Verifikasi di dalam transaksi: gagal = rollback.
do $$
declare n integer;
begin
    select count(*) into n
    from public.billings b
    join public.customers c on c.id = b.customer_id
    where c.id_pelanggan in ('535110062603','535110183619')
      and b.period = '202611';
    if n <> 0 then
        raise exception 'Verification failed: % billing rows remain for 202611', n;
    end if;

    select count(*) into n
    from public.pitu_inquiry_audit
    where period = '202611'
      and idpel in ('535110062603','535110183619');
    if n <> 0 then
        raise exception 'Verification failed: % audit rows remain', n;
    end if;

    select count(*) into n
    from public.pitu_sync_retry_queue
    where period = '202611'
      and idpel in ('535110062603','535110183619');
    if n <> 0 then
        raise exception 'Verification failed: % retry rows remain', n;
    end if;

    select count(*) into n
    from public.pitu_requeue_backup_20261121
    where billing_id in (select id from _dead_billing_ids);
    if n <> 0 then
        raise exception 'Verification failed: % requeue backup refs remain', n;
    end if;
end $$;

commit;

-- Bukti akhir.
select 'billings_202611_remaining' as check_name, count(*)::text as value
from public.billings b
join public.customers c on c.id = b.customer_id
where c.id_pelanggan in ('535110062603','535110183619')
  and b.period = '202611'
union all
select 'audit_202611_remaining', count(*)::text
from public.pitu_inquiry_audit
where period = '202611' and idpel in ('535110062603','535110183619')
union all
select 'queue_202611_remaining', count(*)::text
from public.pitu_sync_retry_queue
where period = '202611' and idpel in ('535110062603','535110183619')
union all
select 'history_rows_kept', count(*)::text
from public.billings b
join public.customers c on c.id = b.customer_id
where c.id_pelanggan in ('535110062603','535110183619')
  and b.period in ('202608','202609','202610')
union all
select 'backup_rows', count(*)::text
from public.billing_prepaid_dead_rows_backup_20261122;
