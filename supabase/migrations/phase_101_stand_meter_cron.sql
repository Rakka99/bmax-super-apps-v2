-- Cron lane stand meter: PituCode read-only, 15 baris/menit.
-- Tidak menyentuh inquiry/billing; hanya billings.stand_meter.
DO $$
BEGIN
  DELETE FROM cron.job WHERE jobname = 'pitu-standmeter-1m';
END $$;

SELECT cron.schedule(
  'pitu-standmeter-1m',
  '* * * * *',
  $job$
  SELECT net.http_post(
    url := 'http://api-gw:8000/functions/v1/pln-status-engine',
    headers := jsonb_build_object(
      'Content-Type','application/json',
      'x-engine-key',(SELECT decrypted_secret FROM vault.decrypted_secrets WHERE name='PITU_API_KEY' LIMIT 1)
    ),
    body := jsonb_build_object('standmeter_only', true, 'max_records', 20),
    timeout_milliseconds := 120000
  );
  $job$
);

SELECT jobid, jobname, schedule, active
FROM cron.job
WHERE jobname = 'pitu-standmeter-1m';
