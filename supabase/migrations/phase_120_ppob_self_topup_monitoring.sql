-- ============================================================================
-- PHASE 120 - TOP UP MANDIRI IAK + SINKRONISASI LUNAS KE MONITORING
-- ----------------------------------------------------------------------------
-- 1) Top up mandiri per user:
--    * User membuka halaman resmi IAK, membuat deposit, lalu mencatat Kode
--      Deposit/Nominal/Biaya di aplikasi.
--    * Edge memanggil Check Balance resmi IAK, lalu RPC ini memverifikasi
--      otomatis bila saldo IAK naik >= nominal dan mengkredit saldo user.
--      Tidak perlu pengajuan/approval admin.
--    * Baseline saldo IAK disimpan di ppob_iak_balance_state; setiap
--      pembayaran sukses mengurangi baseline sebesar selling_price IAK agar
--      delta deposit tidak tercampur dengan pemakaian.
--
-- 2) Sinkronisasi status lunas ke monitoring:
--    * Setelah pay-pasca sukses, edge memanggil ppob_sync_monitoring_paid
--      untuk menandai billings (IDPEL + periode IAK) menjadi PAID sehingga
--      dashboard, saldo, daily collection, dan Realtime monitoring ikut lunas.
--    * Hanya baris non-IRISAN_CARRY yang disentuh; guard IRISAN carry tetap
--      berlaku.
--
-- Aditif. Tidak mengubah skema/tabel domain penagihan selain UPDATE status
-- yang diminta melalui RPC khusus service_role.
-- ============================================================================

BEGIN;

ALTER TABLE public.ppob_transactions
    ADD COLUMN IF NOT EXISTS provider_deduct bigint;

ALTER TABLE public.ppob_topups
    ADD COLUMN IF NOT EXISTS deposit_code text,
    ADD COLUMN IF NOT EXISTS fee bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS total_transfer bigint,
    ADD COLUMN IF NOT EXISTS iak_balance_after bigint,
    ADD COLUMN IF NOT EXISTS auto_verified boolean NOT NULL DEFAULT false;

CREATE UNIQUE INDEX IF NOT EXISTS ppob_topups_deposit_code_key
    ON public.ppob_topups (deposit_code)
    WHERE deposit_code IS NOT NULL;

CREATE TABLE IF NOT EXISTS public.ppob_iak_balance_state (
    id             smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    last_balance   bigint NOT NULL DEFAULT 0 CHECK (last_balance >= 0),
    last_synced_at timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.ppob_iak_balance_state ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.ppob_iak_balance_state FROM PUBLIC, anon, authenticated;

-- Saldo deposit IAK aktual saat migrasi = Rp 0 (sudah diverifikasi lewat
-- Check Balance API resmi). Baseline ini dijaga oleh pembayaran sukses dan
-- top up mandiri berikutnya.
INSERT INTO public.ppob_iak_balance_state (id, last_balance)
VALUES (1, 0)
ON CONFLICT (id) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 1. BEGIN PAYMENT (simpan selling_price IAK sebagai provider_deduct)
-- ---------------------------------------------------------------------------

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

-- ---------------------------------------------------------------------------
-- 2. FINISH PAYMENT (kurangi baseline saldo IAK saat sukses)
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_finish_payment(
    p_ref_id text,
    p_status text,
    p_provider_ref text DEFAULT NULL,
    p_serial text DEFAULT NULL,
    p_message text DEFAULT NULL,
    p_error_code text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_tx     public.ppob_transactions%ROWTYPE;
    v_wallet public.ppob_wallets%ROWTYPE;
    v_status text := upper(btrim(coalesce(p_status, '')));
BEGIN
    IF v_status NOT IN ('SUCCESS', 'FAILED', 'UNKNOWN') THEN
        RAISE EXCEPTION 'PPOB_INVALID_STATUS' USING ERRCODE = '22023';
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended(btrim(p_ref_id), 0));

    SELECT * INTO v_tx FROM public.ppob_transactions WHERE ref_id = btrim(p_ref_id) FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;

    IF v_tx.status = 'SUCCESS' THEN
        RETURN jsonb_build_object('status', v_tx.status, 'transaction', row_to_json(v_tx)::jsonb);
    END IF;
    IF v_tx.status = 'FAILED' AND v_status = 'SUCCESS' THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_ALREADY_FAILED' USING ERRCODE = '22023';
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
             v_tx.id, 'Refund transaksi ' || v_tx.ref_id, NULL);
    END IF;

    UPDATE public.ppob_transactions
    SET status = v_status,
        provider_ref = coalesce(nullif(btrim(coalesce(p_provider_ref, '')), ''), provider_ref),
        serial = coalesce(nullif(btrim(coalesce(p_serial, '')), ''), serial),
        error_code = CASE WHEN v_status = 'SUCCESS' THEN NULL ELSE nullif(btrim(coalesce(p_error_code, '')), '') END,
        error_message = CASE WHEN v_status = 'SUCCESS' THEN NULL ELSE nullif(btrim(coalesce(p_message, '')), '') END,
        paid_at = CASE WHEN v_status = 'SUCCESS' THEN now() ELSE paid_at END,
        updated_at = now()
    WHERE id = v_tx.id
    RETURNING * INTO v_tx;

    IF v_status = 'SUCCESS' THEN
        UPDATE public.ppob_iak_balance_state
        SET last_balance = greatest(0, last_balance - coalesce(v_tx.provider_deduct, v_tx.provider_cost)),
            updated_at = now()
        WHERE id = 1;
    END IF;

    INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
    VALUES (v_tx.id, v_status, nullif(btrim(coalesce(p_message, '')), ''));

    RETURN jsonb_build_object('status', v_tx.status, 'transaction', row_to_json(v_tx)::jsonb);
END;
$$;

-- ---------------------------------------------------------------------------
-- 3. TOP UP MANDIRI (auto-verifikasi Check Balance IAK)
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_self_topup_claim(
    p_user_id uuid,
    p_deposit_code text,
    p_nominal bigint,
    p_fee bigint,
    p_method text,
    p_iak_balance bigint
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_settings public.ppob_settings%ROWTYPE;
    v_member   public.ppob_members%ROWTYPE;
    v_code     text;
    v_method   text;
    v_state    public.ppob_iak_balance_state%ROWTYPE;
    v_topup    public.ppob_topups%ROWTYPE;
    v_wallet   public.ppob_wallets%ROWTYPE;
    v_delta    bigint;
    v_verified boolean := false;
    v_already  boolean := false;
BEGIN
    IF p_user_id IS NULL THEN
        RAISE EXCEPTION 'PPOB_UNAUTHORIZED' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_settings FROM public.ppob_settings WHERE id = 1;
    IF NOT coalesce(v_settings.enabled, false) THEN
        RAISE EXCEPTION 'PPOB_DISABLED' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_member FROM public.ppob_members WHERE user_id = p_user_id AND active IS TRUE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_MEMBER_INACTIVE' USING ERRCODE = '42501';
    END IF;

    v_code := upper(regexp_replace(coalesce(p_deposit_code, ''), '[^A-Za-z0-9-]', '', 'g'));
    IF length(v_code) < 4 OR length(v_code) > 40 THEN
        RAISE EXCEPTION 'PPOB_DEPOSIT_CODE_INVALID' USING ERRCODE = '22023';
    END IF;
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
    IF p_iak_balance IS NULL OR p_iak_balance < 0 THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('topup:' || v_code, 0));

    SELECT * INTO v_state FROM public.ppob_iak_balance_state WHERE id = 1 FOR UPDATE;
    IF NOT FOUND THEN
        INSERT INTO public.ppob_iak_balance_state (id, last_balance)
        VALUES (1, 0)
        ON CONFLICT (id) DO NOTHING;
        SELECT * INTO v_state FROM public.ppob_iak_balance_state WHERE id = 1 FOR UPDATE;
    END IF;

    SELECT * INTO v_topup FROM public.ppob_topups WHERE deposit_code = v_code FOR UPDATE;
    IF FOUND THEN
        IF v_topup.user_id <> p_user_id THEN
            RAISE EXCEPTION 'PPOB_DEPOSIT_CODE_USED' USING ERRCODE = '42501';
        END IF;
        IF v_topup.status = 'APPROVED' THEN
            v_already := true;
            RETURN jsonb_build_object(
                'verified', true,
                'already', true,
                'wallet_balance', coalesce((SELECT balance FROM public.ppob_wallets WHERE user_id = p_user_id), 0),
                'iak_balance', p_iak_balance,
                'topup', row_to_json(v_topup)::jsonb,
                'message', 'Top up sudah terverifikasi sebelumnya.'
            );
        END IF;
        IF v_topup.status = 'REJECTED' THEN
            RAISE EXCEPTION 'PPOB_DEPOSIT_REJECTED' USING ERRCODE = '22023';
        END IF;
        IF v_topup.amount <> p_nominal THEN
            RAISE EXCEPTION 'PPOB_DEPOSIT_AMOUNT_MISMATCH' USING ERRCODE = '22023';
        END IF;
    END IF;

    v_delta := p_iak_balance - v_state.last_balance;

    IF v_delta >= p_nominal THEN
        v_verified := true;
        IF v_topup.id IS NULL THEN
            INSERT INTO public.ppob_topups (
                user_id, amount, method, proof_path, deposit_code, fee,
                total_transfer, status, note, iak_balance_after, reviewed_at, auto_verified
            ) VALUES (
                p_user_id, p_nominal, v_method, v_code, v_code, p_fee,
                p_nominal + p_fee, 'APPROVED',
                'Terverifikasi otomatis via Check Balance IAK', p_iak_balance, now(), true
            ) RETURNING * INTO v_topup;
        ELSE
            UPDATE public.ppob_topups
            SET status = 'APPROVED',
                method = v_method,
                fee = p_fee,
                total_transfer = v_topup.amount + p_fee,
                iak_balance_after = p_iak_balance,
                reviewed_at = now(),
                auto_verified = true,
                note = 'Terverifikasi otomatis via Check Balance IAK'
            WHERE id = v_topup.id
            RETURNING * INTO v_topup;
        END IF;

        INSERT INTO public.ppob_wallets (user_id)
        VALUES (p_user_id)
        ON CONFLICT (user_id) DO NOTHING;
        SELECT * INTO v_wallet FROM public.ppob_wallets WHERE user_id = p_user_id FOR UPDATE;
        UPDATE public.ppob_wallets
        SET balance = balance + v_topup.amount, updated_at = now()
        WHERE user_id = p_user_id
        RETURNING * INTO v_wallet;

        INSERT INTO public.ppob_wallet_ledger
            (user_id, delta, balance_after, kind, ref_type, ref_id, note, created_by)
        VALUES
            (p_user_id, v_topup.amount, v_wallet.balance, 'TOPUP', 'TOPUP',
             v_topup.id, 'Top up mandiri IAK ' || v_code, p_user_id)
        ON CONFLICT (kind, ref_type, ref_id) DO NOTHING;

        UPDATE public.ppob_iak_balance_state
        SET last_balance = p_iak_balance, last_synced_at = now(), updated_at = now()
        WHERE id = 1;

        INSERT INTO public.ppob_audit (actor, action, entity, entity_id, after)
        VALUES (p_user_id, 'AUTO_VERIFY_IAK_TOPUP', 'ppob_topups', v_topup.id::text, to_jsonb(v_topup));
    ELSE
        IF v_topup.id IS NULL THEN
            INSERT INTO public.ppob_topups (
                user_id, amount, method, proof_path, deposit_code, fee, total_transfer,
                status, note
            ) VALUES (
                p_user_id, p_nominal, v_method, v_code, v_code, p_fee, p_nominal + p_fee,
                'PENDING', 'Menunggu dana masuk ke deposit IAK (belum terdeteksi Check Balance).'
            ) RETURNING * INTO v_topup;
        END IF;
    END IF;

    RETURN jsonb_build_object(
        'verified', v_verified,
        'already', v_already,
        'wallet_balance', coalesce((SELECT balance FROM public.ppob_wallets WHERE user_id = p_user_id), 0),
        'iak_balance', p_iak_balance,
        'delta', v_delta,
        'topup', row_to_json(v_topup)::jsonb,
        'message', CASE
            WHEN v_verified THEN 'Pembayaran terverifikasi. Saldo masuk otomatis.'
            ELSE 'Dana belum terdeteksi di deposit IAK. Jika sudah membayar, tunggu beberapa saat lalu cek lagi.'
        END
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_set_iak_balance_baseline(p_balance bigint)
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    PERFORM public.ppob_ensure_member();
    IF public.ppob_current_role() <> 'OWNER' THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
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
$$;

-- ---------------------------------------------------------------------------
-- 4. SINKRONISASI LUNAS PPOB -> MONITORING (billings PAID)
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_sync_monitoring_paid(
    p_idpel text,
    p_periods text[],
    p_ref_id text,
    p_serial text DEFAULT NULL
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_periods text[];
    v_count   integer := 0;
    v_tx_id   uuid;
BEGIN
    SELECT array_agg(DISTINCT d)
    INTO v_periods
    FROM (
        SELECT regexp_replace(coalesce(x, ''), '\D', '', 'g') AS d
        FROM unnest(coalesce(p_periods, ARRAY[]::text[])) AS x
    ) s
    WHERE d ~ '^\d{6}$';

    IF v_periods IS NULL OR cardinality(v_periods) = 0 THEN
        v_periods := ARRAY[to_char((now() AT TIME ZONE 'Asia/Jakarta'), 'YYYYMM')];
    END IF;

    UPDATE public.billings b
    SET status = 'PAID',
        synced_at = now(),
        external_reference = coalesce(
            nullif(btrim(coalesce(b.external_reference, '')), ''),
            nullif(btrim(coalesce(p_ref_id, '')), '')
        )
    WHERE b.customer_id IN (
            SELECT c.id
            FROM public.customers c
            WHERE btrim(coalesce(c.id_pelanggan, '')) = btrim(coalesce(p_idpel, ''))
        )
      AND b.period = ANY(v_periods)
      AND upper(coalesce(b.status, '')) <> 'PAID'
      AND upper(coalesce(b.irisan_kind, 'NORMAL')) <> 'IRISAN_CARRY';

    GET DIAGNOSTICS v_count = ROW_COUNT;

    SELECT id INTO v_tx_id
    FROM public.ppob_transactions
    WHERE ref_id = btrim(coalesce(p_ref_id, ''))
    LIMIT 1;

    IF v_tx_id IS NOT NULL THEN
        INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
        VALUES (
            v_tx_id,
            'SUCCESS',
            'Monitoring: ' || v_count || ' tagihan ditandai PAID'
            || CASE WHEN p_serial IS NOT NULL AND btrim(p_serial) <> '' THEN ' (serial ' || btrim(p_serial) || ')' ELSE '' END
        );
    END IF;

    RETURN v_count;
END;
$$;

-- ---------------------------------------------------------------------------
-- 5. GRANT
-- ---------------------------------------------------------------------------

REVOKE ALL ON FUNCTION public.ppob_self_topup_claim(uuid, text, bigint, bigint, text, bigint) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_self_topup_claim(uuid, text, bigint, bigint, text, bigint) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_sync_monitoring_paid(text, text[], text, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_sync_monitoring_paid(text, text[], text, text) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_admin_set_iak_balance_baseline(bigint) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ppob_admin_set_iak_balance_baseline(bigint) TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) TO service_role;
REVOKE ALL ON FUNCTION public.ppob_finish_payment(text, text, text, text, text, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_finish_payment(text, text, text, text, text, text) TO service_role;

NOTIFY pgrst, 'reload schema';

COMMIT;
