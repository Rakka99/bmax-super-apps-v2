-- ============================================================================
-- PHASE 132 - PPOB ADMIN DIGIPRO BALANCE + ADMIN-TO-BILLER WALLET TOPUP
-- ----------------------------------------------------------------------------
-- Aditif & kompatibel mundur:
--   1) ppob_admin_topup_biller(p_user_id, p_amount, p_note, p_request_id):
--      kredit saldo biller dari Admin PPOB, idempoten via request UUID.
--   2) ppob_admin_home & ppob_admin_list_members: exclude OWNER rows/wallets.
--   3) ppob_admin_list_members tetap signature/return type yang sama.
--   4) Cabut grant client (authenticated) pada RPC legacy topup/deposit/self-topup
--      agar alur isi saldo mandiri Midtrans/IAK tidak dipakai aplikasi; service_role
--      tetap untuk rollback/safety.
-- Tidak menghapus tabel, tidak mengubah schema billing. Saldo uang tetap dihitung
-- server lewat RPC + ledger.
-- ============================================================================

BEGIN;

-- ---------------------------------------------------------------------------
-- 1. Saldo admin PPOB: exclude OWNER dari total & members
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_admin_home()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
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
              AND m.role <> 'OWNER'
              AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
        ),
        'total_balance', (
            SELECT coalesce(sum(w.balance), 0)
              FROM public.ppob_wallets w
              JOIN public.profiles p ON p.id = w.user_id
              JOIN public.ppob_members m ON m.user_id = w.user_id
             WHERE m.role <> 'OWNER'
               AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
        ),
        'pending_topups', 0,
        'pending_topup_amount', 0,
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
RETURNS TABLE(user_id uuid, full_name text, email text, username text, role text, active boolean, balance bigint, admin_fee_default bigint, admin_fee_min bigint, admin_fee_max bigint, can_edit_fee boolean, created_at timestamptz)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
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
    WHERE m.role <> 'OWNER'
      AND (v_scope IS NULL OR p.ulp_id::text = v_scope)
    ORDER BY p.full_name;
END;
$function$;

-- ---------------------------------------------------------------------------
-- 2. Admin -> biller wallet topup (idempoten)
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_admin_topup_biller(
    p_user_id uuid,
    p_amount bigint,
    p_note text,
    p_request_id uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
    v_actor         uuid := auth.uid();
    v_role          text;
    v_scope         text;
    v_target_role   text;
    v_target_active boolean;
    v_target_ulp    text;
    v_wallet        public.ppob_wallets%ROWTYPE;
    v_ledger        public.ppob_wallet_ledger%ROWTYPE;
    v_before        bigint;
    v_note          text;
BEGIN
    PERFORM public.ppob_ensure_member();
    v_role := public.ppob_current_role();
    IF v_actor IS NULL OR v_role IS NULL OR v_role NOT IN ('OWNER', 'ADMIN') THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    v_scope := public.ppob_admin_ulp_scope();
    IF v_scope = '__FORBIDDEN_ULP_SCOPE__' THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    IF p_request_id IS NULL THEN
        RAISE EXCEPTION 'PPOB_REQUEST_ID_REQUIRED' USING ERRCODE = '22023';
    END IF;
    IF p_amount IS NULL OR p_amount <= 0 THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;
    IF p_user_id IS NULL THEN
        RAISE EXCEPTION 'PPOB_TARGET_NOT_BILLER' USING ERRCODE = '22023';
    END IF;
    IF v_actor = p_user_id THEN
        RAISE EXCEPTION 'PPOB_SELF_TOPUP' USING ERRCODE = '42501';
    END IF;
    IF p_note IS NULL OR btrim(p_note) = '' THEN
        RAISE EXCEPTION 'PPOB_NOTE_REQUIRED' USING ERRCODE = '22023';
    END IF;
    v_note := btrim(p_note);

    SELECT m.role, m.active, p.ulp_id::text
      INTO v_target_role, v_target_active, v_target_ulp
      FROM public.ppob_members m
      JOIN public.profiles p ON p.id = m.user_id
     WHERE m.user_id = p_user_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TARGET_NOT_BILLER' USING ERRCODE = '22023';
    END IF;
    IF v_scope IS NOT NULL AND v_target_ulp IS DISTINCT FROM v_scope THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF v_target_role NOT IN ('MITRA', 'KASIR') OR v_target_active IS NOT TRUE THEN
        RAISE EXCEPTION 'PPOB_TARGET_NOT_BILLER' USING ERRCODE = '22023';
    END IF;

    PERFORM pg_advisory_xact_lock(hashtext('ppob_admin_topup_biller'), hashtext(p_request_id::text));

    SELECT * INTO v_ledger
      FROM public.ppob_wallet_ledger
     WHERE kind = 'TOPUP'
       AND ref_type = 'ADMIN_TOPUP'
       AND ref_id = p_request_id;
    IF FOUND THEN
        IF v_ledger.created_by IS DISTINCT FROM v_actor
           OR v_ledger.user_id IS DISTINCT FROM p_user_id
           OR v_ledger.delta IS DISTINCT FROM p_amount
           OR v_ledger.note IS DISTINCT FROM v_note THEN
            RAISE EXCEPTION 'PPOB_IDEMPOTENCY_CONFLICT' USING ERRCODE = '23505';
        END IF;
        RETURN jsonb_build_object(
            'success', true,
            'request_id', p_request_id,
            'user_id', p_user_id,
            'delta', v_ledger.delta,
            'balance', v_ledger.balance_after,
            'replayed', true
        );
    END IF;

    INSERT INTO public.ppob_wallets (user_id)
    VALUES (p_user_id)
    ON CONFLICT (user_id) DO NOTHING;

    SELECT * INTO v_wallet
      FROM public.ppob_wallets
     WHERE user_id = p_user_id
       FOR UPDATE;

    IF p_amount > (9223372036854775807::bigint - v_wallet.balance) THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;
    v_before := v_wallet.balance;

    UPDATE public.ppob_wallets
       SET balance = balance + p_amount,
           updated_at = now()
     WHERE user_id = p_user_id
    RETURNING * INTO v_wallet;

    INSERT INTO public.ppob_wallet_ledger
        (user_id, delta, balance_after, kind, ref_type, ref_id, note, created_by)
    VALUES
        (p_user_id, p_amount, v_wallet.balance, 'TOPUP', 'ADMIN_TOPUP',
         p_request_id, v_note, v_actor);

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, before, after)
    VALUES (
        v_actor,
        'TOPUP_BILLER',
        'ppob_wallets',
        p_user_id::text,
        jsonb_build_object('balance', v_before),
        jsonb_build_object(
            'balance', v_wallet.balance,
            'delta', p_amount,
            'request_id', p_request_id,
            'note', v_note,
            'target_role', v_target_role
        )
    );

    RETURN jsonb_build_object(
        'success', true,
        'request_id', p_request_id,
        'user_id', p_user_id,
        'delta', p_amount,
        'balance', v_wallet.balance,
        'replayed', false
    );
END;
$function$;

-- ---------------------------------------------------------------------------
-- 3. Cabut grant client pada RPC legacy topup/deposit/self-topup
-- ---------------------------------------------------------------------------

REVOKE ALL ON FUNCTION public.ppob_admin_list_topups(text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_admin_list_topups(text) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_admin_review_topup(uuid, boolean, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_admin_review_topup(uuid, boolean, text) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_admin_iak_deposits() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_admin_iak_deposits() TO service_role;

REVOKE ALL ON FUNCTION public.ppob_admin_record_iak_deposit(text, bigint, bigint, text, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_admin_record_iak_deposit(text, bigint, bigint, text, text) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_admin_verify_iak_deposit(uuid, boolean, bigint, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_admin_verify_iak_deposit(uuid, boolean, bigint, text) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_admin_set_iak_balance_baseline(bigint) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_admin_set_iak_balance_baseline(bigint) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_my_topups(integer) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_my_topups(integer) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_my_topup_invoices(integer) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_my_topup_invoices(integer) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_request_topup(bigint, text, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_request_topup(bigint, text, text) TO service_role;

-- ---------------------------------------------------------------------------
-- 4. Grant RPC baru
-- ---------------------------------------------------------------------------

REVOKE ALL ON FUNCTION public.ppob_admin_topup_biller(uuid, bigint, text, uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ppob_admin_topup_biller(uuid, bigint, text, uuid) TO authenticated, service_role;

COMMIT;
