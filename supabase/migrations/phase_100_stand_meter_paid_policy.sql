BEGIN;

UPDATE public.pitu_stand_meter_queue q
SET status = 'DONE',
    last_error = 'STAND_METER_NOT_PROVIDED_FOR_PAID',
    locked_at = NULL,
    updated_at = now()
FROM public.billings b
WHERE b.customer_id = q.customer_id
  AND b.period = q.period
  AND b.status = 'PAID'
  AND q.status IN ('PENDING', 'PROCESSING');

CREATE OR REPLACE FUNCTION public.enqueue_stand_meter_queue()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
  v_idpel text;
BEGIN
  IF NEW.period IS NULL
     OR NEW.period < to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM') THEN
    RETURN NEW;
  END IF;
  IF NEW.status <> 'UNPAID' THEN
    RETURN NEW;
  END IF;
  IF NEW.stand_meter IS NOT NULL AND btrim(NEW.stand_meter) <> '' THEN
    RETURN NEW;
  END IF;

  SELECT c.id_pelanggan INTO v_idpel
  FROM public.customers c
  WHERE c.id = NEW.customer_id;

  IF v_idpel IS NULL OR btrim(v_idpel) = '' THEN
    RETURN NEW;
  END IF;

  INSERT INTO public.pitu_stand_meter_queue (idpel, period, customer_id)
  VALUES (v_idpel, NEW.period, NEW.customer_id)
  ON CONFLICT (idpel, period) DO NOTHING;

  RETURN NEW;
END;
$function$;

COMMIT;
