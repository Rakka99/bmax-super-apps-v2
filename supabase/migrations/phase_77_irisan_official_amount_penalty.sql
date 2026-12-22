-- ============================================================================
-- PHASE 77 — IRISAN 202611: OFFICIAL PROVIDER AMOUNT, NO DUPLICATED PENALTY
--
-- Audit finding (2026-11-15):
--   * 226 IRISAN_MURNI UNPAID rows in period 202611 have a PituCode audit row.
--   * provider_amount is the official consolidated amount
--     (`jumlah_tagihan_excl_fee`) and already equals billings.amount for 222 rows.
--   * The edge heuristic also wrote bills.penalty from a day-count estimate:
--       206 rows: app total = provider_amount + 6.000
--         9 rows: app total = provider_amount + 10.000
--         7 rows: app total = provider_amount + 20.000
--         3 rows: app total = provider_amount - 6.000 (amount was reduced earlier)
--         1 row : app total = provider_amount
--   * Therefore the penalty is not an additional official charge; it is a
--     second copy of the same consolidated bill (or a stale component shift).
--
-- This migration:
--   1. Backs up the exact affected rows in private schema (not exposed by API).
--   2. Sets amount to the audited provider_amount and penalty to zero for the
--      226 IRISAN_MURNI UNPAID rows of 202611.
--   3. Fails if any audited row still differs from the official amount or has
--      a non-zero penalty.
--
-- It deliberately does NOT touch:
--   * IRISAN_REVIEW rows (legacy manual-review rows; no provider audit exists).
--   * PAID rows.
--   * IRISAN_CARRY rows (category PREVENTIF and protected by phase 75/76).
--   * historical 202609/202610 rows.
-- ============================================================================

BEGIN;

CREATE SCHEMA IF NOT EXISTS private;

CREATE TABLE IF NOT EXISTS private.billings_irisan_202611_backup_20261115 AS
SELECT
  b.id,
  c.id_pelanggan AS idpel,
  b.period,
  b.category,
  b.irisan_kind,
  b.status,
  b.amount,
  b.admin_bank,
  b.penalty,
  b.total_amount,
  b.version,
  b.source,
  b.synced_at,
  b.updated_at,
  a.provider_amount,
  a.provider_total,
  a.validation_status,
  a.provider_reason
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN public.pitu_inquiry_audit a
  ON a.period = b.period
 AND a.idpel = c.id_pelanggan
WHERE b.period = '202611'
  AND b.category = 'IRISAN'
  AND b.irisan_kind = 'IRISAN_MURNI'
  AND b.status = 'UNPAID';

-- Snapshot counts for the migration log.
DO $$
DECLARE
  v_rows bigint;
  v_penalty numeric;
  v_amount_delta numeric;
BEGIN
  SELECT count(*), coalesce(sum(b.penalty), 0),
         coalesce(sum(a.provider_amount - b.amount), 0)
    INTO v_rows, v_penalty, v_amount_delta
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN public.pitu_inquiry_audit a
    ON a.period = b.period
   AND a.idpel = c.id_pelanggan
  WHERE b.period = '202611'
    AND b.category = 'IRISAN'
    AND b.irisan_kind = 'IRISAN_MURNI'
    AND b.status = 'UNPAID';
  RAISE NOTICE 'phase77 before: rows=%, penalty=%, amount_delta=%',
    v_rows, v_penalty, v_amount_delta;
END $$;

UPDATE public.billings b
SET amount = a.provider_amount,
    penalty = 0
FROM public.customers c, public.pitu_inquiry_audit a
WHERE c.id = b.customer_id
  AND a.period = b.period
  AND a.idpel = c.id_pelanggan
  AND b.period = '202611'
  AND b.category = 'IRISAN'
  AND b.irisan_kind = 'IRISAN_MURNI'
  AND b.status = 'UNPAID'
  AND a.provider_amount IS NOT NULL
  AND a.provider_amount > 0
  AND (b.amount IS DISTINCT FROM a.provider_amount OR b.penalty <> 0);

DO $$
DECLARE
  v_mismatch bigint;
  v_penalty bigint;
  v_rows bigint;
BEGIN
  SELECT count(*), count(*) FILTER (WHERE b.penalty <> 0)
    INTO v_rows, v_penalty
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN public.pitu_inquiry_audit a
    ON a.period = b.period
   AND a.idpel = c.id_pelanggan
  WHERE b.period = '202611'
    AND b.category = 'IRISAN'
    AND b.irisan_kind = 'IRISAN_MURNI'
    AND b.status = 'UNPAID';

  SELECT count(*)
    INTO v_mismatch
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN public.pitu_inquiry_audit a
    ON a.period = b.period
   AND a.idpel = c.id_pelanggan
  WHERE b.period = '202611'
    AND b.category = 'IRISAN'
    AND b.irisan_kind = 'IRISAN_MURNI'
    AND b.status = 'UNPAID'
    AND (b.amount IS DISTINCT FROM a.provider_amount OR b.penalty <> 0);

  IF v_rows <> 226 THEN
    RAISE EXCEPTION 'phase77 expected 226 audited IRISAN_MURNI UNPAID rows, found %', v_rows;
  END IF;
  IF v_mismatch <> 0 OR v_penalty <> 0 THEN
    RAISE EXCEPTION 'phase77 verification failed: mismatch=%, nonzero_penalty=%', v_mismatch, v_penalty;
  END IF;
  RAISE NOTICE 'phase77 after: rows=%, mismatch=%, nonzero_penalty=%', v_rows, v_mismatch, v_penalty;
END $$;

COMMIT;
