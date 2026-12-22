-- ============================================================================
-- PHASE 122 - TOP UP PPOB PER USER VIA MIDTRANS (INVOICE + WEBHOOK SETTLEMENT)
-- ----------------------------------------------------------------------------
-- Menggantikan verifikasi top-up berbasis delta saldo IAK agregat. Setiap user
-- membuat invoice Midtrans (QRIS/VA) miliknya sendiri; webhook Midtrans yang
-- terverifikasi signature-nya yang mengkredit wallet user secara idempoten.
--
-- Kredensial Midtrans disimpan di Supabase Vault:
--   MIDTRANS_SERVER_KEY, MIDTRANS_ENV ('sandbox'|'production')
-- dan dibaca edge function lewat RPC khusus service_role.
-- ============================================================================

BEGIN;

CREATE TABLE IF NOT EXISTS public.ppob_topup_invoices (
    id                        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                   uuid NOT NULL REFERENCES public.ppob_members(user_id) ON DELETE CASCADE,
    order_id                  text NOT NULL UNIQUE,
    amount                    bigint NOT NULL CHECK (amount BETWEEN 10000 AND 50000000),
    fee                       bigint NOT NULL DEFAULT 0 CHECK (fee >= 0),
    payment_type              text NOT NULL CHECK (payment_type IN ('QRIS', 'BANK_TRANSFER')),
    bank                      text,
    status                    text NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PAID', 'EXPIRED', 'FAILED', 'CANCELLED')),
    va_number                 text,
    qr_string                 text,
    qr_url                    text,
    redirect_url              text,
    snap_token                text,
    midtrans_transaction_id   text,
    midtrans_status           text,
    fraud_status              text,
    gross_amount              numeric,
    paid_at                   timestamptz,
    expires_at                timestamptz,
    raw_response              jsonb,
    created_at                timestamptz NOT NULL DEFAULT now(),
    updated_at                timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ppob_topup_invoices_user_idx
    ON public.ppob_topup_invoices (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ppob_topup_invoices_status_idx
    ON public.ppob_topup_invoices (status, created_at DESC);

ALTER TABLE public.ppob_topup_invoices ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.ppob_topup_invoices FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.ppob_topup_invoices TO service_role;
-- Akses user hanya lewat RPC ppob_my_topup_invoices (kolom sensitif tidak diekspos).

-- ---------------------------------------------------------------------------
-- Konfigurasi Midtrans dari Vault. Tidak pernah mengembalikan client key.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.ppob_midtrans_config()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_server_key text;
    v_env        text;
BEGIN
    SELECT decrypted_secret INTO v_server_key
    FROM vault.decrypted_secrets
    WHERE name = 'MIDTRANS_SERVER_KEY'
    LIMIT 1;

    SELECT decrypted_secret INTO v_env
    FROM vault.decrypted_secrets
    WHERE name = 'MIDTRANS_ENV'
    LIMIT 1;

    IF v_server_key IS NULL OR btrim(v_server_key) = '' THEN
        RETURN NULL;
    END IF;

    RETURN jsonb_build_object(
        'server_key', btrim(v_server_key),
        'env', CASE WHEN lower(btrim(coalesce(v_env, 'sandbox'))) = 'production'
                    THEN 'production' ELSE 'sandbox' END
    );
END;
$$;

REVOKE ALL ON FUNCTION public.ppob_midtrans_config() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_midtrans_config() TO service_role;

-- ---------------------------------------------------------------------------
-- Penyelesaian invoice oleh webhook/status Midtrans. Idempoten per order_id.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.ppob_topup_invoice_settle(
    p_order_id       text,
    p_success        boolean,
    p_status         text,
    p_transaction_id text DEFAULT NULL,
    p_gross_amount   numeric DEFAULT NULL,
    p_raw            jsonb DEFAULT NULL,
    p_paid_at        timestamptz DEFAULT now()
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_inv    public.ppob_topup_invoices%ROWTYPE;
    v_topup  public.ppob_topups%ROWTYPE;
    v_wallet public.ppob_wallets%ROWTYPE;
    v_method text;
BEGIN
    SELECT * INTO v_inv
    FROM public.ppob_topup_invoices
    WHERE order_id = btrim(coalesce(p_order_id, ''))
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TOPUP_INVOICE_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;

    IF v_inv.status = 'PAID' THEN
        RETURN jsonb_build_object(
            'already', true,
            'status', v_inv.status,
            'wallet_balance', coalesce((SELECT balance FROM public.ppob_wallets WHERE user_id = v_inv.user_id), 0)
        );
    END IF;

    IF p_success THEN
        IF lower(btrim(coalesce(p_status, ''))) NOT IN ('settlement', 'capture') THEN
            RAISE EXCEPTION 'PPOB_TOPUP_STATUS_INVALID' USING ERRCODE = '22023';
        END IF;
        IF p_gross_amount IS NULL OR p_gross_amount <> (v_inv.amount + v_inv.fee)::numeric THEN
            RAISE EXCEPTION 'PPOB_TOPUP_AMOUNT_MISMATCH' USING ERRCODE = '22023';
        END IF;

        UPDATE public.ppob_topup_invoices
        SET status = 'PAID',
            midtrans_transaction_id = coalesce(nullif(btrim(coalesce(p_transaction_id, '')), ''), midtrans_transaction_id),
            midtrans_status = coalesce(nullif(btrim(coalesce(p_status, '')), ''), midtrans_status),
            fraud_status = coalesce(p_raw ->> 'fraud_status', fraud_status),
            gross_amount = coalesce(p_gross_amount, gross_amount),
            paid_at = coalesce(p_paid_at, now()),
            raw_response = coalesce(p_raw, raw_response),
            updated_at = now()
        WHERE id = v_inv.id
        RETURNING * INTO v_inv;

        v_method := CASE WHEN v_inv.payment_type = 'QRIS' THEN 'QRIS' ELSE 'TRANSFER' END;

        INSERT INTO public.ppob_topups (
            user_id, amount, method, proof_path, deposit_code, fee, total_transfer,
            status, note, iak_balance_after, reviewed_at, auto_verified
        ) VALUES (
            v_inv.user_id, v_inv.amount, v_method, v_inv.order_id, v_inv.order_id,
            v_inv.fee, coalesce(p_gross_amount, (v_inv.amount + v_inv.fee)::numeric)::bigint,
            'APPROVED',
            'Midtrans ' || coalesce(p_status, 'settlement') || coalesce(' ' || p_transaction_id, ''),
            NULL, now(), true
        ) RETURNING * INTO v_topup;

        INSERT INTO public.ppob_wallets (user_id)
        VALUES (v_inv.user_id)
        ON CONFLICT (user_id) DO NOTHING;

        SELECT * INTO v_wallet
        FROM public.ppob_wallets
        WHERE user_id = v_inv.user_id
        FOR UPDATE;

        UPDATE public.ppob_wallets
        SET balance = balance + v_inv.amount, updated_at = now()
        WHERE user_id = v_inv.user_id
        RETURNING * INTO v_wallet;

        INSERT INTO public.ppob_wallet_ledger
            (user_id, delta, balance_after, kind, ref_type, ref_id, note, created_by)
        VALUES
            (v_inv.user_id, v_inv.amount, v_wallet.balance, 'TOPUP', 'TOPUP',
             v_topup.id, 'Top up Midtrans ' || v_inv.order_id, v_inv.user_id);

        INSERT INTO public.ppob_audit (actor, action, entity, entity_id, after)
        VALUES
            (v_inv.user_id, 'MIDTRANS_TOPUP_SETTLED', 'ppob_topup_invoices', v_inv.id::text, to_jsonb(v_inv));

        RETURN jsonb_build_object(
            'already', false,
            'status', v_inv.status,
            'wallet_balance', v_wallet.balance,
            'topup_id', v_topup.id
        );
    END IF;

    UPDATE public.ppob_topup_invoices
    SET status = CASE
            WHEN lower(coalesce(p_status, '')) IN ('expire', 'expired', 'cancel', 'canceled')
                THEN 'EXPIRED'
            ELSE 'FAILED'
        END,
        midtrans_transaction_id = coalesce(nullif(btrim(coalesce(p_transaction_id, '')), ''), midtrans_transaction_id),
        midtrans_status = coalesce(nullif(btrim(coalesce(p_status, '')), ''), midtrans_status),
        fraud_status = coalesce(p_raw ->> 'fraud_status', fraud_status),
        gross_amount = coalesce(p_gross_amount, gross_amount),
        raw_response = coalesce(p_raw, raw_response),
        updated_at = now()
    WHERE id = v_inv.id
    RETURNING * INTO v_inv;

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, after)
    VALUES
        (v_inv.user_id, 'MIDTRANS_TOPUP_NOT_PAID', 'ppob_topup_invoices', v_inv.id::text, to_jsonb(v_inv));

    RETURN jsonb_build_object(
        'already', false,
        'status', v_inv.status,
        'wallet_balance', coalesce((SELECT balance FROM public.ppob_wallets WHERE user_id = v_inv.user_id), 0)
    );
END;
$$;

REVOKE ALL ON FUNCTION public.ppob_topup_invoice_settle(text, boolean, text, text, numeric, jsonb, timestamptz) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_topup_invoice_settle(text, boolean, text, text, numeric, jsonb, timestamptz) TO service_role;

-- Riwayat invoice milik user sendiri (pola sama dengan ppob_my_topups).
CREATE OR REPLACE FUNCTION public.ppob_my_topup_invoices(p_limit integer DEFAULT 30)
RETURNS TABLE (
    id uuid,
    order_id text,
    amount bigint,
    fee bigint,
    payment_type text,
    bank text,
    status text,
    va_number text,
    qr_string text,
    qr_url text,
    redirect_url text,
    midtrans_status text,
    fraud_status text,
    paid_at timestamptz,
    expires_at timestamptz,
    created_at timestamptz
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT i.id, i.order_id, i.amount, i.fee, i.payment_type, i.bank, i.status,
           i.va_number, i.qr_string, i.qr_url, i.redirect_url, i.midtrans_status,
           i.fraud_status, i.paid_at, i.expires_at, i.created_at
    FROM public.ppob_topup_invoices i
    WHERE i.user_id = auth.uid()
    ORDER BY i.created_at DESC
    LIMIT greatest(1, least(coalesce(p_limit, 30), 100));
$$;

REVOKE ALL ON FUNCTION public.ppob_my_topup_invoices(integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ppob_my_topup_invoices(integer) TO authenticated;

NOTIFY pgrst, 'reload schema';

COMMIT;
