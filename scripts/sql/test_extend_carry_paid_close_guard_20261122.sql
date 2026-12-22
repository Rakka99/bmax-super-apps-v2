-- ============================================================================
-- test_extend_carry_paid_close_guard_20261122.sql
--
-- Uji logika perluasan job 30: carry yang provider nyatakan PAID lewat jalur
-- guard worker (REJECTED / IRISAN_CARRY_IMMUTABLE_BY_WORKER) dan tidak membawa
-- nominal/period/stand meter provider harus dikenali sebagai kandidat
-- penutupan. Carry BILLING_AVAILABLE (provider_amount > 0, period/stand meter
-- terisi) tidak boleh ikut tertutup.
--
-- Semua perubahan di-ROLLBACK.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

-- Kandidat PAID: nominal, period, dan stand meter provider kosong.
UPDATE public.pitu_inquiry_audit
SET validation_status = 'REJECTED',
    provider_reason = 'IRISAN_CARRY_IMMUTABLE_BY_WORKER',
    provider_status = 'SUCCESS',
    provider_rescode = '00',
    provider_amount = NULL,
    provider_period_raw = NULL,
    metadata = coalesce(metadata, '{}'::jsonb)
      || jsonb_build_object('stand_meter', NULL),
    last_queried_at = now()
WHERE idpel = '535110931550'
  AND period = '202611';

-- Kontrol 1: nominal kosong tetapi period/stand meter terisi (BILLING_AVAILABLE
-- yang gagal parse nominal) tidak boleh masuk target.
UPDATE public.pitu_inquiry_audit
SET validation_status = 'REJECTED',
    provider_reason = 'IRISAN_CARRY_IMMUTABLE_BY_WORKER',
    provider_status = 'SUCCESS',
    provider_rescode = '00',
    provider_amount = NULL,
    provider_period_raw = 'NOV26',
    metadata = coalesce(metadata, '{}'::jsonb)
      || jsonb_build_object('stand_meter', '00000000 - 00000001'),
    last_queried_at = now()
WHERE idpel = '535111031219'
  AND period = '202611';

WITH latest AS (
  SELECT DISTINCT ON (idpel, period)
         idpel, period, validation_status, provider_reason
  FROM public.pitu_inquiry_audit
  WHERE period = '202611'
    AND (
      validation_status IN ('PAID','PAID_NO_AMOUNT')
      OR (
        validation_status = 'REJECTED'
        AND provider_reason = 'IRISAN_CARRY_IMMUTABLE_BY_WORKER'
        AND provider_status = 'SUCCESS'
        AND coalesce(provider_amount, 0) <= 0
        AND provider_period_raw IS NULL
        AND metadata->>'stand_meter' IS NULL
      )
    )
  ORDER BY idpel, period, last_queried_at DESC NULLS LAST
),
target AS (
  SELECT b.id, c.id_pelanggan, b.amount, a.validation_status, a.provider_reason
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN latest a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.status = 'UNPAID'
    AND b.period = '202611'
    AND b.irisan_kind = 'IRISAN_CARRY'
)
SELECT count(*) AS target_rows,
       array_agg(id_pelanggan ORDER BY id_pelanggan) AS idpels
FROM target;

SELECT count(*) FILTER (WHERE id_pelanggan = '535111031219') AS period_control_rows,
       count(*) FILTER (WHERE id_pelanggan = '535112186026') AS amount_control_rows
FROM (
  SELECT c.id_pelanggan
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN public.pitu_inquiry_audit a ON a.idpel = c.id_pelanggan AND a.period = b.period
  WHERE b.status = 'UNPAID'
    AND b.period = '202611'
    AND b.irisan_kind = 'IRISAN_CARRY'
    AND (
      a.validation_status IN ('PAID','PAID_NO_AMOUNT')
      OR (
        a.validation_status = 'REJECTED'
        AND a.provider_reason = 'IRISAN_CARRY_IMMUTABLE_BY_WORKER'
        AND a.provider_status = 'SUCCESS'
        AND coalesce(a.provider_amount, 0) <= 0
        AND a.provider_period_raw IS NULL
        AND a.metadata->>'stand_meter' IS NULL
      )
    )
) s;

ROLLBACK;
