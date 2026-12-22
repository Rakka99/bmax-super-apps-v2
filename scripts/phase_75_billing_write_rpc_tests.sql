-- Phase 75 RPC contract tests.
-- Run inside an explicit transaction and ROLLBACK. This file intentionally has
-- no BEGIN/COMMIT so it can be combined with the migration in one transaction.
DO $tests$
DECLARE
  v_customer uuid;
  v_id uuid;
  v_version bigint;
  v_new_version bigint;
  v_check bigint;
  v_result jsonb;
  v_carry uuid;
  v_paid uuid;
BEGIN
  SELECT id INTO v_customer FROM public.customers ORDER BY id LIMIT 1;
  IF v_customer IS NULL THEN
    RAISE EXCEPTION 'phase75 test requires at least one customer';
  END IF;

  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at, version)
  VALUES
    (gen_random_uuid(), v_customer, '999912', 100000, 0, 'UNPAID', 'PREVENTIF', 'NORMAL', 0, 'MANUAL', now(), now(), 1)
  RETURNING id, version INTO v_id, v_version;

  v_result := public.apply_billing_write(
    v_id, v_version, '{"amount":120000}'::jsonb, 'TEST', 'test-rpc', 'RPC_TEST'
  );
  IF coalesce((v_result->>'ok')::boolean, false) IS NOT TRUE THEN
    RAISE EXCEPTION 'phase75 update failed: %', v_result;
  END IF;
  v_new_version := (v_result->>'version')::bigint;
  IF v_new_version <> v_version + 1 THEN
    RAISE EXCEPTION 'phase75 version did not increment: old=% new=%', v_version, v_new_version;
  END IF;

  v_result := public.apply_billing_write(
    v_id, v_version, '{"amount":130000}'::jsonb, 'TEST', 'test-rpc', 'STALE_UPDATE'
  );
  IF v_result->>'code' <> 'VERSION_CONFLICT' THEN
    RAISE EXCEPTION 'phase75 stale update was not rejected: %', v_result;
  END IF;
  SELECT version INTO v_check FROM public.billings WHERE id = v_id;
  IF v_check <> v_new_version THEN
    RAISE EXCEPTION 'phase75 stale write changed version: expected=% actual=%', v_new_version, v_check;
  END IF;

  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at, version)
  VALUES
    (gen_random_uuid(), v_customer, '999913', 100000, 0, 'UNPAID', 'PREVENTIF', 'IRISAN_CARRY', 0, 'MANUAL', now(), now(), 1)
  RETURNING id INTO v_carry;

  v_result := public.apply_billing_write(
    v_carry, 1, '{"category":"KOREKTIF","irisan_kind":"NORMAL"}'::jsonb, 'TEST', 'test-rpc', 'CARRY_WITHOUT_PAID'
  );
  IF v_result->>'code' <> 'CARRY_TRANSITION_REQUIRED' THEN
    RAISE EXCEPTION 'phase75 carry transition without PAID was not rejected: %', v_result;
  END IF;

  v_result := public.apply_billing_write(
    v_carry, 1, '{"amount":99999}'::jsonb, 'TEST', 'test-rpc', 'CARRY_AMOUNT_CHANGE'
  );
  IF v_result->>'code' <> 'CARRY_PROTECTED' THEN
    RAISE EXCEPTION 'phase75 carry amount change was not rejected: %', v_result;
  END IF;

  -- A direct carry close is not a verified payment. Phase 76 requires a PAID
  -- payment row and performs the close through payment reconciliation.
  v_result := public.apply_billing_write(
    v_carry, 1, '{"status":"PAID","category":"PREVENTIF","irisan_kind":"NORMAL"}'::jsonb,
    'TEST', 'test-rpc', 'CARRY_CLOSE_WITHOUT_PAYMENT'
  );
  IF v_result->>'code' <> 'CARRY_PROTECTED' THEN
    RAISE EXCEPTION 'phase75 carry close without verified payment was not rejected: %', v_result;
  END IF;

  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, nominal_status, created_at, updated_at, version)
  VALUES
    (gen_random_uuid(), v_customer, '999914', 100000, 0, 'PAID', 'PREVENTIF', 'NORMAL', 0, 'MANUAL', 'AVAILABLE', now(), now(), 1)
  RETURNING id INTO v_paid;

  v_result := public.apply_billing_write(
    v_paid, 1, '{"status":"UNPAID"}'::jsonb, 'TEST', 'test-rpc', 'PAID_WITHOUT_OVERRIDE'
  );
  IF v_result->>'code' <> 'PAID_PROTECTED' THEN
    RAISE EXCEPTION 'phase75 paid demotion without override was not rejected: %', v_result;
  END IF;

  v_result := public.apply_billing_write(
    v_paid, 1, '{"status":"UNPAID"}'::jsonb, 'TEST', 'test-rpc', 'PAID_OVERRIDE', true
  );
  IF coalesce((v_result->>'ok')::boolean, false) IS NOT TRUE THEN
    RAISE EXCEPTION 'phase75 explicit paid override failed: %', v_result;
  END IF;

  -- Historical legacy rows may still be IRISAN/NORMAL (period < 202611).
  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at, version)
  VALUES
    (gen_random_uuid(), v_customer, '190001', 100000, 0, 'UNPAID', 'IRISAN', 'NORMAL', 0, 'MANUAL', now(), now(), 1)
  RETURNING id INTO v_id;
  v_result := public.apply_billing_write(
    v_id, 1, '{"amount":120000}'::jsonb, 'TEST', 'test-rpc', 'HISTORICAL_LEGACY_TAXONOMY'
  );
  IF coalesce((v_result->>'ok')::boolean, false) IS NOT TRUE THEN
    RAISE EXCEPTION 'phase75 historical legacy taxonomy update failed: %', v_result;
  END IF;

  v_result := public.insert_billing_if_absent(
    jsonb_build_object(
      'customer_id', v_customer,
      'period', '999918',
      'amount', 50000,
      'status', 'UNPAID',
      'category', 'IRISAN',
      'irisan_kind', 'IRISAN_CARRY',
      'penalty', 0
    ),
    'TEST', 'test-rpc', 'INSERT_CARRY_WITH_IRISAN_CATEGORY'
  );
  IF v_result->>'code' <> 'INVALID_WRITE' THEN
    RAISE EXCEPTION 'phase75 invalid carry insert was not rejected: %', v_result;
  END IF;

  v_result := public.insert_billing_if_absent(
    jsonb_build_object(
      'customer_id', v_customer,
      'period', '999917',
      'amount', null,
      'status', 'PAID',
      'category', 'PREVENTIF',
      'irisan_kind', 'NORMAL',
      'penalty', 0,
      'nominal_status', 'AVAILABLE'
    ),
    'TEST', 'test-rpc', 'INSERT_PAID_WITHOUT_AMOUNT'
  );
  IF v_result->>'code' <> 'INVALID_WRITE' THEN
    RAISE EXCEPTION 'phase75 paid insert without amount was not rejected: %', v_result;
  END IF;

  v_result := public.insert_billing_if_absent(
    jsonb_build_object(
      'customer_id', v_customer,
      'period', '999912',
      'amount', 100000,
      'status', 'UNPAID',
      'category', 'PREVENTIF',
      'irisan_kind', 'NORMAL',
      'penalty', 0
    ),
    'TEST', 'test-rpc', 'INSERT_ONCE_EXISTING'
  );
  IF v_result->>'code' <> 'ALREADY_EXISTS' THEN
    RAISE EXCEPTION 'phase75 insert-once did not return ALREADY_EXISTS: %', v_result;
  END IF;

  RAISE NOTICE 'phase75 RPC contract tests PASS';
END
$tests$;
