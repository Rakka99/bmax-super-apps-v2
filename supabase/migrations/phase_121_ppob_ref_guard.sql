-- ============================================================================
-- PHASE 121 - HARDENING IDEMPOTENSI PPOB (OWNERSHIP GUARD ref_id)
-- ----------------------------------------------------------------------------
-- Menutup celah race dua user yang memakai ref_id sama:
-- Sebelumnya, bila dua request `pay` dengan ref_id sama datang hampir bersamaan,
-- request kedua yang kalah advisory lock menerima `already=true` beserta baris
-- transaksi milik user pertama. Edge sudah mengecek pemilik sebelum RPC, namun
-- RPC tetap harus menolak lintas-user sebagai pertahanan berlapis.
-- ============================================================================

BEGIN;

CREATE OR REPLACE FUNCTION public.ppob_begin_payment(
    p_user_id uuid,
    p_actor uuid,
    p_ref_id text,
    p_idpel text,
    p_customer_name text,
    p_period text,
    p_tariff text,
    p_power text,
    p_bill_amount bigint,
    p_penalty bigint,
    p_provider_admin bigint,
    p_provider_cost bigint,
    p_admin_fee bigint,
    p_inquiry jsonb DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_settings public.ppob_settings%ROWTYPE;
    v_member   public.ppob_members%ROWTYPE;
    v_wallet   public.ppob_wallets%ROWTYPE;
    v_tx       public.ppob_transactions%ROWTYPE;
    v_total    bigint;
    v_deduct   bigint;
BEGIN
    SELECT * INTO v_settings FROM public.ppob_settings WHERE id = 1;
    IF NOT coalesce(v_settings.enabled, false) OR NOT coalesce(v_settings.pay_enabled, false) THEN
        RAISE EXCEPTION 'PPOB_PAY_DISABLED' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_member FROM public.ppob_members WHERE user_id = p_user_id AND active IS TRUE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_MEMBER_INACTIVE' USING ERRCODE = '42501';
    END IF;
    IF p_actor IS NOT NULL AND p_actor <> p_user_id THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    IF p_admin_fee IS NULL OR p_admin_fee < v_member.admin_fee_min OR p_admin_fee > v_member.admin_fee_max THEN
        RAISE EXCEPTION 'PPOB_FEE_OUT_OF_RANGE' USING ERRCODE = '22023';
    END IF;
    IF p_provider_cost IS NULL OR p_provider_cost <= 0 THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;
    IF p_bill_amount IS NULL OR p_bill_amount < 0
       OR p_penalty IS NULL OR p_penalty < 0
       OR p_provider_admin IS NULL OR p_provider_admin < 0 THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended(btrim(p_ref_id), 0));

    SELECT * INTO v_tx FROM public.ppob_transactions WHERE ref_id = btrim(p_ref_id);
    IF FOUND THEN
        IF v_tx.user_id <> p_user_id THEN
            RAISE EXCEPTION 'PPOB_REF_FORBIDDEN' USING ERRCODE = '42501';
        END IF;
        RETURN jsonb_build_object(
            'already', true,
            'transaction', row_to_json(v_tx)::jsonb,
            'balance', (SELECT balance FROM public.ppob_wallets WHERE user_id = p_user_id)
        );
    END IF;

    INSERT INTO public.ppob_wallets (user_id)
    VALUES (p_user_id)
    ON CONFLICT (user_id) DO NOTHING;

    SELECT * INTO v_wallet
    FROM public.ppob_wallets
    WHERE user_id = p_user_id
    FOR UPDATE;

    IF v_wallet.balance < p_provider_cost THEN
        RAISE EXCEPTION 'PPOB_INSUFFICIENT_BALANCE' USING ERRCODE = '22023';
    END IF;

    v_total := p_provider_cost + p_admin_fee;
    v_deduct := coalesce(
        nullif(btrim(coalesce(p_inquiry ->> 'selling_price', '')), '')::numeric::bigint,
        p_provider_cost
    );
    IF v_deduct < 0 THEN
        v_deduct := p_provider_cost;
    END IF;

    UPDATE public.ppob_wallets
    SET balance = balance - p_provider_cost, updated_at = now()
    WHERE user_id = p_user_id
    RETURNING * INTO v_wallet;

    INSERT INTO public.ppob_transactions (
        user_id, ref_id, inquiry_ref, idpel, customer_name, period, tariff, power,
        bill_amount, penalty, provider_admin, provider_cost, provider_deduct, admin_fee,
        total_customer, wallet_debit, status, provider, inquiry
    ) VALUES (
        p_user_id, btrim(p_ref_id),
        nullif(btrim(coalesce(p_inquiry ->> 'iak_ref_id', '')), ''),
        btrim(p_idpel),
        nullif(btrim(coalesce(p_customer_name, '')), ''),
        nullif(btrim(coalesce(p_period, '')), ''),
        nullif(btrim(coalesce(p_tariff, '')), ''),
        nullif(btrim(coalesce(p_power, '')), ''),
        p_bill_amount, p_penalty, p_provider_admin, p_provider_cost, v_deduct, p_admin_fee,
        v_total, p_provider_cost, 'PENDING', 'IAK', p_inquiry
    )
    RETURNING * INTO v_tx;

    INSERT INTO public.ppob_wallet_ledger
        (user_id, delta, balance_after, kind, ref_type, ref_id, note, created_by)
    VALUES
        (p_user_id, -p_provider_cost, v_wallet.balance, 'PAYMENT', 'PAYMENT',
         v_tx.id, 'Pembayaran PLN ' || btrim(p_idpel), p_actor);

    INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
    VALUES (v_tx.id, 'PENDING', 'Transaksi dibuat, saldo ditahan');

    RETURN jsonb_build_object(
        'already', false,
        'transaction', row_to_json(v_tx)::jsonb,
        'balance', v_wallet.balance
    );
END;
$$;

REVOKE ALL ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) TO service_role;

NOTIFY pgrst, 'reload schema';

COMMIT;
