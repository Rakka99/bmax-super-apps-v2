-- ============================================================================
-- fix_consolidated_overlap_20261121.sql
--
-- Tujuan:
--   Menutup billing periode lama yang SUDAH tercakup dalam RPTAG konsolidasi
--   (provider_period_raw berisi 2/3 bulan) agar tagihan aplikasi tidak
--   menghitung periode yang sama dua kali.
--
-- Dasar bukti:
--   - provider_period_raw pada pitu_inquiry_audit memuat bulan-bulan yang
--     dicakup RPTAG, mis. "OKT26,NOV26" atau "SEP 2026 - OKT 2026 (2 Bulan)".
--   - amount + penalty baris konsolidasi = provider_amount.
--   - Baris lama yang periodenya termasuk dalam raw tersebut masih UNPAID.
--
-- Tindakan:
--   1) Backup seluruh pasangan baris konsolidasi -> baris lama.
--   2) Tutup baris lama: status PAID, amount/penalty/admin_bank = 0.
--      (Tidak ada payment pada baris-baris ini; sudah diverifikasi.)
--   3) Hapus notifikasi BILLING_PAID yang otomatis dibuat trigger.
--   4) Tutup retry queue yang masih PENDING/DEAD untuk baris lama.
--   5) 535111234366: REVIEW -> IRISAN_MURNI, amount = provider_amount 33.594,
--      penalty = 0 (dua baris lama 202609/202610 ditutup).
--   6) Beberapa duplikat historis yang tidak punya raw konsolidasi:
--      - 535110627967/202609, 535110837722/202609, 535113348346/202609:
--        duplikat dari 202610 PAID dengan nominal identik.
--      - 535111257607/202610: duplikat tanpa bukti provider dari 202609 VALID.
--
-- Catatan:
--   - Carry TIDAK disentuh di sini. provider_period_raw carry hanya NOV26
--     (satu bulan), sehingga baris lama bukan bagian dari RPTAG carry.
--   - Semua perubahan dapat di-rollback dari
--     public.billing_consolidated_overlap_backup_20261121.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_consolidated_overlap_backup_20261121 (
  id bigserial PRIMARY KEY,
  current_billing_id uuid,
  prior_billing_id uuid NOT NULL,
  customer_id uuid,
  id_pelanggan text,
  current_period text,
  current_status text,
  current_category text,
  current_irisan_kind text,
  current_amount numeric,
  current_penalty numeric,
  provider_amount numeric,
  provider_period_raw text,
  prior_period text,
  prior_status text,
  prior_category text,
  prior_irisan_kind text,
  prior_amount numeric,
  prior_penalty numeric,
  prior_admin_bank numeric,
  reason text NOT NULL,
  captured_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (current_billing_id, prior_billing_id, reason)
);

-- ---------------------------------------------------------------------------
-- 1. Mapping otomatis: baris lama yang periodenya termasuk raw konsolidasi.
-- ---------------------------------------------------------------------------
WITH months(mon, num) AS (VALUES
  ('JAN','01'),('FEB','02'),('MAR','03'),('APR','04'),('MEI','05'),('JUN','06'),
  ('JUL','07'),('AGU','08'),('SEP','09'),('OKT','10'),('NOV','11'),('DES','12')
),
latest AS (
  SELECT DISTINCT ON (idpel, period) *
  FROM public.pitu_inquiry_audit
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
),
parsed AS (
  SELECT a.idpel, a.period, a.provider_amount, a.provider_period_raw,
         array_agg(DISTINCT format(
           '%s%s',
           CASE WHEN length(m[2]) = 2 THEN '20' || m[2] ELSE m[2] END,
           months.num
         )) AS provider_periods
  FROM latest a
  CROSS JOIN LATERAL regexp_matches(
    coalesce(a.provider_period_raw, ''),
    '([A-Z]{3})\s*(\d{2,4})',
    'g'
  ) m
  JOIN months ON months.mon = m[1]
  WHERE a.period IN ('202609','202610','202611')
  GROUP BY 1,2,3,4
),
target AS (
  SELECT b.id, b.customer_id, c.id_pelanggan, b.period, b.status,
         b.category, b.irisan_kind, b.amount, b.penalty,
         p.provider_amount, p.provider_period_raw, p.provider_periods
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN parsed p ON p.idpel = c.id_pelanggan AND p.period = b.period
  WHERE b.period IN ('202609','202610','202611')
)
INSERT INTO public.billing_consolidated_overlap_backup_20261121 (
  current_billing_id, prior_billing_id, customer_id, id_pelanggan,
  current_period, current_status, current_category, current_irisan_kind,
  current_amount, current_penalty, provider_amount, provider_period_raw,
  prior_period, prior_status, prior_category, prior_irisan_kind,
  prior_amount, prior_penalty, prior_admin_bank, reason
)
SELECT t.id, prev.id, t.customer_id, t.id_pelanggan,
       t.period, t.status, t.category, t.irisan_kind,
       t.amount, t.penalty, t.provider_amount, t.provider_period_raw,
       prev.period, prev.status, prev.category, prev.irisan_kind,
       prev.amount, prev.penalty, prev.admin_bank,
       'INCLUDED_IN_CONSOLIDATED_PERIOD'
FROM target t
JOIN public.billings prev
  ON prev.customer_id = t.customer_id
 AND prev.period = ANY (t.provider_periods)
 AND prev.period < t.period
 AND prev.period >= '202601'
 AND prev.status = 'UNPAID'
ON CONFLICT (current_billing_id, prior_billing_id, reason) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 2. Duplikat historis tanpa raw konsolidasi.
-- ---------------------------------------------------------------------------
INSERT INTO public.billing_consolidated_overlap_backup_20261121 (
  current_billing_id, prior_billing_id, customer_id, id_pelanggan,
  current_period, current_status, current_category, current_irisan_kind,
  current_amount, current_penalty, provider_amount, provider_period_raw,
  prior_period, prior_status, prior_category, prior_irisan_kind,
  prior_amount, prior_penalty, prior_admin_bank, reason
)
SELECT b.id, b.id, b.customer_id, c.id_pelanggan,
       b.period, b.status, b.category, b.irisan_kind,
       b.amount, b.penalty, NULL, NULL,
       b.period, b.status, b.category, b.irisan_kind,
       b.amount, b.penalty, b.admin_bank,
       x.reason
FROM (VALUES
  ('535110627967','202609','SUPERSEDED_BY_202610_PAID'),
  ('535110837722','202609','SUPERSEDED_BY_202610_PAID'),
  ('535113348346','202609','SUPERSEDED_BY_202610_PAID'),
  ('535111257607','202610','DUPLICATE_UNCONFIRMED_OF_202609_VALID')
) AS x(idpel, period, reason)
JOIN public.customers c ON c.id_pelanggan = x.idpel
JOIN public.billings b ON b.customer_id = c.id AND b.period = x.period
WHERE b.status = 'UNPAID'
ON CONFLICT (current_billing_id, prior_billing_id, reason) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 3. Tutup baris lama.
-- ---------------------------------------------------------------------------
UPDATE public.billings b
SET status = 'PAID',
    amount = 0,
    penalty = 0,
    admin_bank = 0
WHERE b.id IN (
  SELECT DISTINCT prior_billing_id
  FROM public.billing_consolidated_overlap_backup_20261121
)
AND b.status = 'UNPAID';

-- Hapus notifikasi "Tagihan Lunas" yang dibuat otomatis untuk penutupan ini.
DELETE FROM public.user_notifications un
WHERE un.type = 'BILLING_PAID'
  AND un.entity_type = 'BILLING'
  AND un.entity_id IN (
    SELECT DISTINCT prior_billing_id
    FROM public.billing_consolidated_overlap_backup_20261121
  );

-- Hentikan retry queue yang masih aktif untuk baris yang sudah ditutup.
UPDATE public.pitu_sync_retry_queue q
SET status = 'DONE',
    last_error_message = 'Superseded by consolidated provider billing (2026-11-21)',
    updated_at = now()
WHERE q.billing_id IN (
  SELECT DISTINCT prior_billing_id
  FROM public.billing_consolidated_overlap_backup_20261121
)
AND q.status IN ('PENDING','DEAD');

-- ---------------------------------------------------------------------------
-- 4. 535111234366: REVIEW -> MURNI kanonik.
-- ---------------------------------------------------------------------------
UPDATE public.billings b
SET irisan_kind = 'IRISAN_MURNI',
    amount = 33594,
    penalty = 0,
    admin_bank = 0
FROM public.customers c
WHERE c.id = b.customer_id
  AND c.id_pelanggan = '535111234366'
  AND b.period = '202611'
  AND b.status = 'UNPAID';

-- ---------------------------------------------------------------------------
-- 5. Verifikasi dan assertion.
-- ---------------------------------------------------------------------------
DO $$
DECLARE
  v_links bigint;
  v_distinct bigint;
  v_remaining bigint;
  v_review record;
  v_bad bigint;
BEGIN
  SELECT count(*), count(DISTINCT prior_billing_id)
    INTO v_links, v_distinct
  FROM public.billing_consolidated_overlap_backup_20261121;

  SELECT count(*)
    INTO v_remaining
  FROM public.billing_consolidated_overlap_backup_20261121 x
  JOIN public.billings b ON b.id = x.prior_billing_id
  WHERE b.status <> 'PAID';

  SELECT b.irisan_kind, b.amount, b.penalty, b.admin_bank
    INTO v_review
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  WHERE c.id_pelanggan = '535111234366' AND b.period = '202611';

  -- Tidak boleh ada baris lama yang masih UNPAID.
  IF v_remaining <> 0 THEN
    RAISE EXCEPTION 'Masih ada % baris lama yang belum PAID', v_remaining;
  END IF;

  -- 535111234366 harus kanonik.
  IF v_review.irisan_kind <> 'IRISAN_MURNI'
     OR v_review.amount <> 33594
     OR v_review.penalty <> 0
     OR v_review.admin_bank <> 0 THEN
    RAISE EXCEPTION '535111234366 tidak kanonik: %', v_review;
  END IF;

  -- Tidak boleh ada lagi baris lama UNPAID yang tercakup raw konsolidasi.
  WITH months(mon, num) AS (VALUES
    ('JAN','01'),('FEB','02'),('MAR','03'),('APR','04'),('MEI','05'),('JUN','06'),
    ('JUL','07'),('AGU','08'),('SEP','09'),('OKT','10'),('NOV','11'),('DES','12')
  ),
  latest AS (
    SELECT DISTINCT ON (idpel, period) *
    FROM public.pitu_inquiry_audit
    ORDER BY idpel, period, last_queried_at DESC NULLS LAST
  ),
  parsed AS (
    SELECT a.idpel, a.period,
           array_agg(DISTINCT format(
             '%s%s',
             CASE WHEN length(m[2]) = 2 THEN '20' || m[2] ELSE m[2] END,
             months.num
           )) AS provider_periods
    FROM latest a
    CROSS JOIN LATERAL regexp_matches(
      coalesce(a.provider_period_raw, ''),
      '([A-Z]{3})\s*(\d{2,4})',
      'g'
    ) m
    JOIN months ON months.mon = m[1]
    WHERE a.period IN ('202609','202610','202611')
    GROUP BY 1,2
  )
  SELECT count(*)
    INTO v_bad
  FROM public.billings cur
  JOIN public.customers c ON c.id = cur.customer_id
  JOIN parsed p ON p.idpel = c.id_pelanggan AND p.period = cur.period
  JOIN public.billings prev
    ON prev.customer_id = cur.customer_id
   AND prev.period = ANY (p.provider_periods)
   AND prev.period < cur.period
   AND prev.period >= '202601'
   AND prev.status = 'UNPAID'
  WHERE cur.period IN ('202609','202610','202611')
    AND cur.status = 'UNPAID';

  IF v_bad <> 0 THEN
    RAISE EXCEPTION 'Masih ada % pasangan konsolidasi -> baris lama UNPAID', v_bad;
  END IF;

  RAISE NOTICE 'OK: links=% distinct_prior=% remaining_unpaid=0 review=535111234366 MURNI 33594/0', v_links, v_distinct;
END $$;

-- Ringkasan sebelum commit.
SELECT reason, count(*) AS links, count(DISTINCT prior_billing_id) AS distinct_rows,
       sum(prior_amount + prior_penalty)::bigint AS prior_total
FROM public.billing_consolidated_overlap_backup_20261121
GROUP BY reason ORDER BY reason;

SELECT b.period, b.status, b.category, b.irisan_kind, count(*) AS rows,
       sum(b.amount)::bigint AS amount_sum, sum(b.penalty)::bigint AS penalty_sum
FROM public.billings b
WHERE b.period IN ('202609','202610','202611')
  AND b.customer_id IN (
    SELECT DISTINCT customer_id
    FROM public.billing_consolidated_overlap_backup_20261121
  )
GROUP BY 1,2,3,4 ORDER BY 1,2,3,4;

COMMIT;
