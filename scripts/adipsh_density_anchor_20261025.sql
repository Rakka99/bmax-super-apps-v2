-- Density-aware cursor anchor untuk backfill adipsh — 2026-10-25
--
-- Temuan: 73% sisa pelanggan berada di atas 535110800000, sementara anchor
-- "min remaining" memaksa batch memindai range rendah yang sudah padat billing
-- (hanya 5-6 kandidat/100) sehingga throughput turun ke ~2,5/menit.
--
-- Solusi: sebelum tiap invokasi, pilih jendela 100 pelanggan belum-billing
-- dengan jumlah terbanyak (densest window), lalu jangkar cursor ke pelanggan
-- tepat sebelum jendela itu. Engine tetap memakai batas runtime 45 dtk dan
-- max_records 25; cursor internal tetap maju ke kandidat terakhir yang dipilih.

SELECT cron.alter_job(
  18,
  schedule := '1-59/2 * * * *',
  command := $bf$
DO $job$
DECLARE
  remaining integer;
  anchor text;
BEGIN
  IF now() > timestamptz '2026-10-25 10:30:00+00' THEN
    PERFORM cron.unschedule('adipsh-oct-backfill');
    RETURN;
  END IF;

  IF EXISTS (
    SELECT 1 FROM public.sync_jobs
    WHERE job_type = 'PITU_PLN_STATUS' AND status = 'RUNNING'
  ) THEN
    RETURN;
  END IF;

  SELECT count(*) INTO remaining
  FROM public.customers c
  WHERE c.biller_id = '53511.adipsh'
    AND c.status = 'ACTIVE'
    AND NOT EXISTS (
      SELECT 1 FROM public.billings b
      WHERE b.customer_id = c.id AND b.period = '202610'
    );

  IF remaining = 0 THEN
    PERFORM cron.unschedule('adipsh-oct-backfill');
    RETURN;
  END IF;

  WITH rem AS (
    SELECT c.id_pelanggan
    FROM public.customers c
    WHERE c.biller_id = '53511.adipsh'
      AND c.status = 'ACTIVE'
      AND NOT EXISTS (
        SELECT 1 FROM public.billings b
        WHERE b.customer_id = c.id AND b.period = '202610'
      )
  ),
  ranked AS (
    SELECT id_pelanggan, row_number() OVER (ORDER BY id_pelanggan) AS rn
    FROM rem
  ),
  win AS (
    SELECT r1.id_pelanggan AS start_id,
           (SELECT count(*) FROM ranked r2
            WHERE r2.rn >= r1.rn AND r2.rn < r1.rn + 100) AS cnt
    FROM ranked r1
  ),
  densest AS (
    SELECT start_id FROM win ORDER BY cnt DESC, start_id LIMIT 1
  )
  SELECT max(c.id_pelanggan) INTO anchor
  FROM public.customers c
  WHERE c.biller_id = '53511.adipsh'
    AND c.id_pelanggan < (SELECT start_id FROM densest);

  UPDATE public.system_configuration sc
  SET config_value = jsonb_build_object('last_idpel', anchor, 'updated_at', now())
  WHERE sc.config_key = 'pitu_missing_cursor_53511_adipsh';

  IF NOT FOUND THEN
    INSERT INTO public.system_configuration(config_key, config_value, description, is_active, updated_at)
    VALUES (
      'pitu_missing_cursor_53511_adipsh',
      jsonb_build_object('last_idpel', anchor, 'updated_at', now()),
      'Cursor backfill adipsh: dijangkarkan ke jendela 100 kandidat terpadat.',
      true, now()
    );
  END IF;

  PERFORM net.http_post(
    url := 'http://api-gw:8000/functions/v1/pln-status-engine',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-engine-key', (SELECT decrypted_secret FROM vault.decrypted_secrets WHERE name = 'PITU_API_KEY' LIMIT 1)
    ),
    body := jsonb_build_object(
      'period', '202610',
      'max_records', 25,
      'biller_username', '53511.adipsh',
      'missing_only', true
    ),
    timeout_milliseconds := 120000
  );
END
$job$;
$bf$
);
