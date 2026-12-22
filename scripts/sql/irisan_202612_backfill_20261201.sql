-- Backfill aman IRISAN_MURNI 202612
-- 1) Insert 2/3-bulan consolidated dari audit ke billing 202612 (IRISAN_MURNI).
-- 2) Tutup baris NORMAL UNPAID bulan sebelumnya yang tercakup (amount 0 / PAID)
--    agar tidak dihitung dua kali. Baris CARRY/MURNI/PAID tidak disentuh.
-- 3) Simpan backup + daftar review; rollback total bila verifikasi gagal.
BEGIN;

CREATE TEMP TABLE tmp_irisan_202612_targets ON COMMIT DROP AS
WITH cons AS (
  SELECT DISTINCT ON (a.idpel)
         a.idpel,
         a.provider_amount,
         a.provider_period_raw,
         a.provider_reference,
         CASE
           WHEN a.provider_period_raw ~* '3[[:space:]]*bulan'
             OR a.provider_period_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}$'
           THEN 3
           ELSE 2
         END AS months
  FROM public.pitu_inquiry_audit a
  WHERE a.period = '202612'
    AND a.provider_reason = 'PROVIDER_CONSOLIDATED_PERIOD'
    AND a.metadata->>'normalized_provider_period' = '202612'
    AND a.provider_status = 'SUCCESS'
    AND a.provider_amount IS NOT NULL
    AND a.provider_amount > 0
    AND (
      a.provider_period_raw ~* '(2|3)[[:space:]]*bulan'
      OR a.provider_period_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}(,[A-Z]{3}[0-9]{2})?$'
    )
  ORDER BY a.idpel, a.last_queried_at DESC NULLS LAST
)
SELECT c.id AS customer_id,
       c.id_pelanggan,
       c.biller_id,
       c.ulp_id,
       c.rbm_code,
       a.provider_amount,
       a.provider_period_raw,
       a.provider_reference,
       a.months
FROM cons a
JOIN public.customers c ON c.id_pelanggan = a.idpel;

DROP TABLE IF EXISTS private.billings_irisan_202612_backfill_targets;
CREATE TABLE private.billings_irisan_202612_backfill_targets AS
SELECT * FROM tmp_irisan_202612_targets;

INSERT INTO public.billings (
  customer_id, period, amount, admin_bank, status, category, due_date,
  biller_id, ulp_id, created_at, updated_at, source, external_reference,
  synced_at, penalty, rbm_code,
  nominal_status, nominal_source, nominal_checked_at, irisan_kind, version
)
SELECT t.customer_id, '202612', t.provider_amount, 0, 'UNPAID', 'IRISAN', NULL,
       t.biller_id, t.ulp_id, now(), now(), 'API', 'PITU-202612-' || t.id_pelanggan,
       now(), 0, t.rbm_code,
       'AVAILABLE', 'PITU_PROVIDER', now(), 'IRISAN_MURNI', 1
FROM tmp_irisan_202612_targets t
WHERE NOT EXISTS (
  SELECT 1 FROM public.billings b
  WHERE b.customer_id = t.customer_id AND b.period = '202612'
)
ON CONFLICT (customer_id, period) DO NOTHING;

CREATE TABLE IF NOT EXISTS private.billings_irisan_202612_backfill_prev (
  billing_id uuid PRIMARY KEY,
  customer_id uuid NOT NULL,
  idpel text,
  period text NOT NULL,
  status text,
  amount numeric,
  admin_bank numeric,
  penalty numeric,
  category text,
  irisan_kind text,
  version bigint,
  captured_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO private.billings_irisan_202612_backfill_prev (
  billing_id, customer_id, idpel, period, status, amount, admin_bank,
  penalty, category, irisan_kind, version
)
SELECT b.id, b.customer_id, t.id_pelanggan, b.period, b.status, b.amount,
       b.admin_bank, b.penalty, b.category, b.irisan_kind, b.version
FROM tmp_irisan_202612_targets t
JOIN public.billings b ON b.customer_id = t.customer_id
WHERE b.status = 'UNPAID'
  AND b.amount > 0
  AND b.irisan_kind = 'NORMAL'
  AND (
    b.period = '202611'
    OR (t.months = 3 AND b.period = '202610')
  )
  AND NOT EXISTS (
    SELECT 1 FROM public.payments p
    WHERE p.billing_id = b.id AND p.status = 'PAID'
  )
ON CONFLICT (billing_id) DO NOTHING;

-- Review dibuat SEBELUM update agar status lama terekam.
DROP TABLE IF EXISTS private.billings_irisan_202612_review;
CREATE TABLE private.billings_irisan_202612_review AS
SELECT t.id_pelanggan,
       t.customer_id,
       t.biller_id,
       t.provider_amount,
       t.provider_period_raw,
       b11.status AS prev_status,
       b11.amount AS prev_amount,
       b11.irisan_kind AS prev_kind,
       b11.category AS prev_category,
       b10.status AS prev2_status,
       b10.amount AS prev2_amount,
       b10.irisan_kind AS prev2_kind,
       b10.category AS prev2_category,
       now() AS captured_at
FROM tmp_irisan_202612_targets t
LEFT JOIN public.billings b11
  ON b11.customer_id = t.customer_id AND b11.period = '202611'
LEFT JOIN public.billings b10
  ON b10.customer_id = t.customer_id AND b10.period = '202610'
WHERE b11.id IS NULL
   OR b11.status = 'PAID'
   OR coalesce(b11.irisan_kind, '') <> 'NORMAL'
   OR (
     t.months = 3
     AND (
       b10.id IS NULL
       OR b10.status = 'PAID'
       OR coalesce(b10.irisan_kind, '') <> 'NORMAL'
     )
   );

UPDATE public.billings b
SET amount = 0,
    admin_bank = 0,
    penalty = 0,
    status = 'PAID',
    nominal_status = 'AVAILABLE',
    nominal_source = 'IRISAN_CONSOLIDATED_202612',
    nominal_checked_at = now(),
    synced_at = now(),
    updated_at = now(),
    version = coalesce(b.version, 1) + 1
FROM private.billings_irisan_202612_backfill_prev p
WHERE b.id = p.billing_id
  AND b.status = 'UNPAID'
  AND b.amount > 0
  AND b.irisan_kind = 'NORMAL';

DO $$
DECLARE
  v_targets bigint;
  v_inserted bigint;
  v_missing bigint;
  v_amount_mismatch bigint;
  v_prev_backup bigint;
  v_zeroed bigint;
  v_review bigint;
  v_prev_normal_left bigint;
BEGIN
  SELECT count(*) INTO v_targets FROM tmp_irisan_202612_targets;

  SELECT count(*) INTO v_inserted
  FROM tmp_irisan_202612_targets t
  JOIN public.billings b
    ON b.customer_id = t.customer_id AND b.period = '202612'
  WHERE b.irisan_kind = 'IRISAN_MURNI' AND b.category = 'IRISAN';

  SELECT count(*) INTO v_missing
  FROM tmp_irisan_202612_targets t
  WHERE NOT EXISTS (
    SELECT 1 FROM public.billings b
    WHERE b.customer_id = t.customer_id
      AND b.period = '202612'
      AND b.irisan_kind = 'IRISAN_MURNI'
      AND b.category = 'IRISAN'
  );

  SELECT count(*) INTO v_amount_mismatch
  FROM tmp_irisan_202612_targets t
  JOIN public.billings b
    ON b.customer_id = t.customer_id AND b.period = '202612'
  WHERE b.irisan_kind = 'IRISAN_MURNI'
    AND abs(b.amount - t.provider_amount) > 0.01;

  SELECT count(*) INTO v_prev_backup
  FROM private.billings_irisan_202612_backfill_prev;

  SELECT count(*) INTO v_zeroed
  FROM public.billings b
  JOIN private.billings_irisan_202612_backfill_prev p ON p.billing_id = b.id
  WHERE b.status = 'PAID'
    AND b.amount = 0
    AND b.penalty = 0
    AND b.nominal_source = 'IRISAN_CONSOLIDATED_202612';

  SELECT count(*) INTO v_review
  FROM private.billings_irisan_202612_review;

  SELECT count(*) INTO v_prev_normal_left
  FROM tmp_irisan_202612_targets t
  JOIN public.billings b ON b.customer_id = t.customer_id
  WHERE b.status = 'UNPAID'
    AND b.amount > 0
    AND b.irisan_kind = 'NORMAL'
    AND (b.period = '202611' OR (t.months = 3 AND b.period = '202610'));

  RAISE NOTICE 'IRISAN backfill: targets=%, inserted=%, missing=%, amount_mismatch=%, prev_backup=%, zeroed=%, review=%, prev_normal_left=%',
    v_targets, v_inserted, v_missing, v_amount_mismatch, v_prev_backup, v_zeroed, v_review, v_prev_normal_left;

  IF v_missing > 0 THEN
    RAISE EXCEPTION 'backfill gagal: % target belum menjadi IRISAN_MURNI', v_missing;
  END IF;
  IF v_amount_mismatch > 0 THEN
    RAISE EXCEPTION 'backfill gagal: % target amount tidak sama dengan provider_amount', v_amount_mismatch;
  END IF;
  IF v_prev_normal_left > 0 THEN
    RAISE EXCEPTION 'backfill gagal: % baris NORMAL UNPAID sebelumnya masih tersisa', v_prev_normal_left;
  END IF;
END $$;

COMMIT;
