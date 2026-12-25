-- ============================================================================
-- PHASE 130 — WATCHDOG INQUIRY PROVIDER-AWARE (2026-12-24)
-- ----------------------------------------------------------------------------
-- Setelah DigiPro SB dapat menjadi provider inquiry utama, watchdog lama hanya
-- membaca `pitu_provider_adaptive_state` dan menganggap aktivitas provider
-- hanya PituCode/IAK. Akibatnya:
--   * state DigiPro tidak pernah dipulihkan otomatis;
--   * job DigiPro yang berhasil (provider_breakdown->>'DigiPro' > 0) bisa
--     salah dihitung macet karena PituCode/IAK keduanya 0.
--
-- Perubahan:
--   * baca kedua adaptive state (`pitu_provider_adaptive_state` dan
--     `digipro_provider_adaptive_state`);
--   * anggap job macet hanya bila tidak ada aktivitas provider apa pun
--     (PituCode, IAK, maupun DigiPro);
--   * reset kedua state ke nilai probe (batch 48 / concurrency 4 / gap 600 /
--     cooldown null / provider_pause null) bila macet.
--
-- Tidak menyentuh billing, audit pelanggan, atau queue inquiry.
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
  v_state_pitu    jsonb := '{}'::jsonb;
  v_state_digipro jsonb := '{}'::jsonb;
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
    INTO v_state_pitu
    FROM public.system_configuration
   WHERE config_key = 'pitu_provider_adaptive_state';

  SELECT config_value
    INTO v_state_digipro
    FROM public.system_configuration
   WHERE config_key = 'digipro_provider_adaptive_state';

  IF v_state_pitu IS NULL THEN v_state_pitu := '{}'::jsonb; END IF;
  IF v_state_digipro IS NULL THEN v_state_digipro := '{}'::jsonb; END IF;

  -- Ambil nilai paling konservatif dari kedua state.
  IF (v_state_pitu->>'batch_limit') ~ '^[0-9]+$' THEN
    v_batch := least(v_batch, (v_state_pitu->>'batch_limit')::integer);
  END IF;
  IF (v_state_digipro->>'batch_limit') ~ '^[0-9]+$' THEN
    v_batch := least(v_batch, (v_state_digipro->>'batch_limit')::integer);
  END IF;
  IF (v_state_pitu->>'cooldown_until') ~ '^\d{4}-\d{2}-\d{2}T' THEN
    v_cooldown := (v_state_pitu->>'cooldown_until')::timestamptz;
  END IF;
  IF (v_state_digipro->>'cooldown_until') ~ '^\d{4}-\d{2}-\d{2}T' THEN
    IF v_cooldown IS NULL OR (v_state_digipro->>'cooldown_until')::timestamptz > v_cooldown THEN
      v_cooldown := (v_state_digipro->>'cooldown_until')::timestamptz;
    END IF;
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
         coalesce((metadata->'provider_breakdown'->>'PituCode')::integer, 0) = 0
         AND coalesce((metadata->'provider_breakdown'->>'IAK')::integer, 0) = 0
         AND coalesce((metadata->'provider_breakdown'->>'DigiPro')::integer, 0) = 0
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
        'provider_pause', NULL,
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

    INSERT INTO public.system_configuration
      (config_key, config_value, description, is_active, updated_at)
    VALUES (
      'digipro_provider_adaptive_state',
      jsonb_build_object(
        'updated_at', now(),
        'batch_limit', 48,
        'last_outcomes', jsonb_build_object('http429', 0, 'http5xx', 0, 'success', 0, 'timeout', 0, 'otherError', 0),
        'cooldown_until', NULL,
        'provider_pause', NULL,
        'request_gap_ms', 600,
        'concurrency_ceiling', 4,
        'last_provider_throttle_count', 0
      ),
      'Persistent adaptive DigiPro throughput state with circuit breaker/backpressure.',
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
    'inquiry-watchdog-2.0',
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