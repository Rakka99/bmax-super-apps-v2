-- Phase 107: sinkronisasi queue stand meter dengan billings.
-- Saat worker mengisi stand_meter atau billing menjadi PAID, baris queue
-- PENDING untuk idpel/periode tersebut ditutup DONE. Ini mencegah backlog
-- stale seperti 25.455 baris yang ditemukan pada phase 106.
BEGIN;

CREATE OR REPLACE FUNCTION public.enqueue_stand_meter_queue()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_idpel text;
BEGIN
  IF NEW.period IS NULL
     OR NEW.period < to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM') THEN
    RETURN NEW;
  END IF;

  SELECT c.id_pelanggan INTO v_idpel
  FROM public.customers c
  WHERE c.id = NEW.customer_id;

  IF v_idpel IS NULL OR btrim(v_idpel) = '' THEN
    RETURN NEW;
  END IF;

  -- Meter sudah ada atau billing PAID: tidak perlu diantrekan lagi.
  IF (NEW.stand_meter IS NOT NULL AND btrim(NEW.stand_meter) <> '')
     OR NEW.status <> 'UNPAID' THEN
    UPDATE public.pitu_stand_meter_queue q
    SET status='DONE',
        updated_at=now(),
        last_error=CASE
          WHEN NEW.stand_meter IS NOT NULL AND btrim(NEW.stand_meter) <> ''
          THEN 'METER_PRESENT'
          ELSE 'SKIPPED_PAID'
        END
    WHERE q.idpel=v_idpel
      AND q.period=NEW.period
      AND q.status='PENDING';
    RETURN NEW;
  END IF;

  INSERT INTO public.pitu_stand_meter_queue (idpel, period, customer_id)
  VALUES (v_idpel, NEW.period, NEW.customer_id)
  ON CONFLICT (idpel, period) DO NOTHING;

  RETURN NEW;
END;
$function$;

-- Bersihkan stale yang sudah terbentuk sebelum fungsi baru aktif.
UPDATE public.pitu_stand_meter_queue q
SET status='DONE', updated_at=now(),
    last_error='RECONCILED_METER_PRESENT'
WHERE q.period='202612' AND q.status='PENDING'
  AND EXISTS (
    SELECT 1 FROM public.customers c
    JOIN public.billings b ON b.customer_id=c.id
    WHERE c.id_pelanggan=q.idpel AND b.period=q.period
      AND b.stand_meter IS NOT NULL AND btrim(b.stand_meter)<>''
  );

UPDATE public.pitu_stand_meter_queue q
SET status='DONE', updated_at=now(),
    last_error='SKIPPED_PAID'
WHERE q.period='202612' AND q.status='PENDING'
  AND EXISTS (
    SELECT 1 FROM public.customers c
    JOIN public.billings b ON b.customer_id=c.id
    WHERE c.id_pelanggan=q.idpel AND b.period=q.period
      AND b.status='PAID'
  );

DO $$
DECLARE
  v_stale bigint;
  v_pending bigint;
BEGIN
  SELECT count(*) INTO v_stale
  FROM public.pitu_stand_meter_queue q
  JOIN public.customers c ON c.id_pelanggan=q.idpel
  JOIN public.billings b ON b.customer_id=c.id AND b.period=q.period
  WHERE q.period='202612' AND q.status='PENDING'
    AND ((b.stand_meter IS NOT NULL AND btrim(b.stand_meter)<>'') OR b.status='PAID');

  SELECT count(*) INTO v_pending
  FROM public.pitu_stand_meter_queue
  WHERE period='202612' AND status='PENDING';

  RAISE NOTICE 'phase107: stale_pending=%, pending=%', v_stale, v_pending;
END $$;

COMMIT;
