-- ============================================================================
-- PERBAIKAN AKHIR 202611 — 2026-11-21
-- 1) Backfill due_date untuk UNPAID NORMAL yang NULL (aturan tanggal 20).
-- 2) Koreksi denda KOREKTIF NORMAL 202610/202611 yang masih drift.
-- Aman: IRISAN_CARRY / IRISAN tidak disentuh.
-- ============================================================================
\set ON_ERROR_STOP on

BEGIN;

SELECT now() AS started_at;

-- 1) BACKUP
DROP TABLE IF EXISTS public.billing_duefix_backup_20261121;
CREATE TABLE public.billing_duefix_backup_20261121 AS
SELECT b.id, b.period, b.category, b.status, b.irisan_kind,
       b.amount, b.admin_bank, b.penalty, b.due_date, b.updated_at
FROM public.billings b
WHERE b.status = 'UNPAID'
  AND b.irisan_kind = 'NORMAL'
  AND b.period IN ('202610', '202611')
  AND (
        b.due_date IS NULL
        OR b.category = 'KOREKTIF'
      );

SELECT count(*) AS backup_rows
FROM public.billing_duefix_backup_20261121;

-- 2) BACKFILL due_date
UPDATE public.billings b
SET due_date = make_date(
        substring(b.period from 1 for 4)::int,
        substring(b.period from 5 for 2)::int,
        20
      ),
    updated_at = now()
WHERE b.status = 'UNPAID'
  AND b.irisan_kind = 'NORMAL'
  AND b.period IN ('202610', '202611')
  AND b.due_date IS NULL;

-- 3) KOREKSI DENDA KOREKTIF NORMAL
WITH target AS (
  SELECT b.id,
         CASE
           WHEN c.daya IN (450, 900) THEN 3000
           WHEN c.daya = 1300 THEN 5000
           WHEN c.daya = 2200 THEN 10000
           WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
           WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(ROUND(b.amount * 0.03), 75000)
           WHEN c.daya > 14000 THEN GREATEST(ROUND(b.amount * 0.03), 100000)
           ELSE b.penalty
         END AS new_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  WHERE b.status = 'UNPAID'
    AND b.category = 'KOREKTIF'
    AND b.irisan_kind = 'NORMAL'
    AND b.period IN ('202610', '202611')
)
UPDATE public.billings b
SET penalty = t.new_penalty,
    updated_at = now()
FROM target t
WHERE b.id = t.id
  AND b.penalty IS DISTINCT FROM t.new_penalty;

-- 4) VERIFIKASI
DO $verify$
DECLARE
  v_bad bigint;
BEGIN
  SELECT count(*) INTO v_bad
  FROM public.billings
  WHERE status = 'UNPAID'
    AND irisan_kind = 'NORMAL'
    AND period IN ('202610', '202611')
    AND due_date IS NULL;
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL due_date_null=%', v_bad;
  END IF;

  WITH j AS (
    SELECT b.penalty,
           CASE
             WHEN c.daya IN (450, 900) THEN 3000
             WHEN c.daya = 1300 THEN 5000
             WHEN c.daya = 2200 THEN 10000
             WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
             WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(ROUND(b.amount * 0.03), 75000)
             WHEN c.daya > 14000 THEN GREATEST(ROUND(b.amount * 0.03), 100000)
             ELSE b.penalty
           END AS expected
    FROM public.billings b
    JOIN public.customers c ON c.id = b.customer_id
    WHERE b.status = 'UNPAID'
      AND b.category = 'KOREKTIF'
      AND b.irisan_kind = 'NORMAL'
      AND b.period IN ('202610', '202611')
  )
  SELECT count(*) INTO v_bad FROM j WHERE penalty <> expected;
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL penalty_diff=%', v_bad;
  END IF;

  SELECT count(*) INTO v_bad
  FROM public.billings
  WHERE status = 'UNPAID'
    AND irisan_kind = 'IRISAN_CARRY'
    AND penalty <> 0;
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL carry_penalty=%', v_bad;
  END IF;

  RAISE NOTICE 'VERIFY_OK due_date + penalty';
END
$verify$;

-- 5) RINGKASAN
SELECT period, category, irisan_kind, count(*) AS rows,
       count(*) FILTER (WHERE due_date IS NULL) AS due_null,
       sum(penalty)::bigint AS total_penalty,
       sum(total_amount)::bigint AS total_rptag
FROM public.billings
WHERE status = 'UNPAID' AND period IN ('202610', '202611')
GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;

COMMIT;
