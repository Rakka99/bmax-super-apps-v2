-- ============================================================================
-- fix_irisan_canonical_20261121.sql
-- Tanggal : 2026-11-21
-- Tujuan  :
--   1) Menormalkan 107 baris IRISAN_MURNI 202611 yang sudah dipisah
--      (amount = basis, penalty = denda) ke bentuk kanonik worker/edge:
--      amount = provider_amount (RPTAG resmi, denda sudah termuat), penalty = 0.
--      Total aplikasi (amount + admin + penalty) TIDAK berubah.
--   2) Mereklasifikasi 535110089664 (IRISAN_REVIEW -> IRISAN_MURNI) karena
--      bukti provider OKT26,NOV26 sudah ada dan tidak ada periode yang tumpang
--      tindih; amount diset ke provider_amount 19.573 dan penalty 0.
--
-- Catatan :
--   - Bentuk kanonik IRISAN_MURNI di edge/worker adalah amount = total provider
--     dan penalty = 0 (lihat edge baris 2513-2547 dan worker consolidated insert).
--   - Backup memakai tabel yang sama dengan fix_penalty_split_20261121.sql
--     dengan fix_kind baru: IRISAN_CANONICAL dan IRISAN_REVIEW_TO_MURNI.
--   - 535111234366 TIDAK diubah: baris konsolidasi SEP/OKT/NOV tumpang tindih
--     dengan billing 202610 yang sudah ada; tetap di IRISAN_REVIEW.
-- ============================================================================

\set ON_ERROR_STOP on

BEGIN;

-- Lock target rows so worker refresh cannot interleave between backup and update.
SELECT b.id
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN public.pitu_inquiry_audit a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.period = '202611'
  AND b.irisan_kind = 'IRISAN_MURNI'
  AND b.penalty > 0
  AND a.provider_amount = b.amount + b.penalty
FOR UPDATE OF b;

-- 1A. Backup state sebelum normalisasi kanonik.
INSERT INTO public.billing_penalty_split_backup_20261121
  (id, customer_id, period, status, category, irisan_kind, amount, admin_bank,
   penalty, total_amount, version, id_pelanggan, daya, provider_amount,
   penalty_daya, fix_kind, backed_up_at)
SELECT b.id, b.customer_id, b.period, b.status, b.category, b.irisan_kind,
       b.amount, b.admin_bank, b.penalty, b.total_amount, b.version,
       c.id_pelanggan, c.daya, a.provider_amount, b.penalty::int,
       'IRISAN_CANONICAL', now()
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN public.pitu_inquiry_audit a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.period = '202611'
  AND b.irisan_kind = 'IRISAN_MURNI'
  AND b.penalty > 0
  AND a.provider_amount = b.amount + b.penalty;

-- 1B. amount = amount + penalty; penalty = 0. Total aplikasi tidak berubah.
UPDATE public.billings b
SET amount = b.amount + b.penalty,
    penalty = 0
FROM public.customers c, public.pitu_inquiry_audit a
WHERE c.id = b.customer_id
  AND a.idpel = c.id_pelanggan
  AND a.period = b.period
  AND b.period = '202611'
  AND b.irisan_kind = 'IRISAN_MURNI'
  AND b.penalty > 0
  AND a.provider_amount = b.amount + b.penalty;

-- 2A. Backup 535110089664 sebelum reklasifikasi.
INSERT INTO public.billing_penalty_split_backup_20261121
  (id, customer_id, period, status, category, irisan_kind, amount, admin_bank,
   penalty, total_amount, version, id_pelanggan, daya, provider_amount,
   penalty_daya, fix_kind, backed_up_at)
SELECT b.id, b.customer_id, b.period, b.status, b.category, b.irisan_kind,
       b.amount, b.admin_bank, b.penalty, b.total_amount, b.version,
       c.id_pelanggan, c.daya, a.provider_amount, 0,
       'IRISAN_REVIEW_TO_MURNI', now()
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN public.pitu_inquiry_audit a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE c.id_pelanggan = '535110089664'
  AND b.period = '202611'
  AND b.irisan_kind = 'IRISAN_REVIEW'
  AND a.provider_amount IS NOT NULL;

-- 2B. Reklasifikasi + bentuk kanonik.
UPDATE public.billings b
SET irisan_kind = 'IRISAN_MURNI',
    amount = a.provider_amount,
    penalty = 0
FROM public.customers c, public.pitu_inquiry_audit a
WHERE c.id = b.customer_id
  AND a.idpel = c.id_pelanggan
  AND a.period = b.period
  AND c.id_pelanggan = '535110089664'
  AND b.period = '202611'
  AND b.irisan_kind = 'IRISAN_REVIEW'
  AND a.provider_amount IS NOT NULL;

COMMIT;

-- ============================================================================
-- Verifikasi
-- ============================================================================
\pset pager off

-- V1. Tidak boleh ada IRISAN_MURNI 202611 dengan penalty > 0.
SELECT count(*) AS irisan_murni_penalty_positive
FROM public.billings
WHERE period = '202611' AND irisan_kind = 'IRISAN_MURNI' AND penalty > 0;

-- V2. Semua IRISAN_MURNI provider-confirmed harus amount = provider_amount, penalty = 0.
WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
)
SELECT count(*) AS rows_with_provider,
       count(*) FILTER (WHERE b.amount = a.provider_amount AND b.penalty = 0) AS canonical_ok,
       count(*) FILTER (WHERE b.amount <> a.provider_amount OR b.penalty <> 0) AS canonical_diff
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.period = '202611'
  AND b.irisan_kind = 'IRISAN_MURNI'
  AND b.status = 'UNPAID'
  AND a.provider_amount IS NOT NULL;

-- V3. Invariant total: amount + penalty = provider_amount untuk non-carry/non-review.
WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
)
SELECT b.period,
       count(*) FILTER (WHERE a.provider_amount IS NOT NULL) AS with_provider,
       count(*) FILTER (WHERE a.provider_amount = b.amount + b.penalty) AS ok,
       count(*) FILTER (WHERE a.provider_amount IS NOT NULL AND a.provider_amount <> b.amount + b.penalty) AS diff
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.status = 'UNPAID'
  AND b.period IN ('202608','202609','202610','202611')
  AND b.irisan_kind NOT IN ('IRISAN_CARRY','IRISAN_REVIEW')
GROUP BY 1 ORDER BY 1;

-- V4. Baris yang baru dinormalkan / direklasifikasi.
SELECT c.id_pelanggan, b.irisan_kind, b.amount, b.admin_bank, b.penalty,
       (b.amount + b.admin_bank + b.penalty) AS app_total,
       a.provider_amount, a.provider_admin,
       (b.amount + b.penalty) AS bill_total
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN public.pitu_inquiry_audit a ON a.idpel = c.id_pelanggan AND a.period = b.period
WHERE b.period = '202611'
  AND c.id_pelanggan IN ('535112166824','535170178171','535170226577','535110089664')
ORDER BY 1;

-- V5. Backup counts.
SELECT fix_kind, count(*) AS rows
FROM public.billing_penalty_split_backup_20261121
GROUP BY 1 ORDER BY 1;
