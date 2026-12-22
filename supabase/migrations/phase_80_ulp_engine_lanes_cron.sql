-- ============================================================================
-- phase_80 — Cron scheduler per-lane ULP untuk engine pln-status
-- Tanggal  : 2026-11-16
-- Konteks  : pg_cron job 14 (`pln-status-engine-every-1m`) lama memakai gate
--            RUNNING GLOBAL (job_type+period) — kedua lane 53511/53517 akan
--            saling menahan bila job kedua ditambahkan tanpa patch.
-- Solusi   : 1) Job 14 di-patch — scope 53511 via
--               COALESCE(metadata->>'ulp','53511')='53511'
--               pada stale-cleanup & gate (baris tanpa ulp = 53511, perilaku
--               lama dipertahankan penuh; masih menunggu CATEGORY_AUDIT).
--            2) Job baru `pln-status-engine-53517-every-1m` — scope 53517,
--               x-engine-key dari vault PITU_API_KEY_53517 (kunci ke-2),
--               body ulp:'53517', gate TIDAK menunggu CATEGORY_AUDIT (lane
--               independen penuh).
-- Reversibel: ROLLBACK di bawah memulihkan command job 14 asli & menghapus
--            job 53517. Backup command asli juga di host:
--            /root/cron14_full.txt (kontainer db) & /root/cron14_host.txt.
-- ============================================================================

\o /root/cron14_backup_phase80.txt
SELECT command FROM cron.job WHERE jobid = 14;
\o

-- ---------------------------------------------------------------- job 14 ---
SELECT cron.unschedule(14);

SELECT cron.schedule(
  'pln-status-engine-every-1m',
  '* * * * *',
  $cmd$
  DO $do$
  DECLARE
    v_period text := to_char(now() AT TIME ZONE 'Asia/Jakarta','YYYYMM');
  BEGIN
    IF ((now() AT TIME ZONE 'Asia/Jakarta')::time >= time '23:45'
        OR (now() AT TIME ZONE 'Asia/Jakarta')::time < time '00:30') THEN
      RETURN;
    END IF;

    WITH stale AS (
      SELECT id FROM public.sync_jobs
      WHERE job_type = 'PITU_PLN_STATUS' AND period = v_period AND status = 'RUNNING'
        AND COALESCE(metadata->>'ulp','53511') = '53511'
        AND started_at < now() - interval '75 seconds'
        AND COALESCE(NULLIF(metadata->>'last_heartbeat_at','')::timestamptz, started_at) < now() - interval '75 seconds'
      ORDER BY started_at LIMIT 1 FOR UPDATE SKIP LOCKED
    )
    UPDATE public.sync_jobs j
    SET status = 'FAILED', completed_at = now(),
        error_count = GREATEST(COALESCE(j.error_count,0),1),
        failed_records = GREATEST(COALESCE(j.failed_records,0),1),
        metadata = COALESCE(j.metadata,'{}'::jsonb) || jsonb_build_object(
          'scheduler_recovered_stale',true,'stale_recovered_at',now(),
          'stale_threshold_seconds',75,'stale_reason','heartbeat_and_runtime_expired')
    FROM stale WHERE j.id = stale.id;

    WITH stale AS (
      SELECT id FROM public.sync_jobs
      WHERE job_type = 'PITU_CATEGORY_AUDIT' AND period = v_period AND status = 'RUNNING'
        AND started_at < now() - interval '75 seconds'
        AND COALESCE(NULLIF(metadata->>'last_heartbeat_at','')::timestamptz, started_at) < now() - interval '75 seconds'
      ORDER BY started_at LIMIT 1 FOR UPDATE SKIP LOCKED
    )
    UPDATE public.sync_jobs j
    SET status = 'FAILED', completed_at = now(),
        error_count = GREATEST(COALESCE(j.error_count,0),1),
        failed_records = GREATEST(COALESCE(j.failed_records,0),1),
        metadata = COALESCE(j.metadata,'{}'::jsonb) || jsonb_build_object(
          'scheduler_recovered_stale',true,'audit_only',true,'stale_recovered_at',now(),
          'stale_threshold_seconds',75,'stale_reason','heartbeat_and_runtime_expired')
    FROM stale WHERE j.id = stale.id;

    IF EXISTS (
      SELECT 1 FROM public.sync_jobs
      WHERE status = 'RUNNING'
        AND ((job_type = 'PITU_PLN_STATUS' AND period = v_period
              AND COALESCE(metadata->>'ulp','53511') = '53511')
          OR (job_type = 'PITU_CATEGORY_AUDIT' AND period = v_period))
    ) THEN
      RETURN;
    END IF;

    PERFORM net.http_post(
      url := 'http://api-gw:8000/functions/v1/pln-status-engine',
      headers := jsonb_build_object(
        'Content-Type','application/json',
        'x-engine-key',(SELECT decrypted_secret FROM vault.decrypted_secrets WHERE name='PITU_API_KEY' LIMIT 1)
      ),
      body := jsonb_build_object('period',v_period,'max_records',5,'retry_only',false),
      timeout_milliseconds := 120000
    );
  END
  $do$;
  $cmd$
);

-- -------------------------------------------------------------- job 53517 ---
SELECT cron.unschedule('pln-status-engine-53517-every-1m');

SELECT cron.schedule(
  'pln-status-engine-53517-every-1m',
  '* * * * *',
  $cmd$
  DO $do$
  DECLARE
    v_period text := to_char(now() AT TIME ZONE 'Asia/Jakarta','YYYYMM');
  BEGIN
    IF ((now() AT TIME ZONE 'Asia/Jakarta')::time >= time '23:45'
        OR (now() AT TIME ZONE 'Asia/Jakarta')::time < time '00:30') THEN
      RETURN;
    END IF;

    WITH stale AS (
      SELECT id FROM public.sync_jobs
      WHERE job_type = 'PITU_PLN_STATUS' AND period = v_period AND status = 'RUNNING'
        AND COALESCE(metadata->>'ulp','53511') = '53517'
        AND started_at < now() - interval '75 seconds'
        AND COALESCE(NULLIF(metadata->>'last_heartbeat_at','')::timestamptz, started_at) < now() - interval '75 seconds'
      ORDER BY started_at LIMIT 1 FOR UPDATE SKIP LOCKED
    )
    UPDATE public.sync_jobs j
    SET status = 'FAILED', completed_at = now(),
        error_count = GREATEST(COALESCE(j.error_count,0),1),
        failed_records = GREATEST(COALESCE(j.failed_records,0),1),
        metadata = COALESCE(j.metadata,'{}'::jsonb) || jsonb_build_object(
          'scheduler_recovered_stale',true,'stale_recovered_at',now(),
          'stale_threshold_seconds',75,'stale_reason','heartbeat_and_runtime_expired')
    FROM stale WHERE j.id = stale.id;

    IF EXISTS (
      SELECT 1 FROM public.sync_jobs
      WHERE status = 'RUNNING'
        AND job_type = 'PITU_PLN_STATUS'
        AND period = v_period
        AND COALESCE(metadata->>'ulp','53511') = '53517'
    ) THEN
      RETURN;
    END IF;

    PERFORM net.http_post(
      url := 'http://api-gw:8000/functions/v1/pln-status-engine',
      headers := jsonb_build_object(
        'Content-Type','application/json',
        'x-engine-key',(SELECT decrypted_secret FROM vault.decrypted_secrets WHERE name='PITU_API_KEY_53517' LIMIT 1)
      ),
      body := jsonb_build_object('period',v_period,'max_records',5,'retry_only',false,'ulp','53517'),
      timeout_milliseconds := 120000
    );
  END
  $do$;
  $cmd$
);

-- Verifikasi:
--   select jobid, jobname, schedule, left(command,120) from cron.job order by jobid;
--   Harap: jobname 'pln-status-engine-every-1m' (jobid baru) + 'pln-status-engine-53517-every-1m'
--
-- ROLLBACK:
--   SELECT cron.unschedule('pln-status-engine-53517-every-1m');
--   SELECT cron.unschedule(<jobid 53511 terbaru>);
--   SELECT cron.schedule('pln-status-engine-every-1m', '* * * * *', <command lama
--     dari /root/cron14_backup_phase80.txt — tanpa filter metadata->>'ulp'>);
