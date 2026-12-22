-- phase_97: period_months otomatis dari audit provider.
-- 2/3/4 bulan -> 2/3/4; non-IRISAN -> 1. Trigger hanya membaca audit,
-- tidak menyentuh nominal/status/kategori.
BEGIN;

CREATE OR REPLACE FUNCTION public.set_billing_period_months()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
  v_raw text;
  v_months smallint;
BEGIN
  IF upper(coalesce(NEW.category, '')) <> 'IRISAN' THEN
    NEW.period_months := 1;
    RETURN NEW;
  END IF;

  SELECT a.provider_period_raw
    INTO v_raw
  FROM public.pitu_inquiry_audit a
  JOIN public.customers c ON c.id_pelanggan = a.idpel
  WHERE c.id = NEW.customer_id
    AND a.period = NEW.period
  ORDER BY a.last_queried_at DESC NULLS LAST
  LIMIT 1;

  v_months := CASE
    WHEN v_raw ~* '4[[:space:]]*bulan' THEN 4
    WHEN v_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}$' THEN 4
    WHEN v_raw ~* '3[[:space:]]*bulan' THEN 3
    WHEN v_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}$' THEN 3
    ELSE 2
  END;

  NEW.period_months := v_months;
  RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_billings_period_months ON public.billings;
CREATE TRIGGER trg_billings_period_months
BEFORE INSERT OR UPDATE OF category, irisan_kind, period, customer_id
ON public.billings
FOR EACH ROW
EXECUTE FUNCTION public.set_billing_period_months();

COMMIT;
