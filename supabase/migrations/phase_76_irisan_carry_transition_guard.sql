-- =============================================================================
-- PHASE 76 — IRISAN_CARRY TRANSITION GUARD
-- =============================================================================
-- Option A:
--   IRISAN_CARRY is an UNPAID-only classification. A verified payment must move
--   the row atomically to NORMAL/PAID in one UPDATE. The amount and penalty are
--   immutable across that transition; carry amount/penalty cannot be refreshed
--   by a stale or ordinary writer.
--
-- This is a database guard, so it applies to direct SQL, PostgREST, RPC, edge,
-- and worker writers. It does not rewrite any existing billing data.
-- =============================================================================

-- Cheap structural enforcement for every writer. The trigger below provides
-- the precise transition rules and diagnostics.
ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_irisan_carry_unpaid_check;
ALTER TABLE public.billings
  ADD CONSTRAINT billings_irisan_carry_unpaid_check
  CHECK (irisan_kind <> 'IRISAN_CARRY' OR status = 'UNPAID')
  NOT VALID;

ALTER TABLE public.billings
  VALIDATE CONSTRAINT billings_irisan_carry_unpaid_check;

CREATE OR REPLACE FUNCTION public.enforce_irisan_carry_transition()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  v_old_kind text;
  v_old_status text;
  v_new_kind text;
  v_new_status text;
  v_new_category text;
BEGIN
  v_new_kind := upper(coalesce(NEW.irisan_kind, ''));
  v_new_status := upper(coalesce(NEW.status, ''));
  v_new_category := upper(coalesce(NEW.category, ''));

  IF TG_OP = 'INSERT' THEN
    IF v_new_kind = 'IRISAN_CARRY' THEN
      IF v_new_status <> 'UNPAID' THEN
        RAISE EXCEPTION 'IRISAN_CARRY must be UNPAID'
          USING ERRCODE = '23514';
      END IF;
      IF v_new_category = 'IRISAN' OR coalesce(NEW.penalty, 0) <> 0 THEN
        RAISE EXCEPTION 'IRISAN_CARRY must use a normal category and zero penalty'
          USING ERRCODE = '23514';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  v_old_kind := upper(coalesce(OLD.irisan_kind, ''));
  v_old_status := upper(coalesce(OLD.status, ''));

  IF v_old_kind = 'IRISAN_CARRY' THEN
    IF v_new_kind = 'IRISAN_CARRY' THEN
      IF v_new_status <> 'UNPAID' THEN
        RAISE EXCEPTION 'IRISAN_CARRY must remain UNPAID until it is closed'
          USING ERRCODE = '23514';
      END IF;
      -- Amount is immutable during normal operations. A controlled correction
      -- may align the carry amount with an authoritative provider RPTAG, but
      -- only from a superuser session with an explicit session flag and while
      -- the penalty stays zero. This keeps the carry guard intact for the app.
      IF NEW.amount IS DISTINCT FROM OLD.amount
         AND NOT (
           coalesce(current_setting('bmax.allow_carry_amount_correction', true), '') = 'on'
           AND session_user IN ('postgres', 'supabase_admin')
           AND NEW.penalty IS NOT DISTINCT FROM OLD.penalty
           AND coalesce(NEW.penalty, 0) = 0
         ) THEN
        RAISE EXCEPTION 'IRISAN_CARRY amount is immutable'
          USING ERRCODE = '23514';
      END IF;
      IF NEW.penalty IS DISTINCT FROM OLD.penalty THEN
        RAISE EXCEPTION 'IRISAN_CARRY penalty is immutable'
          USING ERRCODE = '23514';
      END IF;
      RETURN NEW;
    END IF;

    IF v_new_kind = 'NORMAL' THEN
      IF v_old_status <> 'UNPAID' THEN
        RAISE EXCEPTION 'only an UNPAID IRISAN_CARRY may be closed'
          USING ERRCODE = '23514';
      END IF;
      IF v_new_status <> 'PAID' THEN
        RAISE EXCEPTION 'closing an IRISAN_CARRY must set status PAID'
          USING ERRCODE = '23514';
      END IF;
      IF NEW.amount IS DISTINCT FROM OLD.amount THEN
        RAISE EXCEPTION 'IRISAN_CARRY close must keep amount unchanged'
          USING ERRCODE = '23514';
      END IF;
      IF NEW.penalty IS DISTINCT FROM OLD.penalty THEN
        RAISE EXCEPTION 'IRISAN_CARRY close must keep penalty unchanged'
          USING ERRCODE = '23514';
      END IF;
      IF v_new_category NOT IN ('PREVENTIF', 'KOREKTIF') THEN
        RAISE EXCEPTION 'IRISAN_CARRY close requires a normal category'
          USING ERRCODE = '23514';
      END IF;
      -- Normal close requires a verified local PAID payment. A provider-paid
      -- reconciliation may close the carry without a local payment, but only
      -- from a superuser session with an explicit session flag.
      IF NOT EXISTS (
        SELECT 1
        FROM public.payments AS p
        WHERE p.billing_id = NEW.id
          AND p.status = 'PAID'
      ) AND NOT (
        coalesce(current_setting('bmax.allow_carry_provider_paid_close', true), '') = 'on'
        AND session_user IN ('postgres', 'supabase_admin')
      ) THEN
        RAISE EXCEPTION 'IRISAN_CARRY close requires a verified PAID payment'
          USING ERRCODE = '23514';
      END IF;
      RETURN NEW;
    END IF;

    RAISE EXCEPTION 'IRISAN_CARRY cannot become IRISAN_MURNI or IRISAN_REVIEW'
      USING ERRCODE = '23514';
  END IF;

  -- A non-carry row may become a carry only while it is still unpaid. Paid
  -- rows are protected from being converted back into carry receivables.
  IF v_new_kind = 'IRISAN_CARRY' THEN
    IF v_old_status = 'PAID' THEN
      RAISE EXCEPTION 'a PAID row cannot become IRISAN_CARRY'
        USING ERRCODE = '23514';
    END IF;
    IF v_new_status <> 'UNPAID' THEN
      RAISE EXCEPTION 'a new IRISAN_CARRY must be UNPAID'
        USING ERRCODE = '23514';
    END IF;
    IF v_new_category = 'IRISAN' OR coalesce(NEW.penalty, 0) <> 0 THEN
      RAISE EXCEPTION 'IRISAN_CARRY must use a normal category and zero penalty'
        USING ERRCODE = '23514';
    END IF;
  END IF;

  RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_billings_carry_transition_guard ON public.billings;
CREATE TRIGGER trg_billings_carry_transition_guard
BEFORE INSERT OR UPDATE OF status, irisan_kind, amount, penalty, category
ON public.billings
FOR EACH ROW
EXECUTE FUNCTION public.enforce_irisan_carry_transition();

COMMENT ON CONSTRAINT billings_irisan_carry_unpaid_check ON public.billings IS
  'IRISAN_CARRY is an UNPAID-only classification. Paid carry rows are invalid.';

COMMENT ON FUNCTION public.enforce_irisan_carry_transition() IS
  'Rejects paid carry rows and allows only an atomic UNPAID carry -> NORMAL/PAID close with unchanged amount and penalty. Superuser sessions may use controlled flags for provider-evidenced amount correction or provider-paid closure.';

-- The payment reconciliation trigger is the verified-payment entry point. It
-- must change status and classification in one UPDATE; otherwise the carry
-- guard would reject a legitimate PAID payment as a paid carry row. A direct
-- billing UPDATE without a PAID payment is rejected by the trigger above.
CREATE OR REPLACE FUNCTION public.reconcile_billing_status()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  target_billing_id uuid;
  v_has_paid_payment boolean;
BEGIN
  target_billing_id := COALESCE(NEW.billing_id, OLD.billing_id);

  IF target_billing_id IS NULL THEN
    RETURN COALESCE(NEW, OLD);
  END IF;

  SELECT EXISTS (
    SELECT 1
    FROM public.payments AS p
    WHERE p.billing_id = target_billing_id
      AND p.status = 'PAID'
  ) INTO v_has_paid_payment;

  UPDATE public.billings AS b
  SET status = CASE
      WHEN v_has_paid_payment THEN 'PAID'
      ELSE 'UNPAID'
    END,
    -- Verified payment closes a carry atomically: status and kind change in
    -- this same UPDATE, while amount and penalty remain untouched.
    irisan_kind = CASE
      WHEN v_has_paid_payment AND b.irisan_kind = 'IRISAN_CARRY' THEN 'NORMAL'
      ELSE b.irisan_kind
    END,
    updated_at = now()
  WHERE b.id = target_billing_id;

  RETURN COALESCE(NEW, OLD);
END;
$function$;

COMMENT ON FUNCTION public.reconcile_billing_status() IS
  'Reconciles PAID payments to billings; a paid carry transitions atomically to NORMAL/PAID without changing amount or penalty.';

NOTIFY pgrst, 'reload schema';
