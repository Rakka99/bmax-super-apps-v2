-- phase_80b — tambah cron job lane 53517 (unschedule defensif dihapus;
-- job belum pernah dibuat saat pertama kali dijalankan)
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

-- (jika sudah ada namun command lama, hapus dulu lalu jalankan ulang file ini:
--   SELECT cron.unschedule('pln-status-engine-53517-every-1m'); )
