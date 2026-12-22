-- ============================================================================
-- close_carry_bill_already_paid_20261122.sql
--
-- Tujuan:
--   Menutup 283 baris IRISAN_CARRY 202611 yang provider nyatakan
--   BILL_ALREADY_PAID ("Tagihan sudah dibayar atau tidak tersedia").
--
-- Bukti:
--   - Worker log 30 jam: 283/283 kandidat memiliki classification
--     PAID_CONFIRMED pada percobaan terakhir (dua panggilan provider berurutan,
--     karena jalur PAID selalu dikonfirmasi sekali dengan cache bypass).
--   - Sampel langsung 20 IDPEL (8 REJECTED + 11 ERROR + 1 awal) semuanya
--     mengembalikan HTTP 200 SUCCESS / BILL_ALREADY_PAID.
--   - Bukti per baris disimpan di billing_carry_paid_evidence_20261122.
--
-- Tindakan:
--   - Audit diubah ke PAID_NO_AMOUNT / BILL_ALREADY_PAID agar job 30 (dulu 27)
--     juga mengenali baris ini sebagai provider-paid.
--   - Billing ditutup PAID + irisan_kind NORMAL; amount/penalty/admin tetap
--     (amount historis dipertahankan, penalty carry tetap 0).
--   - Notifikasi BILLING_PAID hasil closure administratif dihapus.
--   - Retry queue DEAD/PENDING ditutup DONE.
--
-- Backup: billing_carry_paid_close_20261122
-- ============================================================================

\set ON_ERROR_STOP on
\pset pager off

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_carry_paid_close_20261122 (
  billing_id uuid PRIMARY KEY,
  customer_id uuid,
  id_pelanggan text,
  period text,
  old_status text,
  old_category text,
  old_irisan_kind text,
  old_amount numeric,
  old_penalty numeric,
  old_admin_bank numeric,
  evidence_code text,
  evidence_source text,
  evidence_checked_at timestamptz,
  action text NOT NULL,
  captured_at timestamptz NOT NULL DEFAULT now()
);

WITH candidates AS (
  SELECT v.billing_id, v.id_pelanggan, v.period
  FROM public.billing_carry_paid_candidates_20261122 v
  JOIN public.billing_carry_paid_evidence_20261122 e
    ON e.idpel = v.id_pelanggan
   AND e.period = v.period
  WHERE e.provider_code = 'BILL_ALREADY_PAID'
)
INSERT INTO public.billing_carry_paid_close_20261122 (
  billing_id, customer_id, id_pelanggan, period,
  old_status, old_category, old_irisan_kind,
  old_amount, old_penalty, old_admin_bank,
  evidence_code, evidence_source, evidence_checked_at, action
)
SELECT b.id, b.customer_id, c.id_pelanggan, b.period,
       b.status, b.category, b.irisan_kind,
       b.amount, b.penalty, b.admin_bank,
       e.provider_code, e.source, e.worker_checked_at,
       'CLOSE_CARRY_BILL_ALREADY_PAID'
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN candidates k ON k.billing_id = b.id
JOIN public.billing_carry_paid_evidence_20261122 e
  ON e.idpel = c.id_pelanggan AND e.period = b.period
WHERE b.status = 'UNPAID'
  AND b.irisan_kind = 'IRISAN_CARRY'
  AND NOT EXISTS (
    SELECT 1 FROM public.pitu_inquiry_audit a
    WHERE a.idpel = c.id_pelanggan
      AND a.period = b.period
      AND a.provider_amount IS NOT NULL
  )
ON CONFLICT (billing_id) DO NOTHING;

DO $$
DECLARE
  v_count bigint;
  v_amount numeric;
BEGIN
  SELECT count(*), coalesce(sum(old_amount), 0)
    INTO v_count, v_amount
  FROM public.billing_carry_paid_close_20261122;
  IF v_count = 0 THEN
    RAISE EXCEPTION 'Tidak ada carry BILL_ALREADY_PAID yang perlu ditutup';
  END IF;
  RAISE NOTICE 'Carry BILL_ALREADY_PAID rows: %, amount: %', v_count, v_amount;
END $$;

-- Audit menjadi bukti provider-paid yang dikenali job 30 (dulu 27).
UPDATE public.pitu_inquiry_audit a
SET validation_status = 'PAID_NO_AMOUNT',
    provider_status = 'SUCCESS',
    provider_reason = 'BILL_ALREADY_PAID',
    last_queried_at = coalesce(e.worker_checked_at, e.queried_at, now()),
    metadata = coalesce(a.metadata, '{}'::jsonb) || jsonb_build_object(
      'evidence_source', coalesce(e.source, 'WORKER_LOG'),
      'evidence_code', e.provider_code,
      'evidence_checked_at', e.worker_checked_at,
      'closed_by', 'billing_carry_paid_close_20261122'
    )
FROM public.billing_carry_paid_close_20261122 x
JOIN public.billing_carry_paid_evidence_20261122 e
  ON e.idpel = x.id_pelanggan AND e.period = x.period
WHERE a.idpel = x.id_pelanggan
  AND a.period = x.period;

-- Tutup carry; amount/penalty/admin historis tidak diubah.
SET LOCAL bmax.allow_carry_provider_paid_close = 'on';

UPDATE public.billings b
SET status = 'PAID',
    irisan_kind = 'NORMAL',
    updated_at = now()
FROM public.billing_carry_paid_close_20261122 x
WHERE b.id = x.billing_id
  AND b.status = 'UNPAID'
  AND b.irisan_kind = 'IRISAN_CARRY';

-- Closure administratif: hapus notifikasi "Tagihan Lunas" yang terlanjur dibuat.
DELETE FROM public.user_notifications un
WHERE un.type = 'BILLING_PAID'
  AND un.entity_type = 'BILLING'
  AND un.entity_id IN (
    SELECT billing_id FROM public.billing_carry_paid_close_20261122
  );

-- Hentikan retry queue untuk baris yang sudah ditutup.
UPDATE public.pitu_sync_retry_queue q
SET status = 'DONE',
    last_error_message = 'Provider-confirmed BILL_ALREADY_PAID closure (2026-11-22)',
    updated_at = now()
WHERE q.billing_id IN (
  SELECT billing_id FROM public.billing_carry_paid_close_20261122
)
AND q.status IN ('PENDING', 'DEAD');

DO $$
DECLARE
  v_backup bigint;
  v_still_unpaid bigint;
  v_bad_penalty bigint;
  v_remaining bigint;
  v_paid bigint;
  v_amount numeric;
BEGIN
  SELECT count(*) INTO v_backup FROM public.billing_carry_paid_close_20261122;

  SELECT count(*) INTO v_still_unpaid
  FROM public.billings b
  JOIN public.billing_carry_paid_close_20261122 x ON x.billing_id = b.id
  WHERE b.status = 'UNPAID' OR b.irisan_kind = 'IRISAN_CARRY';

  SELECT count(*) INTO v_bad_penalty
  FROM public.billings b
  JOIN public.billing_carry_paid_close_20261122 x ON x.billing_id = b.id
  WHERE coalesce(b.penalty, 0) <> 0;

  SELECT count(*) INTO v_remaining
  FROM public.billing_carry_paid_candidates_20261122;

  SELECT count(*), coalesce(sum(b.amount), 0)
    INTO v_paid, v_amount
  FROM public.billings b
  JOIN public.billing_carry_paid_close_20261122 x ON x.billing_id = b.id
  WHERE b.status = 'PAID';

  RAISE NOTICE 'backup=%, paid=%, amount=%, still_unpaid_carry=%, bad_penalty=%, remaining_candidates=%',
    v_backup, v_paid, v_amount, v_still_unpaid, v_bad_penalty, v_remaining;

  IF v_still_unpaid <> 0 THEN
    RAISE EXCEPTION 'Masih ada baris backup yang UNPAID/IRISAN_CARRY: %', v_still_unpaid;
  END IF;
  IF v_bad_penalty <> 0 THEN
    RAISE EXCEPTION 'Baris tertutup masih memiliki penalty: %', v_bad_penalty;
  END IF;
END $$;

COMMIT;

-- Ringkasan sesudah commit.
SELECT count(*) AS closed_rows,
       sum(old_amount) AS closed_amount,
       sum(old_penalty) AS closed_penalty
FROM public.billing_carry_paid_close_20261122;

WITH carry AS (
  SELECT b.id, b.amount, b.penalty
  FROM public.billings b
  WHERE b.period = '202611' AND b.status = 'UNPAID' AND b.irisan_kind = 'IRISAN_CARRY'
)
SELECT count(*) AS unpaid_carry_rows,
       count(*) FILTER (WHERE penalty <> 0) AS carry_with_penalty,
       sum(amount) AS unpaid_carry_amount
FROM carry;
