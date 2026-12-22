-- ============================================================================
-- fix_carry_penalty_amount_20261121.sql
--
-- Tujuan:
--   Menyelaraskan amount IRISAN_CARRY dengan RPTAG provider. Pada baris carry
--   yang provider_amount > amount, selisihnya persis jadwal denda daya
--   (3.000 / 5.000 / 10.000 / 50.000 / 3% ...). Artinya provider_amount sudah
--   memuat denda, sedangkan amount lokal belum.
--
-- Tindakan:
--   amount = provider_amount, penalty tetap 0.
--   Trigger carry diizinkan mengubah amount hanya lewat session flag
--   bmax.allow_carry_amount_correction='on' dari session superuser.
--
-- Catatan:
--   - Hanya baris dengan bukti provider dan diff = jadwal denda yang diubah.
--   - Baris carry tanpa provider tidak disentuh.
--   - Baris lama (periode sebelumnya) TIDAK ditutup di sini: raw carry hanya
--     NOV26 (satu bulan), bukan konsolidasi 2/3 bulan.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_carry_amount_backup_20261121 (
  billing_id uuid PRIMARY KEY,
  customer_id uuid,
  id_pelanggan text,
  daya integer,
  period text,
  old_amount numeric,
  old_penalty numeric,
  provider_amount numeric,
  diff numeric,
  expected_penalty numeric,
  reason text NOT NULL,
  captured_at timestamptz NOT NULL DEFAULT now()
);

WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
),
x AS (
  SELECT b.id, b.customer_id, c.id_pelanggan, c.daya, b.period,
         b.amount, b.penalty, a.provider_amount,
         a.provider_amount - b.amount AS diff,
         CASE
           WHEN c.daya IN (450,900) THEN 3000
           WHEN c.daya = 1300 THEN 5000
           WHEN c.daya = 2200 THEN 10000
           WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
           WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(round(a.provider_amount * 0.03, 0), 75000)
           WHEN c.daya > 14000 THEN GREATEST(round(a.provider_amount * 0.03, 0), 100000)
           ELSE NULL
         END AS expected_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.status = 'UNPAID'
    AND b.period = '202611'
    AND b.irisan_kind = 'IRISAN_CARRY'
    AND b.penalty = 0
    AND a.provider_amount > b.amount
)
INSERT INTO public.billing_carry_amount_backup_20261121 (
  billing_id, customer_id, id_pelanggan, daya, period,
  old_amount, old_penalty, provider_amount, diff, expected_penalty, reason
)
SELECT id, customer_id, id_pelanggan, daya, period,
       amount, penalty, provider_amount, diff, expected_penalty,
       'CARRY_PROVIDER_PENALTY_EMBEDDED'
FROM x
WHERE diff = expected_penalty
ON CONFLICT (billing_id) DO NOTHING;

DO $$
DECLARE
  v_count bigint;
  v_bad bigint;
BEGIN
  SELECT count(*) INTO v_count FROM public.billing_carry_amount_backup_20261121;
  SELECT count(*) INTO v_bad
  FROM public.billing_carry_amount_backup_20261121
  WHERE diff <> expected_penalty OR expected_penalty IS NULL;

  IF v_count = 0 THEN
    RAISE EXCEPTION 'Tidak ada baris carry yang memenuhi syarat';
  END IF;
  IF v_bad <> 0 THEN
    RAISE EXCEPTION 'Ada % baris carry yang diff-nya tidak sesuai jadwal', v_bad;
  END IF;

  RAISE NOTICE 'Carry rows to correct: %', v_count;
END $$;

SET LOCAL bmax.allow_carry_amount_correction = 'on';

UPDATE public.billings b
SET amount = x.provider_amount
FROM public.billing_carry_amount_backup_20261121 x
WHERE b.id = x.billing_id
  AND b.status = 'UNPAID'
  AND b.irisan_kind = 'IRISAN_CARRY'
  AND b.penalty = 0
  AND b.amount = x.old_amount;

DO $$
DECLARE
  v_remaining bigint;
  v_penalty bigint;
  v_diff bigint;
BEGIN
  WITH latest AS (
    SELECT DISTINCT ON (idpel, period) *
    FROM public.pitu_inquiry_audit
    ORDER BY idpel, period, last_queried_at DESC NULLS LAST
  )
  SELECT count(*) FILTER (WHERE a.provider_amount > b.amount),
         count(*) FILTER (WHERE b.penalty <> 0),
         count(*) FILTER (WHERE a.provider_amount IS NOT NULL AND a.provider_amount <> b.amount)
    INTO v_remaining, v_penalty, v_diff
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  LEFT JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.status = 'UNPAID'
    AND b.period = '202611'
    AND b.irisan_kind = 'IRISAN_CARRY';

  IF v_penalty <> 0 THEN
    RAISE EXCEPTION 'Masih ada % carry dengan penalty bukan 0', v_penalty;
  END IF;
  IF v_remaining <> 0 THEN
    RAISE EXCEPTION 'Masih ada % carry provider_amount > amount', v_remaining;
  END IF;
  IF v_diff <> 0 THEN
    RAISE EXCEPTION 'Masih ada % carry provider_amount <> amount', v_diff;
  END IF;

  RAISE NOTICE 'OK: carry amount = provider_amount untuk semua baris provider-confirmed; penalty 0';
END $$;

SELECT count(*) AS corrected_rows,
       sum(old_amount)::bigint AS old_amount_sum,
       sum(provider_amount)::bigint AS new_amount_sum,
       sum(diff)::bigint AS added_penalty
FROM public.billing_carry_amount_backup_20261121;

COMMIT;
