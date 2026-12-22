-- ============================================================================
-- PHASE 89 - KOREKSI TERKONTROL AMOUNT IRISAN_CARRY
-- ============================================================================
-- Latar belakang:
--   IRISAN_CARRY mengunci amount dan penalty. Namun RPTAG provider untuk
--   periode carry dapat memuat denda bulanan yang belum masuk ke amount lokal
--   (amount = provider_amount - penalty). Selisihnya persis jadwal denda daya.
--
-- Perubahan:
--   Trigger tetap menolak perubahan amount pada operasi normal. Perubahan
--   amount hanya diizinkan bila:
--     - session flag bmax.allow_carry_amount_correction = 'on',
--     - session_user postgres/supabase_admin,
--     - penalty tidak berubah dan tetap 0.
--
--   Tidak ada perubahan pada aturan close carry: close tetap wajib PAID,
--   amount/penalty tidak berubah, dan harus ada payment PAID terverifikasi.
-- ============================================================================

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

COMMENT ON FUNCTION public.enforce_irisan_carry_transition() IS
  'Rejects paid carry rows and allows only an atomic UNPAID carry -> NORMAL/PAID close with unchanged amount and penalty. Amount may be corrected only by a superuser session with bmax.allow_carry_amount_correction=on while penalty stays zero. Provider-paid closure may bypass the local payment check only with bmax.allow_carry_provider_paid_close=on.';
