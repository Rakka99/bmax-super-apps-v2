-- Anchor pada pelanggan yang BELUM PERNAH di-audit — 2026-10-25
--
-- Temuan 08:15 UTC: 418 dari 419 sisa pelanggan belum pernah dicoba sama sekali.
-- Anchor "min remaining" terjebak di pelanggan PAID_NO_AMOUNT yang tidak pernah
-- mendapat baris billing, sehingga batch berulang kali memindai range yang sama
-- dan tidak pernah mencapai 418 pelanggan di atasnya.
--
-- Perbaikan: jangkar cursor ke pelanggan belum-billing terendah yang JUGA belum
-- punya baris audit periode 202610. Setelah pelanggan dicoba sekali (apa pun
-- hasilnya), ia keluar dari himpunan anchor dan cursor bergerak maju.
-- Jika semua pelanggan sudah pernah dicoba, job berhenti lebih awal.

SELECT cron.alter_job(
  18,
  schedule := '1-59/2 * * * *',
  command := $bf$
DO $job$
DECLARE
  remaining integer;
  unattempted integer;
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

  SELECT count(*) INTO unattempted
  FROM public.customers c
  WHERE c.biller_id = '53511.adipsh'
    AND c.status = 'ACTIVE'
    AND NOT EXISTS (
      SELECT 1 FROM public.billings b
      WHERE b.customer_id = c.id AND b.period = '202610'
    )
    AND NOT EXISTS (
      SELECT 1 FROM public.pitu_inquiry_audit a
      WHERE a.period = '202610' AND a.idpel = c.id_pelanggan
    );

  IF unattempted = 0 THEN
    PERFORM cron.unschedule('adipsh-oct-backfill');
    RETURN;
  END IF;

  WITH unattempted AS (
    SELECT c.id_pelanggan
    FROM public.customers c
    WHERE c.biller_id = '53511.adipsh'
      AND c.status = 'ACTIVE'
      AND NOT EXISTS (
        SELECT 1 FROM public.billings b
        WHERE b.customer_id = c.id AND b.period = '202610'
      )
      AND NOT EXISTS (
        SELECT 1 FROM public.pitu_inquiry_audit a
        WHERE a.period = '202610' AND a.idpel = c.id_pelanggan
      )
  )
  SELECT max(c.id_pelanggan) INTO anchor
  FROM public.customers c
  WHERE c.biller_id = '53511.adipsh'
    AND c.id_pelanggan < (SELECT min(id_pelanggan) FROM unattempted);

  UPDATE public.system_configuration sc
  SET config_value = jsonb_build_object('last_idpel', anchor, 'updated_at', now())
  WHERE sc.config_key = 'pitu_missing_cursor_53511_adipsh';

  IF NOT FOUND THEN
    INSERT INTO public.system_configuration(config_key, config_value, description, is_active, updated_at)
    VALUES (
      'pitu_missing_cursor_53511_adipsh',
      jsonb_build_object('last_idpel', anchor, 'updated_at', now()),
      'Cursor backfill adipsh: dijangkarkan ke pelanggan belum pernah di-audit.',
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
