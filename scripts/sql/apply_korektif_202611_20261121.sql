-- ============================================================================
-- APPLY KOREKSI TAGIHAN KOREKTIF 202611 — 2026-11-21
-- Status: PRODUCTION APPLY (COMMIT)
-- Verifikasi gagal => RAISE EXCEPTION => transaksi rollback otomatis.
-- ============================================================================
\set ON_ERROR_STOP on

BEGIN;

SELECT now() AS started_at;

-- ----------------------------------------------------------------------------
-- 1) BACKUP
-- ----------------------------------------------------------------------------
DROP TABLE IF EXISTS public.billing_korektif_fix_backup_20261121;
CREATE TABLE public.billing_korektif_fix_backup_20261121 AS
SELECT b.id,
       b.period,
       b.category,
       b.status,
       b.irisan_kind,
       b.amount,
       b.admin_bank,
       b.penalty,
       b.due_date,
       b.updated_at
FROM public.billings b
WHERE b.status = 'UNPAID'
  AND b.period IN ('202610', '202611')
  AND (
        b.category = 'PREVENTIF'
        OR (b.category = 'KOREKTIF' AND b.irisan_kind = 'NORMAL')
      );

SELECT count(*) AS backup_rows
FROM public.billing_korektif_fix_backup_20261121;

-- ----------------------------------------------------------------------------
-- 2) REKLASIFIKASI PREVENTIF -> KOREKTIF (cutoff tanggal 20 periode, WIB)
-- ----------------------------------------------------------------------------
UPDATE public.billings b
SET category = 'KOREKTIF'
WHERE b.status = 'UNPAID'
  AND b.category = 'PREVENTIF'
  AND b.period IN ('202610', '202611')
  AND make_date(
        substring(b.period from 1 for 4)::int,
        substring(b.period from 5 for 2)::int,
        20
      ) < (now() AT TIME ZONE 'Asia/Jakarta')::date;

-- ----------------------------------------------------------------------------
-- 3) DENDA RESMI KOREKTIF NORMAL (IRISAN_CARRY tidak disentuh)
-- ----------------------------------------------------------------------------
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
SET penalty = t.new_penalty
FROM target t
WHERE b.id = t.id
  AND b.penalty IS DISTINCT FROM t.new_penalty;

-- ----------------------------------------------------------------------------
-- 4) VERIFIKASI (gagal => exception => rollback)
-- ----------------------------------------------------------------------------
DO $verify$
DECLARE
  v_bad bigint;
BEGIN
  -- 4a. Tidak boleh ada PREVENTIF UNPAID pada baris yang dikoreksi
  SELECT count(*) INTO v_bad
  FROM public.billings b
  JOIN public.billing_korektif_fix_backup_20261121 x ON x.id = b.id
  WHERE b.status = 'UNPAID'
    AND b.category = 'PREVENTIF'
    AND b.period <= '202611';
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL preventif_unpaid=%', v_bad;
  END IF;

  -- 4b. IRISAN_CARRY wajib tetap tanpa denda
  SELECT count(*) INTO v_bad
  FROM public.billings b
  JOIN public.billing_korektif_fix_backup_20261121 x ON x.id = b.id
  WHERE b.irisan_kind = 'IRISAN_CARRY'
    AND b.penalty <> 0;
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL carry_with_penalty=%', v_bad;
  END IF;

  -- 4c. Selisih denda KOREKTIF NORMAL vs tabel resmi harus 0
  WITH latest AS (
    SELECT DISTINCT ON (idpel, period) *
    FROM public.pitu_inquiry_audit
    WHERE period IN ('202610', '202611')
    ORDER BY idpel, period, last_queried_at DESC NULLS LAST
  ),
  j AS (
    SELECT b.id,
           b.penalty,
           CASE
             WHEN c.daya IN (450, 900) THEN 3000
             WHEN c.daya = 1300 THEN 5000
             WHEN c.daya = 2200 THEN 10000
             WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
             WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(ROUND(b.amount * 0.03), 75000)
             WHEN c.daya > 14000 THEN GREATEST(ROUND(b.amount * 0.03), 100000)
             ELSE b.penalty
           END AS expected_penalty
    FROM public.billings b
    JOIN public.billing_korektif_fix_backup_20261121 x ON x.id = b.id
    JOIN public.customers c ON c.id = b.customer_id
    WHERE b.status = 'UNPAID'
      AND b.category = 'KOREKTIF'
      AND b.irisan_kind = 'NORMAL'
  )
  SELECT count(*) INTO v_bad
  FROM j
  WHERE penalty <> expected_penalty;
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL penalty_diff=%', v_bad;
  END IF;

  -- 4d. Selisih nominal vs provider harus 0.
  --     Catatan: untuk sebagian baris setelah jatuh tempo, provider_amount
  --     sudah mencakup denda (mis. ALIH 535110617147: 12.411 + 3.000 = 15.411).
  --     Karena itu diff hanya dianggap sah bila amount TIDAK sama DAN
  --     amount + penalty juga TIDAK sama dengan provider_amount.
  WITH latest AS (
    SELECT DISTINCT ON (idpel, period) *
    FROM public.pitu_inquiry_audit
    WHERE period IN ('202610', '202611')
    ORDER BY idpel, period, last_queried_at DESC NULLS LAST
  )
  SELECT count(*) INTO v_bad
  FROM public.billings b
  JOIN public.billing_korektif_fix_backup_20261121 x ON x.id = b.id
  JOIN public.customers c ON c.id = b.customer_id
  LEFT JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.status = 'UNPAID'
    AND b.category = 'KOREKTIF'
    AND b.irisan_kind = 'NORMAL'
    AND a.provider_amount > 0
    AND b.amount <> a.provider_amount
    AND (b.amount + b.penalty) <> a.provider_amount;
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL amount_diff=%', v_bad;
  END IF;

  RAISE NOTICE 'VERIFY_OK semua pemeriksaan lulus';
END
$verify$;

-- ----------------------------------------------------------------------------
-- 5) RINGKASAN AKHIR
-- ----------------------------------------------------------------------------
SELECT b.period,
       b.category,
       b.irisan_kind,
       b.status,
       count(*) AS rows,
       sum(b.penalty)::bigint AS total_penalty,
       sum(b.total_amount)::bigint AS total_rptag
FROM public.billings b
WHERE b.period IN ('202610', '202611')
  AND b.status = 'UNPAID'
GROUP BY 1, 2, 3, 4
ORDER BY 1, 2, 3;

COMMIT;
