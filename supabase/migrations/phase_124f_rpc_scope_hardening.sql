-- Phase 124f: RPC scope hardening (PPOB per ULP, broadcast, admin global-only, legacy leaks)
-- Rules:
--   * Only active global ADMIN (ulp_id NULL/blank) may cross ULP / run global operations.
--   * ADMIN/SUPERVISOR with ULP are scoped to their own ULP.
--   * BILLER must have valid active biller mapping; own biller only; shared RBM SAKOTA% hidden.
--   * No signature / return type changes. No business data changes.
--   * Rollback = previous definitions captured in .work/phase_124_20261219/live_defs_all.

-- ---------------------------------------------------------------------------
-- 0. Helpers
-- ---------------------------------------------------------------------------
-- NULL only for active global ADMIN; own ULP text for an active PPOB admin
-- (profile role ADMIN/SUPERVISOR + non-blank ULP); sentinel otherwise.
create or replace function public.ppob_admin_ulp_scope()
returns text
language sql
stable
security definer
set search_path to ''
as $function$
  select case
    when public.is_global_admin() then null
    when public.ppob_is_admin()
         and public.current_profile_role() in ('ADMIN', 'SUPERVISOR')
         and nullif(btrim(coalesce(public.current_profile_ulp_id(), '')), '') is not null
      then public.current_profile_ulp_id()
    else '__FORBIDDEN_ULP_SCOPE__'
  end
$function$;

create or replace function public.admin_assert_global_access()
returns text
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  v_uid  uuid := auth.uid();
  v_role text;
  v_ulp  text;
begin
  if v_uid is null then
    raise exception 'AUTH_REQUIRED' using errcode = '42501';
  end if;
  select upper(coalesce(p.role::text, '')),
         nullif(btrim(coalesce(p.ulp_id::text, '')), '')
    into v_role, v_ulp
  from public.profiles p
  where p.id = v_uid and p.active = true
  limit 1;
  if v_role = 'ADMIN' and v_ulp is null then
    return v_role;
  end if;
  raise exception 'FORBIDDEN_GLOBAL_OPERATION' using errcode = '42501';
end;
$function$;

-- ---------------------------------------------------------------------------
-- 1. PPOB admin: per-ULP scope for member/topup/balance/transaction ops
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.ppob_admin_home()
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_settings public.ppob_settings%ROWTYPE;
    v_result   jsonb;
    v_scope    text;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_settings FROM public.ppob_settings WHERE id = 1;

    SELECT jsonb_build_object(
        'enabled', coalesce(v_settings.enabled, false),
        'pay_enabled', coalesce(v_settings.pay_enabled, false),
        'members', (
            SELECT count(*) FROM public.ppob_members m
            JOIN public.profiles p ON p.id = m.user_id
            WHERE m.active
              AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
        ),
        'total_balance', (
            SELECT coalesce(sum(w.balance), 0) FROM public.ppob_wallets w
            JOIN public.profiles p ON p.id = w.user_id
            WHERE (v_scope IS NULL OR p.ulp_id::text = v_scope)
        ),
        'pending_topups', (
            SELECT count(*) FROM public.ppob_topups t
            JOIN public.profiles p ON p.id = t.user_id
            WHERE t.status = 'PENDING'
              AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
        ),
        'pending_topup_amount', (
            SELECT coalesce(sum(t.amount), 0) FROM public.ppob_topups t
            JOIN public.profiles p ON p.id = t.user_id
            WHERE t.status = 'PENDING'
              AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
        ),
        'unresolved', (
            SELECT count(*) FROM public.ppob_transactions t
            JOIN public.profiles p ON p.id = t.user_id
            WHERE t.status IN ('PENDING', 'PROCESSING', 'UNKNOWN')
              AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
        ),
        'today', (
            SELECT jsonb_build_object(
                'count', count(*),
                'volume', coalesce(sum(t.total_customer), 0),
                'margin', coalesce(sum(t.admin_fee), 0)
            )
            FROM public.ppob_transactions t
            JOIN public.profiles p ON p.id = t.user_id
            WHERE t.status = 'SUCCESS'
              AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
              AND (t.paid_at AT TIME ZONE 'Asia/Jakarta')::date =
                  (now() AT TIME ZONE 'Asia/Jakarta')::date
        )
    ) INTO v_result;

    RETURN v_result;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_list_members()
 RETURNS TABLE(user_id uuid, full_name text, email text, username text, role text, active boolean, balance bigint, admin_fee_default bigint, admin_fee_min bigint, admin_fee_max bigint, can_edit_fee boolean, created_at timestamp with time zone)
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_scope text;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    RETURN QUERY
    SELECT m.user_id, p.full_name, p.email, p.username, m.role, m.active,
           coalesce(w.balance, 0), m.admin_fee_default, m.admin_fee_min,
           m.admin_fee_max, m.can_edit_fee, m.created_at
    FROM public.ppob_members m
    JOIN public.profiles p ON p.id = m.user_id
    LEFT JOIN public.ppob_wallets w ON w.user_id = m.user_id
    WHERE (v_scope IS NULL OR p.ulp_id::text = v_scope)
    ORDER BY p.full_name;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_list_topups(p_status text DEFAULT 'PENDING'::text)
 RETURNS TABLE(id uuid, user_id uuid, full_name text, username text, amount bigint, method text, proof_path text, status text, note text, created_at timestamp with time zone, reviewed_at timestamp with time zone, balance bigint)
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_scope text;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    RETURN QUERY
    SELECT t.id, t.user_id, p.full_name, p.username, t.amount, t.method,
           t.proof_path, t.status, t.note, t.created_at, t.reviewed_at,
           coalesce(w.balance, 0)
    FROM public.ppob_topups t
    JOIN public.profiles p ON p.id = t.user_id
    LEFT JOIN public.ppob_wallets w ON w.user_id = t.user_id
    WHERE (p_status IS NULL OR btrim(p_status) = '' OR upper(t.status) = upper(btrim(p_status)))
      AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
    ORDER BY t.created_at DESC
    LIMIT 100;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_review_topup(p_topup_id uuid, p_approve boolean, p_note text DEFAULT NULL::text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_actor  uuid := auth.uid();
    v_topup  public.ppob_topups%ROWTYPE;
    v_wallet public.ppob_wallets%ROWTYPE;
    v_before jsonb;
    v_scope  text;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_topup FROM public.ppob_topups WHERE id = p_topup_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TOPUP_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF v_scope IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM public.profiles p
        WHERE p.id = v_topup.user_id AND p.ulp_id::text = v_scope
    ) THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF v_topup.status <> 'PENDING' THEN
        RAISE EXCEPTION 'PPOB_TOPUP_ALREADY_REVIEWED' USING ERRCODE = '22023';
    END IF;
    -- Cegah self-approval: pengaju tidak boleh menyetujui dananya sendiri.
    IF v_topup.user_id = v_actor THEN
        RAISE EXCEPTION 'PPOB_SELF_APPROVAL' USING ERRCODE = '42501';
    END IF;

    v_before := to_jsonb(v_topup);

    IF p_approve THEN
        INSERT INTO public.ppob_wallets (user_id)
        VALUES (v_topup.user_id)
        ON CONFLICT (user_id) DO NOTHING;

        SELECT * INTO v_wallet
        FROM public.ppob_wallets
        WHERE user_id = v_topup.user_id
        FOR UPDATE;

        UPDATE public.ppob_wallets
        SET balance = balance + v_topup.amount, updated_at = now()
        WHERE user_id = v_topup.user_id
        RETURNING * INTO v_wallet;

        INSERT INTO public.ppob_wallet_ledger
            (user_id, delta, balance_after, kind, ref_type, ref_id, note, created_by)
        VALUES
            (v_topup.user_id, v_topup.amount, v_wallet.balance, 'TOPUP', 'TOPUP',
             v_topup.id, 'Top up disetujui', v_actor)
        ON CONFLICT (kind, ref_type, ref_id) DO NOTHING;

        UPDATE public.ppob_topups
        SET status = 'APPROVED', note = nullif(btrim(coalesce(p_note, '')), ''),
            reviewed_by = v_actor, reviewed_at = now()
        WHERE id = p_topup_id
        RETURNING * INTO v_topup;
    ELSE
        UPDATE public.ppob_topups
        SET status = 'REJECTED', note = nullif(btrim(coalesce(p_note, '')), ''),
            reviewed_by = v_actor, reviewed_at = now()
        WHERE id = p_topup_id
        RETURNING * INTO v_topup;
    END IF;

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, before, after)
    VALUES (v_actor, CASE WHEN p_approve THEN 'APPROVE_TOPUP' ELSE 'REJECT_TOPUP' END,
            'ppob_topups', p_topup_id::text, v_before, to_jsonb(v_topup));

    RETURN jsonb_build_object(
        'status', v_topup.status,
        'balance', (SELECT balance FROM public.ppob_wallets WHERE user_id = v_topup.user_id)
    );
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_adjust_balance(p_user_id uuid, p_delta bigint, p_note text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_actor  uuid := auth.uid();
    v_wallet public.ppob_wallets%ROWTYPE;
    v_ref    uuid := gen_random_uuid();
    v_role   text;
    v_scope  text;
BEGIN
    PERFORM public.ppob_ensure_member();
    v_role := public.ppob_current_role();
    IF v_role IS NULL OR v_role NOT IN ('OWNER', 'ADMIN') THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF v_scope IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM public.profiles p
        WHERE p.id = p_user_id AND p.ulp_id::text = v_scope
    ) THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    -- ADMIN boleh mengisi (kredit) saldo mitra; hanya OWNER yang boleh menarik.
    IF p_delta < 0 AND v_role <> 'OWNER' THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
    END IF;
    IF v_actor = p_user_id THEN
        RAISE EXCEPTION 'PPOB_SELF_ADJUSTMENT' USING ERRCODE = '42501';
    END IF;
    IF p_delta IS NULL OR p_delta = 0 THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;
    IF p_note IS NULL OR btrim(p_note) = '' THEN
        RAISE EXCEPTION 'PPOB_NOTE_REQUIRED' USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.ppob_wallets (user_id)
    VALUES (p_user_id)
    ON CONFLICT (user_id) DO NOTHING;

    SELECT * INTO v_wallet FROM public.ppob_wallets WHERE user_id = p_user_id FOR UPDATE;
    IF v_wallet.balance + p_delta < 0 THEN
        RAISE EXCEPTION 'PPOB_INSUFFICIENT_BALANCE' USING ERRCODE = '22023';
    END IF;

    UPDATE public.ppob_wallets
    SET balance = balance + p_delta, updated_at = now()
    WHERE user_id = p_user_id
    RETURNING * INTO v_wallet;

    INSERT INTO public.ppob_wallet_ledger
        (user_id, delta, balance_after, kind, ref_type, ref_id, note, created_by)
    VALUES
        (p_user_id, p_delta, v_wallet.balance, 'ADJUSTMENT', 'ADJUSTMENT',
         v_ref, btrim(p_note), v_actor);

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, after)
    VALUES (v_actor, 'ADJUST_BALANCE', 'ppob_wallets', p_user_id::text,
            jsonb_build_object('delta', p_delta, 'balance', v_wallet.balance, 'note', btrim(p_note)));

    RETURN jsonb_build_object('balance', v_wallet.balance);
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_set_member(p_user_id uuid, p_role text, p_active boolean, p_fee_min bigint, p_fee_max bigint, p_fee_default bigint, p_can_edit boolean)
 RETURNS ppob_members
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_actor  uuid := auth.uid();
    v_member public.ppob_members%ROWTYPE;
    v_before jsonb;
    v_role   text := upper(btrim(coalesce(p_role, 'MITRA')));
    v_scope  text;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF v_role NOT IN ('OWNER', 'ADMIN', 'MITRA', 'KASIR') THEN
        RAISE EXCEPTION 'PPOB_INVALID_ROLE' USING ERRCODE = '22023';
    END IF;
    IF p_fee_min < 0 OR p_fee_max < p_fee_min OR p_fee_default < p_fee_min OR p_fee_default > p_fee_max THEN
        RAISE EXCEPTION 'PPOB_FEE_OUT_OF_RANGE' USING ERRCODE = '22023';
    END IF;

    SELECT * INTO v_member FROM public.ppob_members WHERE user_id = p_user_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_MEMBER_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF v_scope IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM public.profiles p
        WHERE p.id = p_user_id AND p.ulp_id::text = v_scope
    ) THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    -- Hanya OWNER yang boleh mengangkat ADMIN/OWNER atau menyentuh OWNER.
    IF public.ppob_current_role() <> 'OWNER'
       AND (v_role IN ('OWNER', 'ADMIN') OR v_member.role = 'OWNER') THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
    END IF;
    v_before := to_jsonb(v_member);

    UPDATE public.ppob_members
    SET role = v_role,
        active = coalesce(p_active, true),
        admin_fee_min = p_fee_min,
        admin_fee_max = p_fee_max,
        admin_fee_default = p_fee_default,
        can_edit_fee = coalesce(p_can_edit, true),
        updated_at = now()
    WHERE user_id = p_user_id
    RETURNING * INTO v_member;

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, before, after)
    VALUES (v_actor, 'SET_MEMBER', 'ppob_members', p_user_id::text, v_before, to_jsonb(v_member));

    RETURN v_member;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_resolve_transaction(p_ref_id text, p_status text, p_note text DEFAULT NULL::text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_actor  uuid := auth.uid();
    v_tx     public.ppob_transactions%ROWTYPE;
    v_wallet public.ppob_wallets%ROWTYPE;
    v_status text := upper(btrim(coalesce(p_status, '')));
    v_scope  text;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF v_status NOT IN ('SUCCESS', 'FAILED') THEN
        RAISE EXCEPTION 'PPOB_INVALID_STATUS' USING ERRCODE = '22023';
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended(btrim(p_ref_id), 0));

    SELECT * INTO v_tx FROM public.ppob_transactions WHERE ref_id = btrim(p_ref_id) FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF v_scope IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM public.profiles p
        WHERE p.id = v_tx.user_id AND p.ulp_id::text = v_scope
    ) THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF v_tx.status NOT IN ('PENDING', 'PROCESSING', 'UNKNOWN') THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_NOT_RESOLVABLE' USING ERRCODE = '22023';
    END IF;

    IF v_status = 'FAILED' AND NOT EXISTS (
        SELECT 1 FROM public.ppob_wallet_ledger
        WHERE kind = 'REFUND' AND ref_type = 'PAYMENT' AND ref_id = v_tx.id
    ) THEN
        INSERT INTO public.ppob_wallets (user_id)
        VALUES (v_tx.user_id)
        ON CONFLICT (user_id) DO NOTHING;
        SELECT * INTO v_wallet FROM public.ppob_wallets WHERE user_id = v_tx.user_id FOR UPDATE;
        UPDATE public.ppob_wallets
        SET balance = balance + v_tx.provider_cost, updated_at = now()
        WHERE user_id = v_tx.user_id
        RETURNING * INTO v_wallet;
        INSERT INTO public.ppob_wallet_ledger
            (user_id, delta, balance_after, kind, ref_type, ref_id, note, created_by)
        VALUES
            (v_tx.user_id, v_tx.provider_cost, v_wallet.balance, 'REFUND', 'PAYMENT',
             v_tx.id, 'Refund transaksi ' || v_tx.ref_id, v_actor);
    END IF;

    UPDATE public.ppob_transactions
    SET status = v_status,
        error_code = CASE WHEN v_status = 'FAILED' THEN 'MANUAL_FAILED' ELSE NULL END,
        error_message = CASE WHEN v_status = 'FAILED' THEN btrim(coalesce(p_note, 'Diselesaikan admin')) ELSE NULL END,
        paid_at = CASE WHEN v_status = 'SUCCESS' THEN now() ELSE paid_at END,
        updated_at = now()
    WHERE id = v_tx.id
    RETURNING * INTO v_tx;

    INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
    VALUES (v_tx.id, v_status, 'Diselesaikan admin: ' || coalesce(btrim(p_note), '-'));

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, after)
    VALUES (v_actor, 'RESOLVE_TRANSACTION', 'ppob_transactions', v_tx.id::text, to_jsonb(v_tx));

    RETURN jsonb_build_object('status', v_tx.status, 'ref_id', v_tx.ref_id);
END;
$function$;

-- ---------------------------------------------------------------------------
-- 2. PPOB global operations: global-admin only (+ owner where required)
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.ppob_admin_set_flags(p_enabled boolean, p_pay_enabled boolean)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_actor  uuid := auth.uid();
    v_before jsonb;
    v_after  jsonb;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF public.ppob_current_role() IS DISTINCT FROM 'OWNER' THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
    END IF;
    IF NOT public.is_global_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    SELECT jsonb_build_object('enabled', enabled, 'pay_enabled', pay_enabled)
    INTO v_before
    FROM public.ppob_settings WHERE id = 1;

    UPDATE public.ppob_settings
    SET enabled = coalesce(p_enabled, false),
        pay_enabled = coalesce(p_pay_enabled, false),
        updated_at = now(),
        updated_by = v_actor
    WHERE id = 1
    RETURNING jsonb_build_object('enabled', enabled, 'pay_enabled', pay_enabled) INTO v_after;

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, before, after)
    VALUES (v_actor, 'SET_FLAGS', 'ppob_settings', '1', v_before, v_after);

    RETURN v_after;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_iak_deposits()
 RETURNS SETOF ppob_iak_deposits
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF NOT public.is_global_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    RETURN QUERY
    SELECT d.*
    FROM public.ppob_iak_deposits d
    ORDER BY d.created_at DESC
    LIMIT 100;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_record_iak_deposit(p_deposit_code text, p_nominal bigint, p_fee bigint DEFAULT 0, p_method text DEFAULT 'QRIS'::text, p_note text DEFAULT NULL::text)
 RETURNS ppob_iak_deposits
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_actor    uuid := auth.uid();
    v_settings public.ppob_settings%ROWTYPE;
    v_code     text;
    v_method   text;
    v_row      public.ppob_iak_deposits%ROWTYPE;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF NOT public.is_global_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    v_code := upper(regexp_replace(coalesce(p_deposit_code, ''), '[^A-Za-z0-9-]', '', 'g'));
    IF length(v_code) < 4 OR length(v_code) > 40 THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_CODE_INVALID' USING ERRCODE = '22023';
    END IF;

    SELECT * INTO v_settings FROM public.ppob_settings WHERE id = 1;
    IF p_nominal IS NULL OR p_nominal < 100000 THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_MIN' USING ERRCODE = '22023';
    END IF;
    IF NOT coalesce(v_settings.iak_free_nominal, false) THEN
        IF p_nominal > 1000000 THEN
            RAISE EXCEPTION 'PPOB_DEPOSIT_MAX' USING ERRCODE = '22023';
        END IF;
        IF (p_nominal % 100000) <> 0 THEN
            RAISE EXCEPTION 'PPOB_DEPOSIT_MULTIPLE' USING ERRCODE = '22023';
        END IF;
    END IF;
    IF p_fee IS NULL OR p_fee < 0 THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_FEE_INVALID' USING ERRCODE = '22023';
    END IF;

    v_method := upper(btrim(coalesce(p_method, 'QRIS')));
    IF v_method NOT IN ('QRIS', 'TRANSFER') THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_METHOD_INVALID' USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.ppob_iak_deposits
        (deposit_code, method, nominal, fee, total_transfer, note, created_by)
    VALUES
        (v_code, v_method, p_nominal, p_fee, p_nominal + p_fee,
         nullif(btrim(coalesce(p_note, '')), ''), v_actor)
    ON CONFLICT (deposit_code) DO NOTHING
    RETURNING * INTO v_row;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_CODE_EXISTS' USING ERRCODE = '23505';
    END IF;

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, after)
    VALUES (v_actor, 'RECORD_IAK_DEPOSIT', 'ppob_iak_deposits', v_row.id::text, to_jsonb(v_row));

    RETURN v_row;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_verify_iak_deposit(p_id uuid, p_approve boolean, p_iak_balance bigint DEFAULT NULL::bigint, p_note text DEFAULT NULL::text)
 RETURNS ppob_iak_deposits
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_actor uuid := auth.uid();
    v_before jsonb;
    v_row   public.ppob_iak_deposits%ROWTYPE;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF public.ppob_current_role() IS DISTINCT FROM 'OWNER' THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
    END IF;
    IF NOT public.is_global_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_row FROM public.ppob_iak_deposits WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF v_row.status <> 'PENDING' THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_ALREADY_REVIEWED' USING ERRCODE = '22023';
    END IF;

    v_before := to_jsonb(v_row);

    UPDATE public.ppob_iak_deposits
    SET status = CASE WHEN p_approve THEN 'VERIFIED' ELSE 'REJECTED' END,
        iak_balance_after = coalesce(p_iak_balance, v_row.iak_balance_after),
        note = coalesce(nullif(btrim(coalesce(p_note, '')), ''), v_row.note),
        verified_by = v_actor,
        verified_at = now()
    WHERE id = p_id
    RETURNING * INTO v_row;

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, before, after)
    VALUES (v_actor, CASE WHEN p_approve THEN 'VERIFY_IAK_DEPOSIT' ELSE 'REJECT_IAK_DEPOSIT' END,
            'ppob_iak_deposits', p_id::text, v_before, to_jsonb(v_row));

    RETURN v_row;
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_admin_set_iak_balance_baseline(p_balance bigint)
 RETURNS bigint
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    PERFORM public.ppob_ensure_member();
    IF public.ppob_current_role() IS DISTINCT FROM 'OWNER' THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
    END IF;
    IF NOT public.is_global_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF p_balance IS NULL OR p_balance < 0 THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;
    UPDATE public.ppob_iak_balance_state
    SET last_balance = p_balance, last_synced_at = now(), updated_at = now()
    WHERE id = 1;
    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, after)
    VALUES (auth.uid(), 'SET_IAK_BALANCE_BASELINE', 'ppob_iak_balance_state', '1',
            jsonb_build_object('last_balance', p_balance));
    RETURN p_balance;
END;
$function$;

-- ---------------------------------------------------------------------------
-- 3. PPOB read paths: admin sees own-ULP rows only; non-admin sees own rows
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.ppob_history(p_limit integer DEFAULT 20, p_offset integer DEFAULT 0, p_status text DEFAULT NULL::text, p_query text DEFAULT NULL::text)
 RETURNS SETOF ppob_transactions
 LANGUAGE sql
 STABLE SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
    SELECT t.*
    FROM public.ppob_transactions t
    WHERE (
        t.user_id = auth.uid()
        OR (
          public.ppob_is_admin()
          AND (
            public.ppob_admin_ulp_scope() IS NULL
            OR EXISTS (
              SELECT 1 FROM public.profiles p
              WHERE p.id = t.user_id
                AND p.ulp_id::text = public.ppob_admin_ulp_scope()
            )
          )
        )
      )
      AND (
          p_status IS NULL OR btrim(p_status) = ''
          OR upper(t.status) = upper(btrim(p_status))
      )
      AND (
          p_query IS NULL OR btrim(p_query) = ''
          OR t.idpel ILIKE '%' || btrim(p_query) || '%'
          OR coalesce(t.customer_name, '') ILIKE '%' || btrim(p_query) || '%'
          OR coalesce(t.ref_id, '') ILIKE '%' || btrim(p_query) || '%'
      )
    ORDER BY t.created_at DESC
    LIMIT greatest(1, least(coalesce(p_limit, 20), 100))
    OFFSET greatest(coalesce(p_offset, 0), 0);
$function$;

CREATE OR REPLACE FUNCTION public.ppob_transaction_detail(p_ref_id text)
 RETURNS jsonb
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_tx     public.ppob_transactions%ROWTYPE;
    v_events jsonb;
    v_scope  text;
BEGIN
    SELECT * INTO v_tx
    FROM public.ppob_transactions
    WHERE ref_id = btrim(p_ref_id)
    LIMIT 1;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF v_tx.user_id IS DISTINCT FROM auth.uid() THEN
        IF NOT public.ppob_is_admin() THEN
            RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
        END IF;
        v_scope := public.ppob_admin_ulp_scope();
        IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
            RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
        END IF;
        IF v_scope IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM public.profiles p
            WHERE p.id = v_tx.user_id AND p.ulp_id::text = v_scope
        ) THEN
            RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
        END IF;
    END IF;

    SELECT coalesce(jsonb_agg(row_to_json(e)::jsonb ORDER BY e.created_at), '[]'::jsonb)
    INTO v_events
    FROM (
        SELECT status, message, created_at
        FROM public.ppob_transaction_events
        WHERE transaction_id = v_tx.id
        ORDER BY created_at
    ) e;

    RETURN jsonb_build_object('transaction', row_to_json(v_tx)::jsonb, 'events', v_events);
END;
$function$;

CREATE OR REPLACE FUNCTION public.ppob_my_topup_invoices(p_limit integer DEFAULT 30)
 RETURNS TABLE(id uuid, order_id text, amount bigint, fee bigint, payment_type text, bank text, status text, va_number text, qr_string text, qr_url text, redirect_url text, midtrans_status text, fraud_status text, paid_at timestamp with time zone, expires_at timestamp with time zone, created_at timestamp with time zone)
 LANGUAGE sql
 STABLE SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
    SELECT i.id, i.order_id, i.amount, i.fee, i.payment_type, i.bank, i.status,
           i.va_number, i.qr_string, i.qr_url, i.redirect_url, i.midtrans_status,
           i.fraud_status, i.paid_at, i.expires_at, i.created_at
    FROM public.ppob_topup_invoices i
    WHERE i.user_id = auth.uid()
    ORDER BY i.created_at DESC
    LIMIT greatest(1, least(coalesce(p_limit, 30), 100));
$function$;

-- ---------------------------------------------------------------------------
-- 4. Broadcast: ALL_BILLERS only global ADMIN; ULP_BILLERS own ULP; fix NULL-trap
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.backoffice_broadcast_audience(p_scope text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_ulp_text text;
  v_scope text := upper(btrim(coalesce(p_scope, '')));
  v_count integer := 0;
  v_can_all boolean := false;
  v_ulp_name text;
begin
  if v_uid is null then
    raise exception 'AUTH_REQUIRED';
  end if;

  select upper(coalesce(p.role::text, '')), btrim(coalesce(p.ulp_id::text, ''))
    into v_role, v_ulp_text
  from public.profiles p
  where p.id = v_uid and p.active is true
  limit 1;

  if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR') then
    raise exception 'FORBIDDEN';
  end if;
  if v_role = 'SUPERVISOR' and v_ulp_text = '' then
    raise exception 'NO_ULP_SCOPE';
  end if;

  if v_ulp_text <> '' then
    select u.name into v_ulp_name
    from public.ulps u
    where u.id::text = v_ulp_text
    limit 1;
  end if;

  v_can_all := (v_role = 'ADMIN' and v_ulp_text = '');

  if v_scope = 'ULP_BILLERS' then
    if v_ulp_text = '' then
      raise exception 'NO_ULP_SCOPE';
    end if;
    select count(*)::int into v_count
    from public.profiles p
    join public.broadcast_priority_billers pb
      on pb.username = lower(trim(coalesce(p.biller_id, p.username)))
    where upper(p.role::text) = 'BILLER'
      and pb.active is true
      and pb.ulp_id::text = v_ulp_text;
  elsif v_scope = 'ALL_BILLERS' then
    if not v_can_all then
      raise exception 'FORBIDDEN_ALL';
    end if;
    select count(*)::int into v_count
    from public.profiles p
    join public.broadcast_priority_billers pb
      on pb.username = lower(trim(coalesce(p.biller_id, p.username)))
    where upper(p.role::text) = 'BILLER'
      and pb.active is true;
  else
    raise exception 'INVALID_SCOPE';
  end if;

  return jsonb_build_object(
    'scope', v_scope,
    'recipient_count', v_count,
    'can_send_all', v_can_all,
    'ulp_name', v_ulp_name,
    'sender_role', v_role,
    'target_mode', 'PRIORITY_BILLERS'
  );
end;
$function$;

CREATE OR REPLACE FUNCTION public.backoffice_send_broadcast(p_title text, p_message text, p_scope text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_ulp_text text;
  v_scope text := upper(btrim(coalesce(p_scope, '')));
  v_title text := btrim(coalesce(p_title, ''));
  v_message text := btrim(coalesce(p_message, ''));
  v_broadcast_id uuid;
  v_count integer := 0;
  v_can_all boolean := false;
  v_target_ulp uuid;
  v_sender_ulp uuid;
begin
  if v_uid is null then
    raise exception 'AUTH_REQUIRED';
  end if;

  select upper(coalesce(p.role::text, '')), btrim(coalesce(p.ulp_id::text, ''))
    into v_role, v_ulp_text
  from public.profiles p
  where p.id = v_uid and p.active is true
  limit 1;

  if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR') then
    raise exception 'FORBIDDEN';
  end if;
  if v_role = 'SUPERVISOR' and v_ulp_text = '' then
    raise exception 'NO_ULP_SCOPE';
  end if;
  if v_scope not in ('ULP_BILLERS', 'ALL_BILLERS') then
    raise exception 'INVALID_SCOPE';
  end if;

  perform pg_advisory_xact_lock(hashtext('bmax-broadcast:' || v_uid::text));
  if char_length(v_title) < 1 or char_length(v_title) > 120 then
    raise exception 'INVALID_TITLE';
  end if;
  if char_length(v_message) < 1 or char_length(v_message) > 1000 then
    raise exception 'INVALID_MESSAGE';
  end if;

  if exists (
    select 1 from public.broadcasts b
    where b.sender_id = v_uid
      and b.created_at > now() - interval '30 seconds'
  ) then
    raise exception 'RATE_LIMITED';
  end if;

  v_can_all := (v_role = 'ADMIN' and v_ulp_text = '');

  if v_scope = 'ULP_BILLERS' then
    if v_ulp_text = '' then
      raise exception 'NO_ULP_SCOPE';
    end if;
    v_target_ulp := v_ulp_text::uuid;
    v_sender_ulp := v_ulp_text::uuid;
  else
    if not v_can_all then
      raise exception 'FORBIDDEN_ALL';
    end if;
    v_target_ulp := null;
    v_sender_ulp := null;
  end if;

  insert into public.broadcasts (
    title, message, scope, target_ulp_id, sender_id, sender_role, sender_ulp_id
  ) values (
    v_title, v_message, v_scope, v_target_ulp, v_uid, v_role, v_sender_ulp
  )
  returning id into v_broadcast_id;

  insert into public.user_notifications (
    user_id, type, title, message, entity_type, entity_id
  )
  select
    p.id,
    'BROADCAST',
    v_title,
    v_message,
    'broadcast',
    v_broadcast_id
  from public.profiles p
  join public.broadcast_priority_billers pb
    on pb.username = lower(trim(coalesce(p.biller_id, p.username)))
  where upper(p.role::text) = 'BILLER'
    and pb.active is true
    and (
      v_scope = 'ALL_BILLERS'
      or pb.ulp_id::text = v_ulp_text
    );

  get diagnostics v_count = row_count;

  if v_count = 0 then
    raise exception 'NO_PRIORITY_RECIPIENTS';
  end if;

  update public.broadcasts
  set recipient_count = v_count
  where id = v_broadcast_id;

  insert into public.audit_logs (action, user_id, entity, entity_id, details, ulp_id)
  values (
    'BROADCAST_SENT',
    v_uid,
    'broadcast',
    v_broadcast_id::text,
    'scope=' || v_scope || ';recipients=' || v_count::text || ';target=PRIORITY_BILLERS',
    v_sender_ulp::text
  );

  return jsonb_build_object(
    'broadcast_id', v_broadcast_id,
    'recipient_count', v_count,
    'scope', v_scope,
    'target_mode', 'PRIORITY_BILLERS'
  );
end;
$function$;

CREATE OR REPLACE FUNCTION public.backoffice_list_broadcasts(p_limit integer DEFAULT 25, p_offset integer DEFAULT 0)
 RETURNS TABLE(id uuid, title text, message text, scope text, target_ulp_id uuid, target_ulp_name text, sender_id uuid, sender_name text, sender_role text, recipient_count integer, read_count bigint, created_at timestamp with time zone, total_count bigint)
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_ulp_text text;
  v_global boolean := false;
  v_limit integer := least(greatest(coalesce(p_limit, 25), 1), 100);
  v_offset integer := greatest(coalesce(p_offset, 0), 0);
begin
  if v_uid is null then
    raise exception 'AUTH_REQUIRED';
  end if;

  select upper(coalesce(p.role::text, '')), btrim(coalesce(p.ulp_id::text, ''))
    into v_role, v_ulp_text
  from public.profiles p
  where p.id = v_uid and p.active is true
  limit 1;

  if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR') then
    raise exception 'FORBIDDEN';
  end if;
  if v_role = 'SUPERVISOR' and v_ulp_text = '' then
    raise exception 'NO_ULP_SCOPE';
  end if;
  v_global := (v_role = 'ADMIN' and v_ulp_text = '');

  return query
  select
    b.id,
    b.title,
    b.message,
    b.scope,
    b.target_ulp_id,
    tu.name as target_ulp_name,
    b.sender_id,
    coalesce(sp.full_name, sp.email, 'Admin') as sender_name,
    b.sender_role,
    b.recipient_count,
    count(n.id) filter (where n.read_at is not null) as read_count,
    b.created_at,
    count(*) over() as total_count
  from public.broadcasts b
  left join public.ulps tu on tu.id = b.target_ulp_id
  left join public.profiles sp on sp.id = b.sender_id
  left join public.user_notifications n
    on n.entity_type = 'broadcast' and n.entity_id = b.id
  where
    v_global
    or (v_ulp_text <> '' and b.sender_ulp_id::text = v_ulp_text)
    or b.scope = 'ALL_BILLERS'
  group by
    b.id, b.title, b.message, b.scope, b.target_ulp_id, b.sender_id,
    b.sender_role, b.recipient_count, b.created_at, tu.name, sp.full_name, sp.email
  order by b.created_at desc
  limit v_limit offset v_offset;
end;
$function$;

-- ---------------------------------------------------------------------------
-- 5. Admin global-only RPCs (backup/log/import/monitoring/sync/system-config)
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.admin_list_system_configuration()
 RETURNS TABLE(config_key text, config_value jsonb, description text, is_active boolean, updated_at text)
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED' USING ERRCODE = '42501';
    END IF;
    IF NOT public.is_global_admin() THEN
        RAISE EXCEPTION 'FORBIDDEN_GLOBAL_OPERATION' USING ERRCODE = '42501';
    END IF;
    RETURN QUERY
    SELECT s.config_key::text, s.config_value, s.description, s.is_active, s.updated_at::text
    FROM public.system_configuration s
    ORDER BY s.config_key
    LIMIT 100;
END; $function$;

CREATE OR REPLACE FUNCTION public.admin_get_system_health(p_limit integer DEFAULT 48)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
    v_latest jsonb;
    v_history jsonb;
begin
    if auth.uid() is null then
        raise exception 'AUTH_REQUIRED' using errcode = '42501';
    end if;
    if not public.is_global_admin() then
        raise exception 'FORBIDDEN_GLOBAL_OPERATION' using errcode = '42501';
    end if;

    select s.payload || jsonb_build_object(
        'captured_at', s.captured_at,
        'collector_version', s.collector_version
    )
    into v_latest
    from public.system_health_snapshots s
    order by s.captured_at desc
    limit 1;

    select coalesce(jsonb_agg(x order by x->>'captured_at' desc), '[]'::jsonb)
    into v_history
    from (
        select s.payload || jsonb_build_object(
            'captured_at', s.captured_at,
            'collector_version', s.collector_version
        ) as x
        from public.system_health_snapshots s
        order by s.captured_at desc
        limit least(greatest(coalesce(p_limit, 48), 1), 120)
    ) q;

    return jsonb_build_object(
        'latest', v_latest,
        'history', v_history,
        'generated_at', now()
    );
end;
$function$;

CREATE OR REPLACE FUNCTION public.admin_get_monitoring_settings()
 RETURNS jsonb
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
begin
    perform public.admin_assert_global_access();

    return (
        select to_jsonb(x)
        from (
            select cpu_warn_pct, ram_warn_pct, disk_warn_pct, disk_free_min_pct,
                   snapshot_retention_days, polling_seconds, updated_at
            from public.admin_monitoring_settings where id = 1
        ) x
    );
end $function$;

CREATE OR REPLACE FUNCTION public.admin_update_monitoring_settings(p_cpu_warn_pct integer, p_ram_warn_pct integer, p_disk_warn_pct integer, p_disk_free_min_pct integer, p_snapshot_retention_days integer, p_polling_seconds integer)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
    v_uid uuid := auth.uid();
begin
    perform public.admin_assert_global_access();

    if p_cpu_warn_pct not between 1 and 100
       or p_ram_warn_pct not between 1 and 100
       or p_disk_warn_pct not between 1 and 100
       or p_disk_free_min_pct not between 1 and 100
       or p_snapshot_retention_days not between 1 and 90
       or p_polling_seconds not between 30 and 3600 then
        raise exception 'INVALID_SETTINGS' using errcode = '22023';
    end if;

    update public.admin_monitoring_settings
    set cpu_warn_pct = p_cpu_warn_pct,
        ram_warn_pct = p_ram_warn_pct,
        disk_warn_pct = p_disk_warn_pct,
        disk_free_min_pct = p_disk_free_min_pct,
        snapshot_retention_days = p_snapshot_retention_days,
        polling_seconds = p_polling_seconds,
        updated_by = v_uid,
        updated_at = now()
    where id = 1;

    insert into public.audit_logs (action, user_id, entity, entity_id, details)
    values ('ADMIN_MONITORING_SETTINGS', v_uid, 'admin_monitoring_settings', '1',
            jsonb_build_object(
                'module', 'Konfigurasi Sistem',
                'result', 'OK',
                'note', format('cpu=%s ram=%s disk=%s free_min=%s retention=%s poll=%s',
                               p_cpu_warn_pct, p_ram_warn_pct, p_disk_warn_pct,
                               p_disk_free_min_pct, p_snapshot_retention_days, p_polling_seconds)
            )::text);

    return public.admin_get_monitoring_settings();
end $function$;

CREATE OR REPLACE FUNCTION public.admin_request_runbook(p_runbook text, p_target text DEFAULT NULL::text, p_params jsonb DEFAULT '{}'::jsonb, p_confirmed boolean DEFAULT false)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
    v_uid     uuid := auth.uid();
    v_runbook text := lower(btrim(coalesce(p_runbook, '')));
    v_risk    text;
    v_id      uuid;
begin
    perform public.admin_assert_global_access();

    if v_runbook not in ('refresh_health', 'probe_services', 'restart_worker') then
        raise exception 'RUNBOOK_NOT_ALLOWED' using errcode = '22023';
    end if;

    v_risk := case when v_runbook = 'restart_worker' then 'L2' else 'L1' end;

    if v_risk = 'L2' and p_confirmed is not true then
        raise exception 'CONFIRMATION_REQUIRED' using errcode = '22023';
    end if;

    -- Cegah permintaan ganda untuk runbook yang sama dalam 5 menit terakhir.
    if exists (
        select 1 from public.admin_ops_requests
        where runbook = v_runbook
          and status in ('PENDING', 'RUNNING')
          and requested_at > now() - interval '5 minutes'
    ) then
        raise exception 'RUNBOOK_ALREADY_QUEUED' using errcode = '22023';
    end if;

    insert into public.admin_ops_requests (runbook, target, risk_level, params, requested_by, approved_by, approved_at)
    values (
        v_runbook,
        nullif(btrim(coalesce(p_target, '')), ''),
        v_risk,
        coalesce(p_params, '{}'::jsonb),
        v_uid,
        case when v_risk = 'L2' then v_uid else null end,
        case when v_risk = 'L2' then now() else null end
    )
    returning id into v_id;

    insert into public.audit_logs (action, user_id, entity, entity_id, details)
    values (
        'ADMIN_RUNBOOK_REQUEST',
        v_uid,
        'admin_ops_requests',
        v_id::text,
        jsonb_build_object(
            'module', 'Pusat Operasional',
            'result', 'OK',
            'note', v_runbook || ' (' || v_risk || ')'
        )::text
    );

    return jsonb_build_object(
        'id', v_id,
        'runbook', v_runbook,
        'risk_level', v_risk,
        'status', 'PENDING',
        'requested_at', now()
    );
end $function$;

CREATE OR REPLACE FUNCTION public.admin_cancel_runbook(p_id uuid)
 RETURNS boolean
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
    v_uid uuid := auth.uid();
begin
    perform public.admin_assert_global_access();

    update public.admin_ops_requests
    set status = 'CANCELLED', finished_at = now(), error = 'Dibatalkan oleh Admin.'
    where id = p_id and status = 'PENDING';

    if not found then
        return false;
    end if;

    insert into public.audit_logs (action, user_id, entity, entity_id, details)
    values ('ADMIN_RUNBOOK_CANCEL', v_uid, 'admin_ops_requests', p_id::text,
            jsonb_build_object('module', 'Pusat Operasional', 'result', 'OK', 'note', 'dibatalkan')::text);

    return true;
end $function$;

CREATE OR REPLACE FUNCTION public.admin_list_ops_requests(p_limit integer DEFAULT 30)
 RETURNS jsonb
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
    v_lim integer := least(greatest(coalesce(p_limit, 30), 1), 100);
begin
    perform public.admin_assert_global_access();

    return coalesce((
        select jsonb_agg(to_jsonb(x) order by x.requested_at desc)
        from (
            select
                r.id::text,
                r.runbook,
                r.target,
                r.risk_level,
                r.params,
                r.status,
                r.requested_by::text,
                coalesce(nullif(pf.full_name, ''), pf.username, 'Admin') as requested_by_name,
                r.requested_at,
                r.started_at,
                r.finished_at,
                r.result,
                r.verification,
                r.error
            from public.admin_ops_requests r
            left join public.profiles pf on pf.id = r.requested_by
            order by r.requested_at desc
            limit v_lim
        ) x
    ), '[]'::jsonb);
end $function$;

CREATE OR REPLACE FUNCTION public.admin_get_operational_counts(p_period text DEFAULT NULL::text)
 RETURNS jsonb
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
    v_period text := nullif(btrim(coalesce(p_period, '')), '');
    v_scope  text;
    v_global boolean;
    v_legacy text;
    v_legacy_in_scope boolean;
    v_customers_total bigint;
    v_customers_active bigint;
    v_billings_total bigint;
    v_billings_period bigint;
    v_paid_period bigint;
    v_unpaid_period bigint;
    v_rptag_period numeric;
    v_unpaid_rptag_period numeric;
    v_last_billing_update_at timestamptz;
    v_billers_active bigint;
    v_admins_active bigint;
    v_retry_pending bigint;
    v_retry_dead bigint;
    v_staging_pending bigint;
    v_sync_running bigint;
    v_sync_failed_24h bigint;
    v_last_sync_at timestamptz;
    v_last_health_capture_at timestamptz;
    v_last_inquiry_at timestamptz;
begin
    perform public.admin_assert_access(true); -- ADMIN + SUPERVISOR (read-only)

    v_scope := public.current_admin_ulp_scope();
    v_global := public.is_global_admin();
    v_legacy := public.ulp_legacy_id();
    v_legacy_in_scope := (v_scope is not null and v_scope = v_legacy);

    if v_period is null then
        select max(period) into v_period
        from public.billings
        where period ~ '^[0-9]{6}$';
    end if;

    select count(*),
           count(*) filter (where upper(c.status) = 'ACTIVE')
      into v_customers_total, v_customers_active
    from public.customers c
    where v_scope is null
       or c.ulp_id = v_scope
       or (c.ulp_id is null and v_legacy_in_scope);

    select count(*),
           count(*) filter (where b.period = v_period),
           count(*) filter (where b.period = v_period and b.status = 'PAID'),
           count(*) filter (where b.period = v_period and b.status <> 'PAID'),
           coalesce(sum(b.amount) filter (where b.period = v_period), 0),
           coalesce(sum(b.amount) filter (where b.period = v_period and b.status <> 'PAID'), 0),
           max(b.updated_at)
      into v_billings_total, v_billings_period, v_paid_period, v_unpaid_period,
           v_rptag_period, v_unpaid_rptag_period, v_last_billing_update_at
    from public.billings b
    where v_scope is null
       or b.ulp_id = v_scope
       or (b.ulp_id is null and v_legacy_in_scope);

    select count(*) filter (where p.role = 'BILLER' and p.active = true),
           count(*) filter (where p.role = 'ADMIN' and p.active = true)
      into v_billers_active, v_admins_active
    from public.profiles p
    where v_scope is null or p.ulp_id::text = v_scope;

    if v_global then
        select count(*) filter (where upper(j.status) = 'RUNNING'),
               count(*) filter (where upper(j.status) = 'FAILED' and j.created_at > now() - interval '24 hours'),
               max(j.completed_at) filter (where upper(j.status) in ('COMPLETED', 'COMPLETED_WITH_ERRORS'))
          into v_sync_running, v_sync_failed_24h, v_last_sync_at
        from public.sync_jobs j;

        select max(s.captured_at) into v_last_health_capture_at
        from public.system_health_snapshots s;
    end if;

    select count(*) filter (where q.status = 'PENDING'),
           count(*) filter (where q.status = 'DEAD')
      into v_retry_pending, v_retry_dead
    from public.pitu_sync_retry_queue q
    where q.status in ('PENDING', 'DEAD')
      and (v_scope is null
           or exists (
               select 1 from public.customers c
               where c.id = q.customer_id
                 and (c.ulp_id = v_scope or (c.ulp_id is null and v_legacy_in_scope))
           ));

    select count(*)
      into v_staging_pending
    from public.billing_master_staging s
    join public.customers c on c.id_pelanggan = s.idpel
    where s.imported_at < now() - interval '24 hours'
      and (v_scope is null
           or c.ulp_id = v_scope
           or (c.ulp_id is null and v_legacy_in_scope))
      and not exists (
          select 1 from public.billings b
          where b.customer_id = c.id and b.period = s.period
      );

    select max(l.last_queried_at) into v_last_inquiry_at
    from public.pitu_inquiry_audit l
    where v_scope is null
       or (v_scope = '13db0839-386a-4b4c-9429-f442bbc26208' and l.biller_id like '53517.%')
       or (v_scope is distinct from '13db0839-386a-4b4c-9429-f442bbc26208' and l.biller_id not like '53517.%');

    return jsonb_build_object(
        'period', v_period,
        'customers_total', v_customers_total,
        'customers_active', v_customers_active,
        'billings_total', v_billings_total,
        'billings_period', v_billings_period,
        'paid_period', v_paid_period,
        'unpaid_period', v_unpaid_period,
        'rptag_period', v_rptag_period,
        'unpaid_rptag_period', v_unpaid_rptag_period,
        'billers_active', v_billers_active,
        'admins_active', v_admins_active,
        'sync_running', case when v_global then v_sync_running else null end,
        'sync_failed_24h', case when v_global then v_sync_failed_24h else null end,
        'retry_pending', v_retry_pending,
        'retry_dead', v_retry_dead,
        'staging_pending', v_staging_pending,
        'last_inquiry_at', v_last_inquiry_at,
        'last_sync_at', case when v_global then v_last_sync_at else null end,
        'last_billing_update_at', v_last_billing_update_at,
        'last_health_capture_at', case when v_global then v_last_health_capture_at else null end,
        'generated_at', now()
    );
end
$function$;

-- ---------------------------------------------------------------------------
-- 6. Legacy RPC scope fixes (signatures unchanged)
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_billing_dashboard(p_period text DEFAULT NULL::text)
 RETURNS TABLE(total_customers bigint, total_bills bigint, unpaid_bills bigint, paid_bills bigint, total_billed numeric, total_paid numeric, total_unpaid numeric, collection_rate numeric)
 LANGUAGE sql
 STABLE SECURITY DEFINER
 SET search_path TO 'public'
AS $function$
with caller as (
  select p.role, p.active,
         coalesce(nullif(trim(p.biller_id),''),nullif(trim(p.username),'')) as biller_id,
         public.current_admin_ulp_scope() as admin_scope,
         public.is_global_admin() as is_global
  from public.profiles p where p.id=auth.uid() limit 1
),
sb as (
  select b.*
  from public.billings b
  cross join caller u
  where u.active=true
    and (
      (u.role = 'ADMIN' and u.is_global)
      or (u.role in ('ADMIN','SUPERVISOR')
          and u.admin_scope is not null and u.admin_scope <> '__FORBIDDEN_ULP_SCOPE__'
          and coalesce(b.ulp_id, public.ulp_legacy_id()) = u.admin_scope)
      or (u.role = 'BILLER'
          and u.biller_id is not null
          and lower(trim(b.biller_id))=lower(trim(u.biller_id))
          and not public.is_shared_supervisor_rbm(b.rbm_code))
    )
    and (p_period is null or b.period=p_period)
)
select
  (select count(*) from (
    select distinct b.customer_id
    from sb b
  ) x)::bigint,
  count(*)::bigint,
  count(*) filter(where status='UNPAID')::bigint,
  count(*) filter(where status='PAID')::bigint,
  coalesce(sum(amount),0),
  coalesce(sum(amount) filter(where status='PAID'),0),
  coalesce(sum(amount) filter(where status='UNPAID'),0),
  case when coalesce(sum(amount),0)=0 then 0
       else round(coalesce(sum(amount) filter(where status='PAID'),0)/sum(amount)*100,2) end
from sb;
$function$;

CREATE OR REPLACE FUNCTION public.get_dashboard_stats()
 RETURNS json
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO 'public'
AS $function$
begin
  if not public.is_global_admin() then
    raise exception 'FORBIDDEN_GLOBAL_OPERATION' using errcode = '42501';
  end if;

  return json_build_object(
    'total_customers', (select count(*) from public.customers),
    'active_customers', (select count(*) from public.customers where active = true),
    'total_billers', (select count(*) from public.billers where active = true),
    'total_rbm', (select count(*) from public.rbm_routes where active = true),
    'total_rbm_codes', (select count(*) from public.rbm_routes where active = true),
    'total_billings', (select count(*) from public.billings where period = to_char(current_date, 'YYYYMM')),
    'total_billing_amount', (select coalesce(sum(amount),0) from public.billings where period = to_char(current_date, 'YYYYMM')),
    'total_payments', (select count(*) from public.payments),
    'total_payment_amount', (select coalesce(sum(amount),0) from public.payments where status = 'PAID'),
    'irisan_count', (select count(*) from public.billings where period = to_char(current_date, 'YYYYMM') and category = 'IRISAN'),
    'preventif_count', (select count(*) from public.billings where period = to_char(current_date, 'YYYYMM') and category = 'PREVENTIF'),
    'korektif_count', (select count(*) from public.billings where period = to_char(current_date, 'YYYYMM') and category = 'KOREKTIF'),
    'server_status', 'ONLINE',
    'period', to_char(current_date, 'YYYYMM')
  );
end;
$function$;

CREATE OR REPLACE FUNCTION public.get_dashboard_stats(p_biller_id text DEFAULT NULL::text, p_period text DEFAULT NULL::text)
 RETURNS json
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public'
AS $function$
declare
  r text; v_active boolean; v_ulp text; own_biller text; v_global boolean := false; v_biller_filter text;
  total_customers bigint; total_amount numeric; paid_amount numeric;
  preventif bigint; korektif bigint; irisan bigint; paid_count bigint;
begin
  select p.role::text, p.active, nullif(btrim(coalesce(p.ulp_id::text,'')), ''), nullif(btrim(coalesce(p.biller_id,'')), '')
    into r, v_active, v_ulp, own_biller
  from public.profiles p where p.id = auth.uid() limit 1;
  if r is null or v_active is distinct from true or r not in ('ADMIN','SUPERVISOR','BILLER') then
    raise exception 'FORBIDDEN' using errcode = '42501';
  end if;
  if r = 'BILLER' then
    if own_biller is null then raise exception 'FORBIDDEN' using errcode = '42501'; end if;
  elsif r in ('ADMIN','SUPERVISOR') then
    if r = 'ADMIN' and v_ulp is null then
      v_global := true;
    elsif v_ulp is null then
      raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;
  end if;
  v_biller_filter := nullif(btrim(coalesce(p_biller_id, '')), '');

  select count(distinct b.customer_id),coalesce(sum(b.amount),0)
  into total_customers,total_amount
  from public.billings b
  where (p_period is null or b.period=p_period)
    and (
      (r = 'BILLER'
        and lower(trim(b.biller_id))=lower(trim(own_biller))
        and not public.is_shared_supervisor_rbm(b.rbm_code))
      or (r in ('ADMIN','SUPERVISOR')
        and (v_global or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_ulp)
        and (v_biller_filter is null or lower(trim(b.biller_id))=lower(trim(v_biller_filter))))
    );

  select coalesce(sum(b.amount),0) into paid_amount
  from public.payments p
  join public.billings b on b.id=p.billing_id
  where p.status='PAID'
    and (p_period is null or p.period=p_period)
    and (
      (r = 'BILLER'
        and lower(trim(p.biller_id))=lower(trim(own_biller))
        and not public.is_shared_supervisor_rbm(coalesce(b.rbm_code, '')))
      or (r in ('ADMIN','SUPERVISOR')
        and (v_global or coalesce(p.ulp_id, b.ulp_id, public.ulp_legacy_id()) = v_ulp)
        and (v_biller_filter is null or lower(trim(p.biller_id))=lower(trim(v_biller_filter))))
    );

  select count(*) filter(where upper(category)='PREVENTIF' and status='UNPAID'),
         count(*) filter(where upper(category)='KOREKTIF' and status='UNPAID'),
         count(*) filter(where upper(category)='IRISAN' and status='UNPAID'),
         count(*) filter(where status='PAID')
  into preventif,korektif,irisan,paid_count
  from public.billings b
  where (p_period is null or b.period=p_period)
    and (
      (r = 'BILLER'
        and lower(trim(b.biller_id))=lower(trim(own_biller))
        and not public.is_shared_supervisor_rbm(b.rbm_code))
      or (r in ('ADMIN','SUPERVISOR')
        and (v_global or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_ulp)
        and (v_biller_filter is null or lower(trim(b.biller_id))=lower(trim(v_biller_filter))))
    );

  return json_build_object(
    'totalCustomers',coalesce(total_customers,0),
    'totalBilled',coalesce(total_amount,0),
    'totalPaid',coalesce(paid_amount,0),
    'collectionRate',case when total_amount>0 then paid_amount/total_amount*100 else 0 end,
    'preventifCount',coalesce(preventif,0),
    'korektifCount',coalesce(korektif,0),
    'irisanCount',coalesce(irisan,0),
    'customersPaid',coalesce(paid_count,0),
    'period',p_period
  );
end
$function$;

CREATE OR REPLACE FUNCTION public.get_production_health()
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
DECLARE
  v_uid uuid := auth.uid();
  v_role TEXT; v_ulp TEXT; v_global BOOLEAN := false;
  v_customer_count BIGINT; v_billing_count BIGINT; v_payment_count BIGINT; v_orphan_billing BIGINT; v_orphan_payment BIGINT;
  v_unassigned_task BIGINT; v_pending_sync BIGINT:=0; v_current_period TEXT; v_failed_pipeline BIGINT; v_failed_scheduler BIGINT;
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED' USING ERRCODE = '42501'; END IF;
  SELECT p.role::text, nullif(btrim(coalesce(p.ulp_id::text, '')), '')
    INTO v_role, v_ulp
    FROM public.profiles p WHERE p.id = v_uid AND p.active = true LIMIT 1;
  IF v_role IS DISTINCT FROM 'ADMIN' THEN RAISE EXCEPTION 'FORBIDDEN_ADMIN_ONLY' USING ERRCODE = '42501'; END IF;
  v_global := (v_ulp IS NULL);

  SELECT count(*) INTO v_customer_count FROM public.customers c
    WHERE v_global OR coalesce(c.ulp_id, public.ulp_legacy_id()) = v_ulp;
  SELECT count(*) INTO v_billing_count FROM public.billings b
    WHERE v_global OR coalesce(b.ulp_id, public.ulp_legacy_id()) = v_ulp;
  SELECT count(*) INTO v_payment_count FROM public.payments p
    WHERE v_global OR coalesce(p.ulp_id, public.ulp_legacy_id()) = v_ulp;
  SELECT count(*) INTO v_orphan_billing FROM public.billings b LEFT JOIN public.customers c ON c.id=b.customer_id
    WHERE c.id IS NULL AND (v_global OR coalesce(b.ulp_id, public.ulp_legacy_id()) = v_ulp);
  SELECT count(*) INTO v_orphan_payment FROM public.payments p LEFT JOIN public.customers c ON c.id=p.customer_id
    WHERE c.id IS NULL AND (v_global OR coalesce(p.ulp_id, public.ulp_legacy_id()) = v_ulp);
  SELECT count(*) INTO v_unassigned_task FROM public.field_tasks ft
    WHERE ft.status IN ('PENDING','OPEN','ASSIGNED') AND ft.assigned_to IS NULL
      AND (v_global OR EXISTS (
        SELECT 1 FROM public.customers c
        WHERE c.id_pelanggan = ft.id_pelanggan
          AND coalesce(c.ulp_id, public.ulp_legacy_id()) = v_ulp
      ));
  SELECT count(*) INTO v_failed_pipeline FROM public.billing_pipeline_runs r
    WHERE r.status='FAILED'
      AND (v_global OR EXISTS (
        SELECT 1 FROM public.profiles p WHERE p.id = r.created_by AND p.ulp_id::text = v_ulp
      ));
  SELECT count(*) INTO v_failed_scheduler FROM public.billing_scheduler_runs r
    WHERE r.status='FAILED'
      AND (v_global OR EXISTS (
        SELECT 1 FROM public.profiles p WHERE p.id = r.created_by AND p.ulp_id::text = v_ulp
      ));
  SELECT max(b.period) INTO v_current_period FROM public.billings b
    WHERE v_global OR coalesce(b.ulp_id, public.ulp_legacy_id()) = v_ulp;
  RETURN jsonb_build_object('customer_count',v_customer_count,'billing_count',v_billing_count,'payment_count',v_payment_count,
    'orphan_billing',v_orphan_billing,'orphan_payment',v_orphan_payment,'unassigned_active_task',v_unassigned_task,'pending_sync',v_pending_sync,
    'current_period',COALESCE(v_current_period,''),'failed_pipeline_runs',v_failed_pipeline,'failed_scheduler_runs',v_failed_scheduler,
    'healthy',(v_orphan_billing=0 AND v_orphan_payment=0 AND v_unassigned_task=0 AND v_failed_pipeline=0 AND v_failed_scheduler=0),
    'checked_at',timezone('utc',now()));
END;
$function$;

CREATE OR REPLACE FUNCTION public.get_operational_biller_rankings(p_scope text DEFAULT 'WILAYAH'::text)
 RETURNS TABLE(rank bigint, name text, unit_or_wilayah text, biller_id text, score integer, collection_rate numeric, total_collected bigint, transactions bigint, visit_count bigint)
 LANGUAGE sql
 STABLE SECURITY DEFINER
 SET search_path TO 'public'
AS $function$
  with caller as (
    select
      p.id, p.role, p.active,
      nullif(btrim(coalesce(p.ulp_id::text, '')), '') as ulp_id,
      nullif(btrim(coalesce(p.biller_id, '')), '') as biller_id,
      public.is_global_admin() as is_global
    from public.profiles p
    where p.id = auth.uid()
    limit 1
  ),
  stats as (
    select
      coalesce(b.biller_id, '-') as biller_id,
      coalesce(p.full_name, bm.full_name, b.biller_id, 'Biller') as name,
      case when upper(coalesce(p_scope, 'WILAYAH')) = 'ULP'
           then coalesce(c.ulp_id, p.ulp_id, '-')
           else coalesce(p.region_id, '-') end as unit_or_wilayah,
      count(*) as transactions,
      coalesce(sum(b.amount) filter (where b.status = 'PAID'), 0) as total_collected,
      case when sum(b.amount) > 0
           then round(sum(b.amount) filter (where b.status = 'PAID') / sum(b.amount) * 100, 2)
           else 0 end as collection_rate,
      coalesce(v.visit_count, 0) as visit_count
    from public.billings b
    join public.customers c on c.id = b.customer_id
    cross join caller me
    left join public.profiles p on p.biller_id = b.biller_id and p.active = true
    left join public.biller_master bm
      on me.role = 'ADMIN'
     and bm.username = b.biller_id
     and bm.active = true
    left join lateral (
      select count(*) as visit_count
      from public.field_visits fv
      where fv.biller_id = b.biller_id
    ) v on true
    where me.active = true
      and (
        (me.role = 'ADMIN' and me.is_global)
        or (me.role in ('ADMIN', 'SUPERVISOR') and me.ulp_id is not null
            and coalesce(b.ulp_id, public.ulp_legacy_id()) = me.ulp_id)
        or (me.role = 'BILLER' and me.biller_id is not null
            and b.biller_id = me.biller_id
            and not public.is_shared_supervisor_rbm(b.rbm_code))
      )
    group by b.biller_id, p.full_name, bm.full_name, p.ulp_id, p.region_id,
             c.ulp_id, v.visit_count
  ),
  ranked as (
    select *, row_number() over(
      order by collection_rate desc, total_collected desc, transactions desc
    ) as rn
    from stats
  )
  select rn, name, unit_or_wilayah, biller_id,
         greatest(0, least(100, round(collection_rate)))::int,
         collection_rate, total_collected::bigint, transactions::bigint,
         visit_count::bigint
  from ranked
  order by rn;
$function$;

CREATE OR REPLACE FUNCTION public.app_get_data_health()
 RETURNS TABLE(role_admin bigint, role_supervisor bigint, role_biller bigint, active_profiles bigint, profiles_without_auth bigint, auth_without_profile bigint, customers bigint, customers_without_biller bigint, billings bigint, billings_orphan_customer bigint, payments bigint, pdil_records bigint, pdil_requests bigint, pdil_customer_master bigint, field_tasks bigint, field_visits bigint)
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO ''
AS $function$
begin
  if auth.uid() is null then
    raise exception 'AUTH_REQUIRED' using errcode = '42501';
  end if;
  if not public.is_global_admin() then
    raise exception 'FORBIDDEN_GLOBAL_OPERATION' using errcode = '42501';
  end if;

  return query
  select
    (select count(*) from public.profiles where role='ADMIN'),
    (select count(*) from public.profiles where role='SUPERVISOR'),
    (select count(*) from public.profiles where role='BILLER'),
    (select count(*) from public.profiles where active=true),
    (select count(*) from public.profiles p left join auth.users u on u.id=p.id where u.id is null),
    (select count(*) from auth.users u left join public.profiles p on p.id=u.id where p.id is null),
    (select count(*) from public.customers),
    (select count(*) from public.customers where biller_id is null or trim(biller_id)=''),
    (select count(*) from public.billings),
    (select count(*) from public.billings b left join public.customers c on c.id=b.customer_id where c.id is null),
    (select count(*) from public.payments),
    (select count(*) from public.pdil_records),
    (select count(*) from public.pdil_requests),
    (select count(*) from public.pdil_customer_master),
    (select count(*) from public.field_tasks),
    (select count(*) from public.field_visits);
end;
$function$;

CREATE OR REPLACE FUNCTION public.get_operational_report(p_period text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  v_uid uuid := auth.uid(); v_role text; v_biller_id text; v_ulp_id text;
  v_total bigint:=0; v_paid bigint:=0; v_unpaid bigint:=0;
  v_total_amount numeric:=0; v_paid_amount numeric:=0; v_unpaid_amount numeric:=0;
  v_collection numeric:=0; v_visit bigint:=0; v_pdil bigint:=0; v_pending_pdil bigint:=0;
  v_reconciled bigint:=0; v_orphan bigint:=0;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  if p_period is null or p_period !~ '^\d{6}$' then raise exception 'INVALID_PERIOD'; end if;
  select upper(coalesce(role::text,'')), biller_id, nullif(btrim(coalesce(ulp_id::text,'')), '')
    into v_role, v_biller_id, v_ulp_id
  from public.profiles where id=v_uid and active=true limit 1;
  if v_role is null or v_role not in ('ADMIN','SUPERVISOR','MANAGER','BILLER') then raise exception 'FORBIDDEN'; end if;
  if v_role in ('SUPERVISOR','MANAGER') and v_ulp_id is null then
    raise exception 'FORBIDDEN_ULP_SCOPE';
  end if;

  with scoped as (
    select b.* from public.billings b join public.customers c on c.id=b.customer_id
    where b.period=p_period
      and (
        (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
          v_ulp_id is null
          or b.ulp_id = v_ulp_id
          or (b.ulp_id is null and v_ulp_id = public.ulp_legacy_id())
        ))
        or (v_role='BILLER' and b.biller_id=v_biller_id and not public.is_shared_supervisor_rbm(b.rbm_code))
      )
  )
  select count(*), count(*) filter(where upper(coalesce(status,''))='PAID'),
         count(*) filter(where upper(coalesce(status,''))<>'PAID'), coalesce(sum(amount),0),
         coalesce(sum(amount) filter(where upper(coalesce(status,''))='PAID'),0),
         coalesce(sum(amount) filter(where upper(coalesce(status,''))<>'PAID'),0)
  into v_total,v_paid,v_unpaid,v_total_amount,v_paid_amount,v_unpaid_amount from scoped;
  if v_total_amount > 0 then v_collection := round(v_paid_amount/v_total_amount*100,2); end if;

  select count(*) into v_visit from public.field_visits fv
  where to_char(fv.visited_at,'YYYYMM')=p_period
    and (
      (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
        v_ulp_id is null
        or fv.ulp_id = v_ulp_id
        or (fv.ulp_id is null and v_ulp_id = public.ulp_legacy_id())
      ))
      or (v_role='BILLER' and fv.biller_id=v_biller_id)
    );

  select count(*) into v_pdil from public.pdil_records pr
  where to_char(pr.created_at,'YYYYMM')=p_period
    and (
      (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
        v_ulp_id is null
        or exists (
          select 1 from public.customers c
          where (c.ulp_id = v_ulp_id or (c.ulp_id is null and v_ulp_id = public.ulp_legacy_id()))
            and (c.id_pelanggan=pr.id_pelanggan or c.id::text=pr.id_pelanggan)
        )
      ))
      or (v_role='BILLER' and pr.submitted_by=v_uid)
    );

  select count(*) into v_pending_pdil from public.pdil_records pr
  where upper(coalesce(pr.status,'')) in ('SUBMITTED','PENDING','DIAJUKAN')
    and (
      (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
        v_ulp_id is null
        or exists (
          select 1 from public.customers c
          where (c.ulp_id = v_ulp_id or (c.ulp_id is null and v_ulp_id = public.ulp_legacy_id()))
            and (c.id_pelanggan=pr.id_pelanggan or c.id::text=pr.id_pelanggan)
        )
      ))
      or (v_role='BILLER' and pr.submitted_by=v_uid)
    );

  select count(*) into v_reconciled from public.billing_reconciliation_log br
  where br.period=p_period and upper(coalesce(br.status,''))='APPLIED'
    and (v_role in ('ADMIN','SUPERVISOR','MANAGER') or br.created_by=v_uid);
  select count(*) into v_orphan from public.billings b left join public.customers c on c.id=b.customer_id
  where b.period=p_period and c.id is null
    and (
      (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (v_ulp_id is null or coalesce(b.ulp_id, public.ulp_legacy_id()) = v_ulp_id))
      or (v_role='BILLER' and b.biller_id=v_biller_id)
    );

  return jsonb_build_object('period',p_period,'role',v_role,'biller_id',coalesce(v_biller_id,''),
    'total_bills',v_total,'paid_bills',v_paid,'unpaid_bills',v_unpaid,'total_amount',v_total_amount,
    'paid_amount',v_paid_amount,'unpaid_amount',v_unpaid_amount,'collection_rate',v_collection,
    'visit_count',v_visit,'pdil_count',v_pdil,'pending_pdil_count',v_pending_pdil,
    'reconciled_rows',v_reconciled,'orphan_billing',v_orphan);
end;
$function$;

-- ---------------------------------------------------------------------------
-- 7. Privileges: no anon/PUBLIC execute on hardened RPCs
-- ---------------------------------------------------------------------------
revoke all on function public.ppob_admin_ulp_scope() from public, anon, authenticated;
grant execute on function public.ppob_admin_ulp_scope() to postgres, service_role;

revoke all on function public.admin_assert_global_access() from public, anon, authenticated;
grant execute on function public.admin_assert_global_access() to postgres, service_role;

revoke all on function public.ppob_admin_home() from public, anon;
grant execute on function public.ppob_admin_home() to authenticated, service_role;
revoke all on function public.ppob_admin_list_members() from public, anon;
grant execute on function public.ppob_admin_list_members() to authenticated, service_role;
revoke all on function public.ppob_admin_list_topups(text) from public, anon;
grant execute on function public.ppob_admin_list_topups(text) to authenticated, service_role;
revoke all on function public.ppob_admin_review_topup(uuid, boolean, text) from public, anon;
grant execute on function public.ppob_admin_review_topup(uuid, boolean, text) to authenticated, service_role;
revoke all on function public.ppob_admin_adjust_balance(uuid, bigint, text) from public, anon;
grant execute on function public.ppob_admin_adjust_balance(uuid, bigint, text) to authenticated, service_role;
revoke all on function public.ppob_admin_set_member(uuid, text, boolean, bigint, bigint, bigint, boolean) from public, anon;
grant execute on function public.ppob_admin_set_member(uuid, text, boolean, bigint, bigint, bigint, boolean) to authenticated, service_role;
revoke all on function public.ppob_admin_resolve_transaction(text, text, text) from public, anon;
grant execute on function public.ppob_admin_resolve_transaction(text, text, text) to authenticated, service_role;
revoke all on function public.ppob_admin_set_flags(boolean, boolean) from public, anon;
grant execute on function public.ppob_admin_set_flags(boolean, boolean) to authenticated, service_role;
revoke all on function public.ppob_admin_iak_deposits() from public, anon;
grant execute on function public.ppob_admin_iak_deposits() to authenticated, service_role;
revoke all on function public.ppob_admin_record_iak_deposit(text, bigint, bigint, text, text) from public, anon;
grant execute on function public.ppob_admin_record_iak_deposit(text, bigint, bigint, text, text) to authenticated, service_role;
revoke all on function public.ppob_admin_verify_iak_deposit(uuid, boolean, bigint, text) from public, anon;
grant execute on function public.ppob_admin_verify_iak_deposit(uuid, boolean, bigint, text) to authenticated, service_role;
revoke all on function public.ppob_admin_set_iak_balance_baseline(bigint) from public, anon;
grant execute on function public.ppob_admin_set_iak_balance_baseline(bigint) to authenticated, service_role;
revoke all on function public.ppob_history(integer, integer, text, text) from public, anon;
grant execute on function public.ppob_history(integer, integer, text, text) to authenticated, service_role;
revoke all on function public.ppob_transaction_detail(text) from public, anon;
grant execute on function public.ppob_transaction_detail(text) to authenticated, service_role;
revoke all on function public.ppob_my_topup_invoices(integer) from public, anon;
grant execute on function public.ppob_my_topup_invoices(integer) to authenticated, service_role;

revoke all on function public.backoffice_broadcast_audience(text) from public, anon;
grant execute on function public.backoffice_broadcast_audience(text) to authenticated, service_role;
revoke all on function public.backoffice_send_broadcast(text, text, text) from public, anon;
grant execute on function public.backoffice_send_broadcast(text, text, text) to authenticated, service_role;
revoke all on function public.backoffice_list_broadcasts(integer, integer) from public, anon;
grant execute on function public.backoffice_list_broadcasts(integer, integer) to authenticated, service_role;

revoke all on function public.admin_list_system_configuration() from public, anon;
grant execute on function public.admin_list_system_configuration() to authenticated, service_role;
revoke all on function public.admin_get_system_health(integer) from public, anon;
grant execute on function public.admin_get_system_health(integer) to authenticated, service_role;
revoke all on function public.admin_get_monitoring_settings() from public, anon;
grant execute on function public.admin_get_monitoring_settings() to authenticated, service_role;
revoke all on function public.admin_update_monitoring_settings(integer, integer, integer, integer, integer, integer) from public, anon;
grant execute on function public.admin_update_monitoring_settings(integer, integer, integer, integer, integer, integer) to authenticated, service_role;
revoke all on function public.admin_request_runbook(text, text, jsonb, boolean) from public, anon;
grant execute on function public.admin_request_runbook(text, text, jsonb, boolean) to authenticated, service_role;
revoke all on function public.admin_cancel_runbook(uuid) from public, anon;
grant execute on function public.admin_cancel_runbook(uuid) to authenticated, service_role;
revoke all on function public.admin_list_ops_requests(integer) from public, anon;
grant execute on function public.admin_list_ops_requests(integer) to authenticated, service_role;
revoke all on function public.admin_get_operational_counts(text) from public, anon;
grant execute on function public.admin_get_operational_counts(text) to authenticated, service_role;

revoke all on function public.get_billing_dashboard(text) from public, anon;
grant execute on function public.get_billing_dashboard(text) to authenticated, service_role;
revoke all on function public.get_dashboard_stats() from public, anon;
grant execute on function public.get_dashboard_stats() to authenticated, service_role;
revoke all on function public.get_dashboard_stats(text, text) from public, anon;
grant execute on function public.get_dashboard_stats(text, text) to authenticated, service_role;
revoke all on function public.get_production_health() from public, anon;
grant execute on function public.get_production_health() to authenticated, service_role;
revoke all on function public.get_operational_biller_rankings(text) from public, anon;
grant execute on function public.get_operational_biller_rankings(text) to authenticated, service_role;
revoke all on function public.app_get_data_health() from public, anon;
grant execute on function public.app_get_data_health() to authenticated, service_role;
revoke all on function public.get_operational_report(text) from public, anon;
grant execute on function public.get_operational_report(text) to authenticated, service_role;

notify pgrst, 'reload schema';

