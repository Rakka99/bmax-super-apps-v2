-- ============================================================================
-- test_cron_job_6_20261121.sql
--
-- Uji rollback-only untuk command cron job 6 yang sudah di-hardening:
--   - baris IRISAN_CARRY yang dipaksa PREVENTIF TIDAK boleh disentuh;
--   - hanya KOREKTIF NORMAL tanpa bukti provider yang boleh dihitung ulang.
--
-- Jalankan seluruh file; diakhiri ROLLBACK sehingga tidak ada perubahan tetap.
-- ============================================================================

\set ON_ERROR_STOP on

BEGIN;

-- Simulasikan satu baris carry yang masih PREVENTIF (kondisi sebelum cutoff).
WITH pick AS (
  SELECT id FROM public.billings
  WHERE period='202611' AND status='UNPAID' AND irisan_kind='IRISAN_CARRY'
  ORDER BY id LIMIT 1
)
UPDATE public.billings b
SET category='PREVENTIF'
FROM pick
WHERE b.id=pick.id;

SELECT id, category, penalty, irisan_kind
FROM public.billings
WHERE period='202611' AND status='UNPAID' AND irisan_kind='IRISAN_CARRY'
ORDER BY updated_at DESC NULLS LAST
LIMIT 1;

-- === command job 6 terbaru: statement 1 (PREVENTIF -> KOREKTIF) ===
UPDATE public.billings b
SET
  category='KOREKTIF',
  penalty=CASE
    WHEN upper(btrim(b.irisan_kind))='IRISAN_CARRY' THEN b.penalty
    WHEN c.daya IN (450,900) THEN 3000
    WHEN c.daya=1300 THEN 5000
    WHEN c.daya=2200 THEN 10000
    WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
    WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(round(b.amount*0.03,0),75000)
    WHEN c.daya > 14000 THEN GREATEST(round(b.amount*0.03,0),100000)
    ELSE b.penalty
  END,
  updated_at=now()
FROM public.customers c
WHERE c.id=b.customer_id
  AND b.status='UNPAID'
  AND b.category='PREVENTIF'
  AND upper(btrim(b.irisan_kind))='NORMAL'
  AND make_date(
        substring(b.period from 1 for 4)::int,
        substring(b.period from 5 for 2)::int,
        20
      ) < (now() AT TIME ZONE 'Asia/Jakarta')::date;

-- === command job 6 terbaru: statement 2 (hanya NORMAL tanpa bukti provider) ===
WITH target AS (
  SELECT b.id,
         CASE
           WHEN c.daya IN (450,900) THEN 3000
           WHEN c.daya=1300 THEN 5000
           WHEN c.daya=2200 THEN 10000
           WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
           WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(round(b.amount*0.03,0),75000)
           WHEN c.daya > 14000 THEN GREATEST(round(b.amount*0.03,0),100000)
           ELSE b.penalty
         END AS new_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id=b.customer_id
  WHERE b.status='UNPAID'
    AND b.category='KOREKTIF'
    AND upper(btrim(b.irisan_kind))='NORMAL'
    AND b.period >= to_char((now() AT TIME ZONE 'Asia/Jakarta') - interval '1 month','YYYYMM')
    AND b.nominal_source IS DISTINCT FROM 'PITU_PROVIDER'
    AND NOT EXISTS (
      SELECT 1
      FROM public.pitu_inquiry_audit a
      WHERE a.idpel=c.id_pelanggan
        AND a.period=b.period
        AND a.provider_amount IS NOT NULL
    )
)
UPDATE public.billings b
SET penalty=t.new_penalty,
    updated_at=now()
FROM target t
WHERE b.id=t.id
  AND b.penalty IS DISTINCT FROM t.new_penalty;

-- Verifikasi: carry yang disimulasikan PREVENTIF harus tetap PREVENTIF, penalty 0.
SELECT count(*) AS carry_preventif_left
FROM public.billings
WHERE period='202611' AND status='UNPAID' AND irisan_kind='IRISAN_CARRY' AND category='PREVENTIF';

SELECT count(*) AS carry_with_penalty
FROM public.billings
WHERE period='202611' AND status='UNPAID' AND irisan_kind='IRISAN_CARRY' AND penalty <> 0;

ROLLBACK;
