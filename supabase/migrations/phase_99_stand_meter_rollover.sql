BEGIN;

UPDATE public.pitu_stand_meter_queue
SET status = 'DEAD',
    last_error = 'PERIOD_ROLLED_OVER_202612',
    locked_at = NULL,
    updated_at = now()
WHERE period < to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')
  AND status IN ('PENDING', 'PROCESSING');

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

SELECT status, count(*) AS rows
FROM public.pitu_stand_meter_queue
GROUP BY 1
ORDER BY 1;

COMMIT;
