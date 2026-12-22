-- ============================================================================
-- KOREKSI TAGIHAN KOREKTIF 202611 — 2026-11-21
-- Status: BELUM DIJALANKAN (review dulu)
-- Target : reklasifikasi PREVENTIF -> KOREKTIF + denda resmi PLN
-- Aman   : IRISAN_CARRY tidak diubah penalty-nya (trigger immutable)
-- ============================================================================
-- Cara pakai:
--   1. Review seluruh isi file.
--   2. Jalankan di psql. Skrip berakhir dengan ROLLBACK (default aman).
--   3. Periksa hasil query verifikasi.
--   4. Jika sudah benar, ganti ROLLBACK menjadi COMMIT lalu jalankan ulang.
-- ============================================================================

BEGIN;

SELECT now() AS started_at;

-- ----------------------------------------------------------------------------
-- 1) BACKUP baris yang akan berubah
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
-- 2) REKLASIFIKASI PREVENTIF -> KOREKTIF
--    Aturan sama dengan categoryForPeriod(): cutoff tanggal 20 periode, WIB.
--    Tanpa whitelist biller; due_date tidak dipakai sebagai penentu.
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
-- 3) DENDA RESMI untuk KOREKTIF NORMAL (bukan IRISAN / IRISAN_CARRY)
--    Tabel denda PLN Mobile per daya.
--    Periode 202609 tidak disentuh (nilai denda master dipertahankan).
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
-- 4) VERIFIKASI
-- ----------------------------------------------------------------------------

-- 4a. Distribusi UNPAID setelah koreksi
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

-- 4b. Harus 0: tidak ada PREVENTIF UNPAID untuk periode <= 202611
SELECT count(*) AS preventif_unpaid
FROM public.billings
WHERE status = 'UNPAID'
  AND category = 'PREVENTIF'
  AND period <= '202611';

-- 4c. Harus 0: IRISAN_CARRY tetap tanpa denda
SELECT count(*) AS carry_with_penalty
FROM public.billings
WHERE period = '202611'
  AND status = 'UNPAID'
  AND irisan_kind = 'IRISAN_CARRY'
  AND penalty <> 0;

-- 4d. Harus 0: selisih denda KOREKTIF NORMAL vs tabel resmi
WITH latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  WHERE period IN ('202610', '202611')
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
),
j AS (
  SELECT b.period,
         b.id,
         b.amount,
         b.penalty,
         c.daya,
         a.provider_amount,
         CASE
           WHEN c.daya IN (450, 900) THEN 3000
           WHEN c.daya = 1300 THEN 5000
           WHEN c.daya = 2200 THEN 10000
           WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
           WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(ROUND(b.amount * 0.03), 75000)
           WHEN c.daya > 14000 THEN GREATEST(ROUND(b.amount * 0.03), 100000)
           ELSE 0
         END AS expected_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  LEFT JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.period IN ('202610', '202611')
    AND b.category = 'KOREKTIF'
    AND b.status = 'UNPAID'
    AND b.irisan_kind = 'NORMAL'
)
SELECT j.period,
       count(*) AS rows,
       count(*) FILTER (WHERE provider_amount > 0 AND amount <> provider_amount) AS amount_diff,
       count(*) FILTER (WHERE penalty <> expected_penalty) AS penalty_diff,
       sum(penalty - expected_penalty)::bigint AS penalty_net_diff
FROM j
GROUP BY 1
ORDER BY 1;

-- ----------------------------------------------------------------------------
-- 5) COMMIT / ROLLBACK
--    Default: ROLLBACK agar aman. Ganti menjadi COMMIT setelah verifikasi OK.
-- ----------------------------------------------------------------------------
ROLLBACK;
-- COMMIT;
