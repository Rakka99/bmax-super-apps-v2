-- Perbaikan cursor backfill adipsh — 2026-10-25
-- Masalah: cursor Lompat ~100 IDPEL per batch padahal hanya ~13 yang diproses
-- (anggaran runtime 45 dtk). Akibatnya 401 pelanggan di bawah cursor tidak pernah
-- di-inquiry dan sisa 722 akan banyak terlewat.
--
-- Perbaikan (config-only, tanpa deploy edge function):
-- sebelum setiap invokasi, jangkar cursor ke pelanggan tepat SEBELUM IDPEL terkecil
-- yang masih belum punya billing 202610. Scan `gt(id_pelanggan, cursor)` jadi mulai
-- dari pelanggan belum-billing terendah, sehingga tidak ada yang terlewat.
-- Pelanggan yang sedang cooldown/terminal akan dilewati oleh filter retry engine,
-- dan batch berikutnya tetap mulai dari kandidat terendah berikutnya.

SELECT cron.alter_job(
  18,
  schedule := '1-59/2 * * * *',
  command := $bf$
DO $job$
DECLARE
  remaining integer;
BEGIN
  IF now() > timestamptz '2026-10-25 10:30:00+00' THEN
    PERFORM cron.unschedule('adipsh-oct-backfill');
    RETURN;
  END IF;

  -- Satu job inquiry pada satu waktu (hindari dua invokasi paralel + 429).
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

  -- Jangkar cursor ke predecessor IDPEL belum-billing terendah.
  UPDATE public.system_configuration sc
  SET config_value = jsonb_build_object(
        'last_idpel', (
          WITH rem AS (
            SELECT min(c.id_pelanggan) AS m
            FROM public.customers c
            WHERE c.biller_id = '53511.adipsh'
              AND c.status = 'ACTIVE'
              AND NOT EXISTS (
                SELECT 1 FROM public.billings b
                WHERE b.customer_id = c.id AND b.period = '202610'
              )
          )
          SELECT max(c.id_pelanggan)
          FROM public.customers c
          WHERE c.biller_id = '53511.adipsh'
            AND c.id_pelanggan < (SELECT m FROM rem)
        ),
        'updated_at', now()
      )
  WHERE sc.config_key = 'pitu_missing_cursor_53511_adipsh';

  IF NOT FOUND THEN
    INSERT INTO public.system_configuration(config_key, config_value, description, is_active, updated_at)
    VALUES (
      'pitu_missing_cursor_53511_adipsh',
      jsonb_build_object('last_idpel', NULL, 'updated_at', now()),
      'Cursor backfill adipsh: dijangkarkan ke predecessor kandidat terendah.',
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
