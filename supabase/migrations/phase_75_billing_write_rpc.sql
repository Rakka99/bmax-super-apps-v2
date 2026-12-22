-- =============================================================================
-- PHASE 75 — VERSIONED BILLING WRITE RPC
-- =============================================================================
-- Goal:
--   Every existing-billing write from the edge and worker goes through one
--   transaction that locks the row, checks the caller's expected version, and
--   refuses stale writes. A stale batch therefore cannot overwrite a payment
--   or a carry classification.
--
-- Additive migration. It does not rewrite billing data.
-- =============================================================================

ALTER TABLE public.billings
  ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 1;

COMMENT ON COLUMN public.billings.version IS
  'Optimistic-concurrency version. Incremented by trigger on every UPDATE.';

-- Every UPDATE, including writes that bypass the RPC, advances the version.
-- That keeps direct/legacy writers detectable by the next versioned writer.
CREATE OR REPLACE FUNCTION public.bump_billing_version()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $function$
BEGIN
  NEW.version := OLD.version + 1;
  RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_billings_version ON public.billings;
CREATE TRIGGER trg_billings_version
BEFORE UPDATE ON public.billings
FOR EACH ROW
EXECUTE FUNCTION public.bump_billing_version();

-- -----------------------------------------------------------------------------
-- UPDATE RPC
-- -----------------------------------------------------------------------------
-- Returns JSON instead of raising expected concurrency/business conflicts so
-- callers can skip and retry without turning a normal race into a failed job.
CREATE OR REPLACE FUNCTION public.apply_billing_write(
  p_billing_id uuid,
  p_expected_version bigint,
  p_patch jsonb,
  p_writer text,
  p_job_id text DEFAULT NULL,
  p_reason text DEFAULT NULL,
  p_allow_paid_override boolean DEFAULT false
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
  v_old public.billings%ROWTYPE;
  v_new public.billings%ROWTYPE;
  v_key text;
  v_writer text := upper(btrim(coalesce(p_writer, '')));
  v_carry_close boolean := false;
  v_has_paid_payment boolean := false;
  v_allowed constant text[] := ARRAY[
    'status', 'amount', 'admin_bank', 'category', 'irisan_kind', 'penalty',
    'due_date', 'biller_id', 'ulp_id', 'source', 'external_reference',
    'synced_at', 'rbm_code', 'stand_meter', 'nominal_status',
    'nominal_source', 'nominal_checked_at', 'updated_at'
  ];
BEGIN
  IF p_billing_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_ARGUMENT',
      'message', 'p_billing_id is required');
  END IF;
  IF p_expected_version IS NULL OR p_expected_version < 1 THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_ARGUMENT',
      'message', 'p_expected_version must be >= 1');
  END IF;
  IF v_writer NOT IN ('EDGE', 'WORKER', 'RECOVERY', 'PAYMENT', 'ADMIN', 'MIGRATION', 'TEST') THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_ARGUMENT',
      'message', 'unknown writer');
  END IF;
  IF p_patch IS NULL OR jsonb_typeof(p_patch) <> 'object' THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_ARGUMENT',
      'message', 'p_patch must be a JSON object');
  END IF;

  FOR v_key IN SELECT jsonb_object_keys(p_patch) LOOP
    IF NOT (v_key = ANY (v_allowed)) THEN
      RETURN jsonb_build_object('ok', false, 'code', 'FIELD_NOT_ALLOWED',
        'field', v_key);
    END IF;
  END LOOP;

  -- Serialize all writers for this row, then compare the version while the
  -- row is locked. This is the core stale-batch protection.
  SELECT * INTO v_old
  FROM public.billings
  WHERE id = p_billing_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'code', 'NOT_FOUND');
  END IF;

  IF v_old.version IS DISTINCT FROM p_expected_version THEN
    RETURN jsonb_build_object(
      'ok', false,
      'code', 'VERSION_CONFLICT',
      'current_version', v_old.version,
      'billing', to_jsonb(v_old)
    );
  END IF;

  v_new := jsonb_populate_record(v_old, p_patch);
  -- Immutable identity/timestamp fields.
  v_new.id := v_old.id;
  v_new.customer_id := v_old.customer_id;
  v_new.period := v_old.period;
  v_new.created_at := v_old.created_at;
  v_new.version := v_old.version;
  v_new.updated_at := now();

  v_new.status := upper(coalesce(v_new.status, ''));
  v_new.category := upper(coalesce(v_new.category, ''));
  v_new.irisan_kind := upper(coalesce(v_new.irisan_kind, ''));
  v_new.nominal_status := upper(coalesce(v_new.nominal_status, ''));

  IF v_new.status NOT IN ('UNPAID', 'PAID')
     OR v_new.category NOT IN ('PREVENTIF', 'KOREKTIF', 'IRISAN')
     OR v_new.irisan_kind NOT IN ('NORMAL', 'IRISAN_MURNI', 'IRISAN_CARRY', 'IRISAN_REVIEW')
     OR v_new.nominal_status NOT IN ('AVAILABLE', 'PENDING', 'UNAVAILABLE')
     OR v_new.penalty IS NULL OR v_new.penalty < 0
     OR v_new.admin_bank IS NULL OR v_new.admin_bank < 0
     OR (v_new.amount IS NOT NULL AND v_new.amount < 0)
  THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_WRITE',
      'message', 'invalid status/category/kind/penalty/amount');
  END IF;

  -- Match the phase-74 trigger: historical rows are exempt because the app
  -- still carries legacy IRISAN/NORMAL combinations before period 202611.
  IF v_new.period >= '202611' THEN
    IF v_new.category = 'IRISAN'
       AND v_new.irisan_kind NOT IN ('IRISAN_MURNI', 'IRISAN_REVIEW')
    THEN
      RETURN jsonb_build_object('ok', false, 'code', 'INVALID_WRITE',
        'message', 'IRISAN category requires IRISAN_MURNI/IRISAN_REVIEW');
    END IF;
    IF v_new.irisan_kind IN ('IRISAN_MURNI', 'IRISAN_REVIEW')
       AND v_new.category <> 'IRISAN'
    THEN
      RETURN jsonb_build_object('ok', false, 'code', 'INVALID_WRITE',
        'message', 'IRISAN_MURNI/IRISAN_REVIEW requires IRISAN category');
    END IF;
  END IF;
  IF v_new.irisan_kind = 'IRISAN_CARRY'
     AND (v_new.category = 'IRISAN' OR v_new.penalty <> 0)
  THEN
    RETURN jsonb_build_object('ok', false, 'code', 'CARRY_PROTECTED',
      'message', 'IRISAN_CARRY must stay on a normal category with zero penalty');
  END IF;

  -- Carry rows are immutable as receivables. The only allowed classification
  -- change is the explicit close to NORMAL/PAID; amount and penalty cannot be
  -- changed by a refresh.
  IF v_old.irisan_kind = 'IRISAN_CARRY' THEN
    IF v_new.amount IS DISTINCT FROM v_old.amount THEN
      RETURN jsonb_build_object('ok', false, 'code', 'CARRY_PROTECTED',
        'message', 'IRISAN_CARRY amount is immutable',
        'current_version', v_old.version);
    END IF;

    IF v_new.irisan_kind = 'IRISAN_CARRY' THEN
      IF v_new.status = 'PAID' THEN
        RETURN jsonb_build_object('ok', false, 'code', 'CARRY_TRANSITION_REQUIRED',
          'message', 'closing a carry requires NORMAL/PAID');
      END IF;
    ELSIF v_new.irisan_kind = 'NORMAL' THEN
      IF v_new.status <> 'PAID'
         OR v_new.category = 'IRISAN'
         OR v_new.penalty <> 0
      THEN
        RETURN jsonb_build_object('ok', false, 'code', 'CARRY_TRANSITION_REQUIRED',
          'message', 'carry may close only as NORMAL/PREVENTIF|KOREKTIF, PAID, penalty 0');
      END IF;
      v_carry_close := true;
    ELSE
      RETURN jsonb_build_object('ok', false, 'code', 'CARRY_PROTECTED',
        'message', 'IRISAN_CARRY cannot become MURNI/REVIEW');
    END IF;
  END IF;

  IF v_carry_close THEN
    SELECT EXISTS (
      SELECT 1
      FROM public.payments AS p
      WHERE p.billing_id = p_billing_id
        AND p.status = 'PAID'
    ) INTO v_has_paid_payment;
    IF NOT v_has_paid_payment THEN
      RETURN jsonb_build_object('ok', false, 'code', 'CARRY_PROTECTED',
        'message', 'verified PAID payment required to close IRISAN_CARRY');
    END IF;
  END IF;

  -- A stale or ordinary refresh must not turn a paid row back into UNPAID or
  -- reclassify it. Recovery/demotion paths must opt in explicitly.
  IF v_old.status = 'PAID'
     AND NOT v_carry_close
     AND (
       v_new.status <> 'PAID'
       OR v_new.category IS DISTINCT FROM v_old.category
       OR v_new.irisan_kind IS DISTINCT FROM v_old.irisan_kind
       OR v_new.penalty IS DISTINCT FROM v_old.penalty
     )
     AND NOT coalesce(p_allow_paid_override, false)
  THEN
    RETURN jsonb_build_object('ok', false, 'code', 'PAID_PROTECTED',
      'message', 'paid billing requires explicit override');
  END IF;

  IF v_new.status = 'PAID'
     AND v_new.amount IS NULL
     AND v_new.nominal_status <> 'UNAVAILABLE'
  THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_WRITE',
      'message', 'PAID without amount requires nominal_status=UNAVAILABLE');
  END IF;

  UPDATE public.billings
  SET
    status = v_new.status,
    amount = v_new.amount,
    admin_bank = v_new.admin_bank,
    category = v_new.category,
    irisan_kind = v_new.irisan_kind,
    penalty = v_new.penalty,
    due_date = v_new.due_date,
    biller_id = v_new.biller_id,
    ulp_id = v_new.ulp_id,
    source = v_new.source,
    external_reference = v_new.external_reference,
    synced_at = v_new.synced_at,
    rbm_code = v_new.rbm_code,
    stand_meter = v_new.stand_meter,
    nominal_status = v_new.nominal_status,
    nominal_source = v_new.nominal_source,
    nominal_checked_at = v_new.nominal_checked_at,
    updated_at = now()
  WHERE id = p_billing_id
    AND version = p_expected_version
  RETURNING * INTO v_new;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'code', 'VERSION_CONFLICT');
  END IF;

  RETURN jsonb_build_object(
    'ok', true,
    'code', 'UPDATED',
    'previous_version', v_old.version,
    'version', v_new.version,
    'billing', to_jsonb(v_new)
  );
EXCEPTION
  WHEN check_violation OR foreign_key_violation OR not_null_violation
    OR invalid_text_representation OR numeric_value_out_of_range THEN
    RETURN jsonb_build_object(
      'ok', false,
      'code', 'INVALID_WRITE',
      'sqlstate', SQLSTATE,
      'message', SQLERRM
    );
END;
$function$;

REVOKE ALL ON FUNCTION public.apply_billing_write(uuid, bigint, jsonb, text, text, text, boolean)
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.apply_billing_write(uuid, bigint, jsonb, text, text, text, boolean)
  TO service_role;

COMMENT ON FUNCTION public.apply_billing_write(uuid, bigint, jsonb, text, text, text, boolean) IS
  'Serialized/versioned billing UPDATE. Expected version conflicts return JSON with code=VERSION_CONFLICT.';

-- -----------------------------------------------------------------------------
-- INSERT RPC
-- -----------------------------------------------------------------------------
-- Inserts once per (customer_id, period). If a row already exists it returns
-- ALREADY_EXISTS and the current version instead of updating/overwriting it.
CREATE OR REPLACE FUNCTION public.insert_billing_if_absent(
  p_payload jsonb,
  p_writer text,
  p_job_id text DEFAULT NULL,
  p_reason text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
  v_candidate public.billings%ROWTYPE;
  v_inserted public.billings%ROWTYPE;
  v_existing public.billings%ROWTYPE;
  v_key text;
  v_writer text := upper(btrim(coalesce(p_writer, '')));
  v_allowed constant text[] := ARRAY[
    'customer_id', 'period', 'amount', 'admin_bank', 'status', 'category',
    'irisan_kind', 'due_date', 'biller_id', 'ulp_id', 'source',
    'external_reference', 'synced_at', 'penalty', 'rbm_code', 'stand_meter',
    'nominal_status', 'nominal_source', 'nominal_checked_at',
    'created_at', 'updated_at'
  ];
BEGIN
  IF v_writer NOT IN ('EDGE', 'WORKER', 'RECOVERY', 'PAYMENT', 'ADMIN', 'MIGRATION', 'TEST') THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_ARGUMENT',
      'message', 'unknown writer');
  END IF;
  IF p_payload IS NULL OR jsonb_typeof(p_payload) <> 'object' THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_ARGUMENT',
      'message', 'p_payload must be a JSON object');
  END IF;

  FOR v_key IN SELECT jsonb_object_keys(p_payload) LOOP
    IF NOT (v_key = ANY (v_allowed)) THEN
      RETURN jsonb_build_object('ok', false, 'code', 'FIELD_NOT_ALLOWED',
        'field', v_key);
    END IF;
  END LOOP;

  v_candidate := jsonb_populate_record(null::public.billings, p_payload);
  IF v_candidate.customer_id IS NULL OR v_candidate.period IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_WRITE',
      'message', 'customer_id and period are required');
  END IF;

  v_candidate.id := gen_random_uuid();
  v_candidate.version := 1;
  v_candidate.created_at := now();
  v_candidate.updated_at := now();
  v_candidate.status := upper(coalesce(v_candidate.status, 'UNPAID'));
  v_candidate.category := upper(coalesce(v_candidate.category, 'PREVENTIF'));
  v_candidate.irisan_kind := upper(coalesce(v_candidate.irisan_kind, 'NORMAL'));
  v_candidate.nominal_status := upper(coalesce(v_candidate.nominal_status, 'AVAILABLE'));
  v_candidate.admin_bank := coalesce(v_candidate.admin_bank, 0);
  v_candidate.penalty := coalesce(v_candidate.penalty, 0);
  v_candidate.source := coalesce(v_candidate.source, 'API');
  IF v_candidate.status <> 'PAID' AND v_candidate.amount IS NULL THEN
    v_candidate.amount := 0;
  END IF;

  IF v_candidate.status NOT IN ('UNPAID', 'PAID')
     OR v_candidate.category NOT IN ('PREVENTIF', 'KOREKTIF', 'IRISAN')
     OR v_candidate.irisan_kind NOT IN ('NORMAL', 'IRISAN_MURNI', 'IRISAN_CARRY', 'IRISAN_REVIEW')
     OR v_candidate.nominal_status NOT IN ('AVAILABLE', 'PENDING', 'UNAVAILABLE')
     OR v_candidate.penalty < 0
     OR v_candidate.admin_bank < 0
     OR (v_candidate.amount IS NOT NULL AND v_candidate.amount < 0)
     OR (v_candidate.status = 'PAID' AND v_candidate.amount IS NULL AND v_candidate.nominal_status <> 'UNAVAILABLE')
     OR (v_candidate.irisan_kind = 'IRISAN_CARRY'
         AND (v_candidate.category = 'IRISAN' OR v_candidate.penalty <> 0 OR v_candidate.status = 'PAID'))
  THEN
    RETURN jsonb_build_object('ok', false, 'code', 'INVALID_WRITE',
      'message', 'invalid status/category/kind/nominal/penalty/amount');
  END IF;

  INSERT INTO public.billings (
    id, customer_id, period, amount, admin_bank, status, category,
    due_date, biller_id, ulp_id, created_at, updated_at, source,
    external_reference, synced_at, penalty, rbm_code, stand_meter,
    nominal_status, nominal_source, nominal_checked_at, irisan_kind, version
  ) VALUES (
    v_candidate.id, v_candidate.customer_id, v_candidate.period,
    v_candidate.amount, v_candidate.admin_bank, v_candidate.status,
    v_candidate.category, v_candidate.due_date, v_candidate.biller_id,
    v_candidate.ulp_id, v_candidate.created_at, v_candidate.updated_at,
    v_candidate.source, v_candidate.external_reference,
    v_candidate.synced_at, v_candidate.penalty, v_candidate.rbm_code,
    v_candidate.stand_meter, v_candidate.nominal_status,
    v_candidate.nominal_source, v_candidate.nominal_checked_at,
    v_candidate.irisan_kind, v_candidate.version
  )
  ON CONFLICT (customer_id, period) DO NOTHING
  RETURNING * INTO v_inserted;

  IF v_inserted.id IS NOT NULL THEN
    RETURN jsonb_build_object(
      'ok', true,
      'code', 'CREATED',
      'version', v_inserted.version,
      'billing', to_jsonb(v_inserted)
    );
  END IF;

  SELECT * INTO v_existing
  FROM public.billings
  WHERE customer_id = v_candidate.customer_id
    AND period = v_candidate.period
  FOR UPDATE;

  RETURN jsonb_build_object(
    'ok', false,
    'code', 'ALREADY_EXISTS',
    'current_version', v_existing.version,
    'billing', to_jsonb(v_existing)
  );
EXCEPTION
  WHEN check_violation OR foreign_key_violation OR not_null_violation
    OR invalid_text_representation OR numeric_value_out_of_range THEN
    RETURN jsonb_build_object(
      'ok', false,
      'code', 'INVALID_WRITE',
      'sqlstate', SQLSTATE,
      'message', SQLERRM
    );
END;
$function$;

REVOKE ALL ON FUNCTION public.insert_billing_if_absent(jsonb, text, text, text)
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.insert_billing_if_absent(jsonb, text, text, text)
  TO service_role;

COMMENT ON FUNCTION public.insert_billing_if_absent(jsonb, text, text, text) IS
  'Insert-once billing RPC. Existing rows are returned as ALREADY_EXISTS and are never overwritten.';

NOTIFY pgrst, 'reload schema';
