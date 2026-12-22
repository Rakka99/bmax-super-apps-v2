-- ============================================================================
-- PHASE 115 — WATCHDOG INQUIRY (2026-12-14)
-- ----------------------------------------------------------------------------
-- Latar:
--   Insiden 14 Des 2026: job berhenti memanggil provider karena cooldown
--   loop (baris skip dihitung 5xx). Perbaikan kode sudah mencegah loop baru;
--   watchdog ini adalah lapisan pengaman agar proses tidak berhenti diam-diam.
--
-- Perilaku (setiap 5 menit):
--   * Deteksi bila tidak ada audit valid/terbaru >10 menit DAN ada >=2 job
--     terakhir yang processed=0 / provider_breakdown nol.
--   * Bila adaptive state juga kolaps (batch <20 atau cooldown aktif), reset
--     state ke batch 48 / concurrency 4 / gap 600 / cooldown null agar job
--     berikutnya memprobe provider.
--   * Selalu menulis snapshot ke system_health_snapshots (termasuk saat sehat)
--     sehingga penyebab berhenti dapat diaudit.
--
-- Tidak menyentuh billing, audit pelanggan, atau queue inquiry.
-- Jalankan sebagai supabase_admin (owner cron).
-- ============================================================================

BEGIN;

CREATE OR REPLACE FUNCTION public.bmax_inquiry_watchdog()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
  v_period        text := to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM');
  v_state         jsonb := '{}'::jsonb;
  v_batch         integer := 48;
  v_cooldown      timestamptz := NULL;
  v_last_audit    timestamptz := NULL;
  v_stuck_jobs    integer := 0;
  v_stuck         boolean := false;
  v_action        text := 'NONE';
BEGIN
  SELECT max(last_queried_at)
    INTO v_last_audit
    FROM public.pitu_inquiry_audit
   WHERE period = v_period;

  SELECT config_value
    INTO v_state
    FROM public.system_configuration
   WHERE config_key = 'pitu_provider_adaptive_state';

  IF v_state IS NULL THEN v_state := '{}'::jsonb; END IF;

  IF (v_state->>'batch_limit') ~ '^[0-9]+$' THEN
    v_batch := (v_state->>'batch_limit')::integer;
  END IF;
  IF (v_state->>'cooldown_until') ~ '^\d{4}-\d{2}-\d{2}T' THEN
    v_cooldown := (v_state->>'cooldown_until')::timestamptz;
  END IF;

  SELECT count(*)
    INTO v_stuck_jobs
    FROM public.sync_jobs
   WHERE job_type = 'PITU_PLN_STATUS'
     AND period = v_period
     AND started_at >= now() - interval '20 minutes'
     AND status IN ('COMPLETED_WITH_ERRORS', 'FAILED')
     AND (
       coalesce(metadata->>'processed', '0') = '0'
       OR (
         coalesce((metadata->'provider_breakdown'->>'IAK')::integer, 0) = 0
         AND coalesce((metadata->'provider_breakdown'->>'PituCode')::integer, 0) = 0
       )
     );

  v_stuck := (v_last_audit IS NULL OR v_last_audit < now() - interval '10 minutes')
             AND v_stuck_jobs >= 2
             AND (v_batch < 20 OR (v_cooldown IS NOT NULL AND v_cooldown > now()));

  IF v_stuck THEN
    INSERT INTO public.system_configuration
      (config_key, config_value, description, is_active, updated_at)
    VALUES (
      'pitu_provider_adaptive_state',
      jsonb_build_object(
        'updated_at', now(),
        'batch_limit', 48,
        'last_outcomes', jsonb_build_object('http429', 0, 'http5xx', 0, 'success', 0, 'timeout', 0, 'otherError', 0),
        'cooldown_until', NULL,
        'request_gap_ms', 600,
        'concurrency_ceiling', 4,
        'last_provider_throttle_count', 0
      ),
      'Persistent adaptive PituCode throughput state with circuit breaker/backpressure.',
      true,
      now()
    )
    ON CONFLICT (config_key) DO UPDATE
      SET config_value = EXCLUDED.config_value,
          updated_at = now();

    v_action := 'RESET_ADAPTIVE_STATE';
  END IF;

  INSERT INTO public.system_health_snapshots (collector_version, payload)
  VALUES (
    'inquiry-watchdog-1.0',
    jsonb_build_object(
      'checked_at', now(),
      'period', v_period,
      'last_audit_at', v_last_audit,
      'stuck_jobs_20m', v_stuck_jobs,
      'batch_limit_before', v_batch,
      'cooldown_before', v_cooldown,
      'stuck', v_stuck,
      'action', v_action
    )
  );

  RETURN jsonb_build_object(
    'checked_at', now(),
    'period', v_period,
    'last_audit_at', v_last_audit,
    'stuck_jobs_20m', v_stuck_jobs,
    'stuck', v_stuck,
    'action', v_action
  );
END;
$function$;

REVOKE ALL ON FUNCTION public.bmax_inquiry_watchdog() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.bmax_inquiry_watchdog() TO service_role, postgres;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_cron') THEN
    IF EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'pln-inquiry-watchdog') THEN
      PERFORM cron.unschedule('pln-inquiry-watchdog');
    END IF;
    PERFORM cron.schedule(
      'pln-inquiry-watchdog',
      '*/5 * * * *',
      $cmd$ SELECT public.bmax_inquiry_watchdog(); $cmd$
    );
  END IF;
END $$;

COMMIT;
