-- ============================================================================
-- REKONSILIASI 3 BARIS PROVIDER-PAID — 2026-11-21
-- Provider (PITU) menyatakan PAID, tetapi baris lokal masih UNPAID karena
-- benturan versi saat transaksi koreksi. Nominal lokal dipertahankan.
-- ============================================================================
\set ON_ERROR_STOP on

BEGIN;

DROP TABLE IF EXISTS public.billing_paid_reconcile_backup_20261121;
CREATE TABLE public.billing_paid_reconcile_backup_20261121 AS
SELECT id, status, category, amount, admin_bank, penalty, due_date,
       nominal_status, nominal_source, version, updated_at
FROM public.billings
WHERE id IN (
  '1a96a91a-5eda-4717-b5dd-9a24bc8641b5',
  '1519a9b6-2242-4380-aafd-4e59c1d71396',
  'c9f907e7-7fcf-4819-80b3-25582033ed43'
);

SELECT count(*) AS backup_rows
FROM public.billing_paid_reconcile_backup_20261121;

DO $do$
DECLARE
  rec record;
  v_version bigint;
  r jsonb;
BEGIN
  FOR rec IN
    SELECT id FROM public.billings
    WHERE id IN (
      '1a96a91a-5eda-4717-b5dd-9a24bc8641b5',
      '1519a9b6-2242-4380-aafd-4e59c1d71396',
      'c9f907e7-7fcf-4819-80b3-25582033ed43'
    )
    FOR UPDATE
  LOOP
    SELECT version INTO v_version FROM public.billings WHERE id = rec.id;

    SELECT public.apply_billing_write(
      p_billing_id := rec.id,
      p_expected_version := v_version,
      p_patch := jsonb_build_object(
        'status', 'PAID',
        'penalty', 0,
        'nominal_status', 'AVAILABLE',
        'nominal_source', 'EXISTING_BILLING',
        'nominal_checked_at', now(),
        'synced_at', now()
      ),
      p_writer := 'ADMIN',
      p_job_id := NULL,
      p_reason := 'MANUAL_PAID_RECONCILIATION',
      p_allow_paid_override := false
    ) INTO r;

    IF NOT coalesce((r->>'ok')::boolean, false) THEN
      RAISE EXCEPTION 'RECONCILE_FAIL id=% code=% message=%',
        rec.id, r->>'code', r->>'message';
    END IF;
  END LOOP;
END
$do$;

-- Verifikasi
DO $verify$
DECLARE
  v_bad bigint;
BEGIN
  SELECT count(*) INTO v_bad
  FROM public.billings
  WHERE id IN (
    '1a96a91a-5eda-4717-b5dd-9a24bc8641b5',
    '1519a9b6-2242-4380-aafd-4e59c1d71396',
    'c9f907e7-7fcf-4819-80b3-25582033ed43'
  )
  AND (status <> 'PAID' OR penalty <> 0 OR nominal_status <> 'AVAILABLE');
  IF v_bad > 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL paid_reconcile=%', v_bad;
  END IF;

  RAISE NOTICE 'VERIFY_OK paid reconciliation';
END
$verify$;

SELECT b.id, c.id_pelanggan, b.status, b.category, b.amount, b.penalty,
       b.nominal_status, b.nominal_source, b.due_date
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
WHERE b.id IN (
  '1a96a91a-5eda-4717-b5dd-9a24bc8641b5',
  '1519a9b6-2242-4380-aafd-4e59c1d71396',
  'c9f907e7-7fcf-4819-80b3-25582033ed43'
)
ORDER BY c.id_pelanggan;

COMMIT;
