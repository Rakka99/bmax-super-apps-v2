-- Phase 76 carry-transition contract tests.
-- Run inside an explicit transaction and ROLLBACK. This file intentionally has
-- no BEGIN/COMMIT so it can be combined with the migration in one transaction.
DO $tests$
DECLARE
  v_customer uuid;
  v_idpel text;
  v_biller text;
  v_carry uuid;
  v_normal uuid;
  v_bad integer;
  v_status text;
  v_kind text;
  v_amount numeric;
  v_penalty numeric;
BEGIN
  SELECT id, id_pelanggan, biller_id INTO v_customer, v_idpel, v_biller
  FROM public.customers ORDER BY id LIMIT 1;
  IF v_customer IS NULL THEN
    RAISE EXCEPTION 'phase76 test requires at least one customer';
  END IF;

  -- All existing carry rows must be UNPAID before the constraint is validated.
  SELECT count(*) INTO v_bad
  FROM public.billings
  WHERE irisan_kind = 'IRISAN_CARRY' AND status <> 'UNPAID';
  IF v_bad <> 0 THEN
    RAISE EXCEPTION 'phase76 precondition failed: % paid carry rows', v_bad;
  END IF;

  -- A paid carry row cannot be inserted.
  BEGIN
    INSERT INTO public.billings
      (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at)
    VALUES
      (gen_random_uuid(), v_customer, '999920', 100000, 0, 'PAID', 'PREVENTIF', 'IRISAN_CARRY', 0, 'MANUAL', now(), now());
    RAISE EXCEPTION 'phase76 expected paid carry insert to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- A carry row with a penalty cannot be inserted.
  BEGIN
    INSERT INTO public.billings
      (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at)
    VALUES
      (gen_random_uuid(), v_customer, '999921', 100000, 0, 'UNPAID', 'PREVENTIF', 'IRISAN_CARRY', 1, 'MANUAL', now(), now());
    RAISE EXCEPTION 'phase76 expected penalized carry insert to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- Valid UNPAID carry.
  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at)
  VALUES
    (gen_random_uuid(), v_customer, '999922', 100000, 0, 'UNPAID', 'PREVENTIF', 'IRISAN_CARRY', 0, 'MANUAL', now(), now())
  RETURNING id INTO v_carry;

  -- Carry amount is immutable while it remains a carry.
  BEGIN
    UPDATE public.billings SET amount = 100001 WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected carry amount change to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- Carry penalty is immutable while it remains a carry.
  BEGIN
    UPDATE public.billings SET penalty = 1 WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected carry penalty change to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- Carry cannot be marked PAID while it is still classified as carry.
  BEGIN
    UPDATE public.billings SET status = 'PAID' WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected paid carry update to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- Carry cannot be downgraded to NORMAL/UNPAID.
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'NORMAL', status = 'UNPAID', category = 'PREVENTIF'
     WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected carry -> NORMAL/UNPAID to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- Carry cannot become MURNI or REVIEW.
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'IRISAN_MURNI', category = 'IRISAN'
     WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected carry -> MURNI to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- A payment close cannot alter the amount.
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'NORMAL', status = 'PAID', category = 'PREVENTIF', amount = 100001
     WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected carry close amount drift to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- A payment close cannot alter the penalty.
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'NORMAL', status = 'PAID', category = 'PREVENTIF', penalty = 1
     WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected carry close penalty drift to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- A payment close cannot use the IRISAN category.
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'NORMAL', status = 'PAID', category = 'IRISAN'
     WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected IRISAN carry close to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- A direct carry close without a verified PAID payment is rejected.
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'NORMAL', status = 'PAID', category = 'PREVENTIF'
     WHERE id = v_carry;
    RAISE EXCEPTION 'phase76 expected unverified carry close to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  SELECT status, irisan_kind, amount, penalty
    INTO v_status, v_kind, v_amount, v_penalty
  FROM public.billings WHERE id = v_carry;
  IF v_status <> 'UNPAID' OR v_kind <> 'IRISAN_CARRY' OR v_amount <> 100000 OR v_penalty <> 0 THEN
    RAISE EXCEPTION 'phase76 unverified close changed row: %, %, %, %',
      v_status, v_kind, v_amount, v_penalty;
  END IF;

  -- A normal paid row cannot be turned back into a carry.
  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at)
  VALUES
    (gen_random_uuid(), v_customer, '999923', 50000, 0, 'UNPAID', 'PREVENTIF', 'NORMAL', 0, 'MANUAL', now(), now())
  RETURNING id INTO v_normal;
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'IRISAN_CARRY', status = 'PAID'
     WHERE id = v_normal;
    RAISE EXCEPTION 'phase76 expected normal -> paid carry to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- A paid normal row cannot be converted back into an UNPAID carry.
  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at)
  VALUES
    (gen_random_uuid(), v_customer, '999924', 50000, 0, 'PAID', 'PREVENTIF', 'NORMAL', 0, 'MANUAL', now(), now())
  RETURNING id INTO v_normal;
  BEGIN
    UPDATE public.billings
       SET irisan_kind = 'IRISAN_CARRY', status = 'UNPAID'
     WHERE id = v_normal;
    RAISE EXCEPTION 'phase76 expected paid normal -> unpaid carry to fail';
  EXCEPTION WHEN check_violation THEN
    NULL;
  END;

  -- A verified PAID payment must close a carry atomically through the payment
  -- reconciliation trigger, without changing amount or penalty.
  INSERT INTO public.billings
    (id, customer_id, period, amount, admin_bank, status, category, irisan_kind, penalty, source, created_at, updated_at)
  VALUES
    (gen_random_uuid(), v_customer, '999925', 100000, 0, 'UNPAID', 'PREVENTIF', 'IRISAN_CARRY', 0, 'MANUAL', now(), now())
  RETURNING id INTO v_carry;

  INSERT INTO public.payments
    (billing_id, customer_id, idpel, amount, admin_bank, status, reference,
     period, method, biller_id, ulp_id, created_at, paid_at)
  VALUES
    (v_carry, v_customer, v_idpel, 100000, 0, 'PAID',
     'PHASE76-TEST-' || gen_random_uuid()::text, '999925', 'CASH',
     v_biller, NULL, now(), now());

  SELECT status, irisan_kind, amount, penalty
    INTO v_status, v_kind, v_amount, v_penalty
  FROM public.billings WHERE id = v_carry;
  IF v_status <> 'PAID' OR v_kind <> 'NORMAL' OR v_amount <> 100000 OR v_penalty <> 0 THEN
    RAISE EXCEPTION 'phase76 paid-payment transition produced wrong row: %, %, %, %',
      v_status, v_kind, v_amount, v_penalty;
  END IF;

  RAISE NOTICE 'phase76 carry transition tests PASS';
END
$tests$;
