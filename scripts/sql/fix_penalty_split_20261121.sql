-- ============================================================================
-- FIX PENALTY SPLIT — KOREKTIF / IRISAN (2026-11-21)
-- ============================================================================
-- Latar belakang:
--   provider_amount (RPTAG PITU/PLN Mobile) SUDAH memuat denda resmi.
--   Aplikasi menghitung TOTAL = billings.amount + admin_bank + penalty.
--   Karena worker/edge lama menulis amount = provider_amount lalu juga mengisi
--   penalty, denda terhitung DUA KALI (contoh 535111418588: 837.644 + 50.000).
--
-- Perbaikan:
--   1) amount = provider_amount - penalty  (denda dipindah keluar dari amount)
--      untuk baris UNPAID dengan bukti provider_amount = amount dan penalty > 0.
--   2) IRISAN_MURNI 202611 yang kurang sebesar denda daya:
--      penalty = denda daya, total_amount = provider_amount.
--   3) Outlier amount <= penalty: penalty = 0 (denda tidak mungkin melebihi tagihan).
--
-- Invarian setelah perbaikan:
--   KOREKTIF/IRISAN UNPAID: amount + penalty = provider_amount.
--   total_amount tidak diubah pada split (sudah amount+admin+penalty).
--
-- Backup: public.billing_penalty_split_backup_20261121
-- ============================================================================

begin;

lock table public.billings in share row exclusive mode;

-- ---------------------------------------------------------------------------
-- 0) BACKUP
-- ---------------------------------------------------------------------------
create table if not exists public.billing_penalty_split_backup_20261121 as
with latest as (
  select distinct on (idpel, period) *
  from public.pitu_inquiry_audit
  order by idpel, period, last_queried_at desc nulls last
),
j as (
  select b.id, b.customer_id, b.period, b.status, b.category, b.irisan_kind,
         b.amount, b.admin_bank, b.penalty, b.total_amount, b.version,
         c.id_pelanggan, c.daya, a.provider_amount,
         case when c.daya in (450, 900) then 3000
              when c.daya = 1300 then 5000
              when c.daya = 2200 then 10000
              when c.daya between 3500 and 5500 then 50000
              else 0 end as penalty_daya
  from public.billings b
  join public.customers c on c.id = b.customer_id
  join latest a on a.idpel = c.id_pelanggan and a.period = b.period
  where b.status = 'UNPAID'
    and (
      -- split / outlier
      (b.penalty > 0 and a.provider_amount = b.amount
        and ((b.category = 'KOREKTIF' and b.irisan_kind = 'NORMAL')
             or b.category = 'IRISAN'))
      -- tambah denda IRISAN_MURNI yang kurang
      or (b.period = '202611' and b.category = 'IRISAN'
          and b.irisan_kind = 'IRISAN_MURNI' and b.penalty = 0
          and a.provider_amount = b.amount + case
                when c.daya in (450, 900) then 3000
                when c.daya = 1300 then 5000
                when c.daya = 2200 then 10000
                when c.daya between 3500 and 5500 then 50000
                else 0 end)
    )
)
select j.*,
       case
         when j.penalty > 0 and j.amount <= j.penalty then 'ZERO_INVALID_PENALTY'
         when j.penalty > 0 then 'SPLIT_PENALTY'
         else 'ADD_IRISAN_PENALTY'
       end as fix_kind,
       now() as backed_up_at
from j;

-- ---------------------------------------------------------------------------
-- 1) SPLIT: amount = provider_amount - penalty (amount harus > penalty)
-- ---------------------------------------------------------------------------
with latest as (
  select distinct on (idpel, period) *
  from public.pitu_inquiry_audit
  order by idpel, period, last_queried_at desc nulls last
),
targets as (
  select b.id
  from public.billings b
  join public.customers c on c.id = b.customer_id
  join latest a on a.idpel = c.id_pelanggan and a.period = b.period
  where b.status = 'UNPAID'
    and b.penalty > 0
    and b.amount > b.penalty
    and a.provider_amount = b.amount
    and ((b.category = 'KOREKTIF' and b.irisan_kind = 'NORMAL')
         or b.category = 'IRISAN')
)
update public.billings b
set amount = b.amount - b.penalty
from targets t
where b.id = t.id;

-- ---------------------------------------------------------------------------
-- 2) OUTLIER: denda melebihi tagihan -> denda 0, amount tetap RPTAG resmi
-- ---------------------------------------------------------------------------
with latest as (
  select distinct on (idpel, period) *
  from public.pitu_inquiry_audit
  order by idpel, period, last_queried_at desc nulls last
),
targets as (
  select b.id
  from public.billings b
  join public.customers c on c.id = b.customer_id
  join latest a on a.idpel = c.id_pelanggan and a.period = b.period
  where b.status = 'UNPAID'
    and b.penalty > 0
    and b.amount <= b.penalty
    and a.provider_amount = b.amount
    and ((b.category = 'KOREKTIF' and b.irisan_kind = 'NORMAL')
         or b.category = 'IRISAN')
)
update public.billings b
set penalty = 0
from targets t
where b.id = t.id;

-- ---------------------------------------------------------------------------
-- 3) IRISAN_MURNI 202611: tambahkan denda daya yang hilang
-- ---------------------------------------------------------------------------
with latest as (
  select distinct on (idpel, period) *
  from public.pitu_inquiry_audit
  order by idpel, period, last_queried_at desc nulls last
),
targets as (
  select b.id,
         b.amount,
         b.admin_bank,
         b.penalty,
         a.provider_amount,
         case when c.daya in (450, 900) then 3000
              when c.daya = 1300 then 5000
              when c.daya = 2200 then 10000
              when c.daya between 3500 and 5500 then 50000
              else 0 end as penalty_daya
  from public.billings b
  join public.customers c on c.id = b.customer_id
  join latest a on a.idpel = c.id_pelanggan and a.period = b.period
  where b.period = '202611'
    and b.category = 'IRISAN'
    and b.irisan_kind = 'IRISAN_MURNI'
    and b.status = 'UNPAID'
    and b.penalty = 0
    and a.provider_amount = b.amount + case
          when c.daya in (450, 900) then 3000
          when c.daya = 1300 then 5000
          when c.daya = 2200 then 10000
          when c.daya between 3500 and 5500 then 50000
          else 0 end
)
-- total_amount adalah generated column (amount + admin_bank); denda tidak
-- disimpan di sana. Aplikasi menambahkan penalty saat menghitung total IRISAN.
update public.billings b
set penalty = t.penalty_daya
from targets t
where b.id = t.id;

commit;

-- ---------------------------------------------------------------------------
-- VERIFIKASI
-- ---------------------------------------------------------------------------
\echo '=== sisa double-count (harus 0) ==='
with latest as (
  select distinct on (idpel, period) *
  from public.pitu_inquiry_audit
  order by idpel, period, last_queried_at desc nulls last
)
select b.category, b.irisan_kind, count(*) as rows
from public.billings b
join public.customers c on c.id = b.customer_id
join latest a on a.idpel = c.id_pelanggan and a.period = b.period
where b.status = 'UNPAID'
  and b.penalty > 0
  and a.provider_amount = b.amount
  and ((b.category = 'KOREKTIF' and b.irisan_kind = 'NORMAL')
       or b.category = 'IRISAN')
group by 1, 2;

\echo '=== IRISAN_MURNI 202611 yang masih kurang denda (harus 0) ==='
with latest as (
  select distinct on (idpel, period) *
  from public.pitu_inquiry_audit
  order by idpel, period, last_queried_at desc nulls last
)
select count(*) as rows
from public.billings b
join public.customers c on c.id = b.customer_id
join latest a on a.idpel = c.id_pelanggan and a.period = b.period
where b.period = '202611' and b.category = 'IRISAN'
  and b.irisan_kind = 'IRISAN_MURNI' and b.status = 'UNPAID'
  and b.penalty = 0
  and a.provider_amount = b.amount + case
        when c.daya in (450, 900) then 3000
        when c.daya = 1300 then 5000
        when c.daya = 2200 then 10000
        when c.daya between 3500 and 5500 then 50000
        else 0 end;

\echo '=== dua IDPEL temuan ==='
with latest as (
  select distinct on (idpel, period) *
  from public.pitu_inquiry_audit
  order by idpel, period, last_queried_at desc nulls last
)
select c.id_pelanggan, b.period, b.status, b.category, b.irisan_kind,
       b.amount, b.admin_bank, b.penalty,
       (b.amount + b.admin_bank + b.penalty) as app_total,
       b.total_amount, a.provider_amount, a.provider_admin, a.provider_total
from public.billings b
join public.customers c on c.id = b.customer_id
join latest a on a.idpel = c.id_pelanggan and a.period = b.period
where c.id_pelanggan in ('535111418588', '535111192956')
  and b.period = '202611';
