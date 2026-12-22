-- ============================================================================
-- create_carry_provider_align_cron_20261121.sql
--
-- Tujuan:
--   Menjaga amount IRISAN_CARRY tetap sama dengan RPTAG provider ketika audit
--   baru masuk. Worker hanya menulis audit (REJECTED) untuk carry dan tidak
--   boleh mengubah amount, sehingga tanpa job ini selisih akan muncul lagi
--   setiap kali worker melakukan inquiry ulang.
--
-- Keamanan:
--   - Hanya menaikkan amount (provider_amount > amount); tidak pernah
--     menurunkan tagihan.
--   - Hanya baris UNPAID, IRISAN_CARRY, penalty = 0, dan provider_amount ada.
--   - Trigger carry hanya mengizinkan perubahan amount lewat session flag
--     bmax.allow_carry_amount_correction='on' dari session superuser.
--   - Tidak menyentuh baris tanpa bukti provider.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

SELECT cron.unschedule('pln-carry-provider-align-30m')
WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'pln-carry-provider-align-30m');
SELECT cron.unschedule('pln-carry-provider-align-5m')
WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'pln-carry-provider-align-5m');

SELECT cron.schedule(
  'pln-carry-provider-align-5m',
  '*/5 * * * *',
  $cmd$
    SET bmax.allow_carry_amount_correction = 'on';

    WITH latest AS (
      SELECT DISTINCT ON (idpel, period)
             idpel, period, provider_amount
      FROM public.pitu_inquiry_audit
      WHERE period = to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
        AND provider_amount IS NOT NULL
      ORDER BY idpel, period, last_queried_at DESC NULLS LAST
    )
    UPDATE public.billings b
    SET amount = l.provider_amount,
        updated_at = now()
    FROM public.customers c, latest l
    WHERE c.id = b.customer_id
      AND l.idpel = c.id_pelanggan
      AND l.period = b.period
      AND b.status = 'UNPAID'
      AND b.period = to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
      AND b.irisan_kind = 'IRISAN_CARRY'
      AND b.penalty = 0
      AND l.provider_amount > b.amount;

    RESET bmax.allow_carry_amount_correction;
  $cmd$
);

SELECT jobid, jobname, schedule, username, active
FROM cron.job
WHERE jobname = 'pln-carry-provider-align-5m';
