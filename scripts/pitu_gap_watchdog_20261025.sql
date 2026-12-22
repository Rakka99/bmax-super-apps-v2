-- Watchdog gap PITU — 2026-10-25 (sementara, sampai 10:30 UTC)
-- Provider merespons ~7 dtk/request; dengan concurrency 1 hanya 6 baris/job.
-- Watchdog mengembalikan gap ke 2.500 ms DAN concurrency ke 2 setelah tiap job
-- (pg_sleep 5 dtk agar tidak balapan dengan pembacaan state), sehingga dua
-- request dapat berjalan bersamaan tanpa menaikkan laju start request.
-- Adaptive outcome/429 tetap bekerja di dalam job; watchdog hanya mencegah
-- penalti gap menumpuk antar-job. Unschedule otomatis pada hard stop.

SELECT cron.schedule(
  'pitu-gap-watchdog',
  '* * * * *',
  $w$
DO $do$
BEGIN
  IF now() > timestamptz '2026-10-25 10:30:00+00' THEN
    PERFORM cron.unschedule('pitu-gap-watchdog');
    RETURN;
  END IF;

  PERFORM pg_sleep(5);

  UPDATE public.system_configuration
  SET config_value = config_value || jsonb_build_object(
        'request_gap_ms', 2500,
        'concurrency_ceiling', 2,
        'updated_at', now()
      ),
      updated_at = now()
  WHERE config_key = 'pitu_provider_adaptive_state';
END
$do$;
$w$
);
