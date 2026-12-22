-- phase_98: queue stand meter read-only untuk PituCode.
-- Sumber inquiry/billing tetap IAK. PituCode hanya mengisi billings.stand_meter.
BEGIN;

CREATE TABLE IF NOT EXISTS public.pitu_stand_meter_queue (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  idpel text NOT NULL,
  period text NOT NULL,
  customer_id uuid NOT NULL REFERENCES public.customers(id) ON DELETE CASCADE,
  status text NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING', 'PROCESSING', 'DONE', 'DEAD')),
  attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
  next_retry_at timestamptz NOT NULL DEFAULT now(),
  last_attempt_at timestamptz,
  locked_at timestamptz,
  last_error text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (idpel, period)
);

CREATE INDEX IF NOT EXISTS pitu_stand_meter_queue_due_idx
  ON public.pitu_stand_meter_queue (status, next_retry_at);

ALTER TABLE public.pitu_stand_meter_queue ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.pitu_stand_meter_queue FROM anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.pitu_stand_meter_queue TO service_role;

CREATE OR REPLACE FUNCTION public.enqueue_stand_meter_queue()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
  v_idpel text;
BEGIN
  IF NEW.period IS NULL OR NEW.period < '202611' THEN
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

DROP TRIGGER IF EXISTS trg_billings_stand_meter_queue ON public.billings;
CREATE TRIGGER trg_billings_stand_meter_queue
AFTER INSERT OR UPDATE OF stand_meter, status, period
ON public.billings
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_stand_meter_queue();

-- Backfill baris yang sudah ada dan belum punya stand meter (current + previous).
INSERT INTO public.pitu_stand_meter_queue (idpel, period, customer_id)
SELECT c.id_pelanggan, b.period, b.customer_id
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
WHERE b.period >= '202611'
  AND (b.stand_meter IS NULL OR btrim(b.stand_meter) = '')
ON CONFLICT (idpel, period) DO NOTHING;

COMMIT;
