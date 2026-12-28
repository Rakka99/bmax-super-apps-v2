-- ============================================================================
-- PHASE 133 - PPOB PROVIDER DIGIFLAZZ (TAMBAHAN SELAIN DIGIPRO/IAK)
-- ----------------------------------------------------------------------------
-- Aditif & kompatibel mundur:
--   1) ppob_transactions.provider_ref_id: ref_id transaksi provider (inquiry ->
--      pay-pasca/status-pasca memakai ref_id yang sama). Unique per provider
--      untuk mencegah dua transaksi lokal memakai ref_id provider yang sama.
--   2) ppob_begin_payment: provider dibaca dari p_inquiry->>'provider' (default
--      IAK untuk kompatibilitas). DIGIPRO/DIGIFLAZZ wajib provider_ref_id;
--      wallet debit = provider_cost (DIGIPRO: Σ nilai_tagihan + Σ denda;
--      DIGIFLAZZ: price yang dipotong dari deposit Bmax).
--   3) ppob_finish_payment: baseline saldo IAK hanya dikurangi untuk transaksi
--      provider IAK; status FAILED terminal (idempoten untuk FAILED->FAILED,
--      transisi lain ditolak).
--   4) ppob_mark_processing: pesan event provider-aware.
--   5) enforce_irisan_carry_transition: bypass sempit khusus penutupan carry
--      oleh pembayaran PPOB DIGIPRO/DIGIFLAZZ SUCCESS yang punya bukti
--      idpel+periode, lewat GUC bmax.allow_carry_ppob_provider_paid_close='on'.
--   6) ppob_sync_monitoring_paid: untuk transaksi DIGIPRO/DIGIFLAZZ SUCCESS,
--      carry UNPAID pada periode yang sama ikut ditutup ke NORMAL/PAID dengan
--      unchanged amount/penalty, dicatat ke billing_provider_paid_carry_close_log,
--      dan notifikasi BILLING_PAID basi dihapus.
-- Tidak mengubah skema/finansial billing lain di luar penutupan status carry
-- yang sudah diizinkan guard.
-- ============================================================================

BEGIN;

-- ---------------------------------------------------------------------------
-- 0. Kolom & tabel pendukung
-- ---------------------------------------------------------------------------

ALTER TABLE public.ppob_transactions
    ADD COLUMN IF NOT EXISTS provider_ref_id text;

CREATE UNIQUE INDEX IF NOT EXISTS ppob_transactions_provider_ref_uidx
    ON public.ppob_transactions (provider, provider_ref_id)
    WHERE provider_ref_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS public.billing_provider_paid_carry_close_log (
    id bigserial PRIMARY KEY,
    billing_id uuid NOT NULL,
    customer_id uuid,
    id_pelanggan text,
    period text,
    amount numeric,
    penalty numeric,
    validation_status text,
    provider_reason text,
    captured_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_provider_paid_carry_close_log_billing
    ON public.billing_provider_paid_carry_close_log (billing_id, captured_at DESC);

-- ---------------------------------------------------------------------------
-- 1. BEGIN PAYMENT (provider-aware, DIGIPRO/DIGIFLAZZ memakai provider_ref_id)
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
    v_settings       public.ppob_settings%ROWTYPE;
    v_member         public.ppob_members%ROWTYPE;
    v_wallet         public.ppob_wallets%ROWTYPE;
    v_tx             public.ppob_transactions%ROWTYPE;
    v_total          bigint;
    v_deduct         bigint;
    v_provider       text;
    v_provider_ref   text;
    v_inquiry_ref    text;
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
    v_provider := upper(btrim(coalesce(p_inquiry ->> 'provider', '')));
    IF v_provider = '' THEN
        v_provider := 'IAK';
    END IF;
    IF v_provider NOT IN ('IAK', 'DIGIPRO', 'DIGIFLAZZ') THEN
        RAISE EXCEPTION 'PPOB_INVALID_PROVIDER' USING ERRCODE = '22023';
    END IF;

    IF v_provider = 'DIGIFLAZZ' THEN
        -- Digiflazz: provider_ref_id wajib; wallet debit = provider_cost (= price).
        -- Tidak memaksakan bill_amount + penalty = provider_cost karena `price`
        -- (potongan deposit Bmax) dapat berbeda dari rincian detail.
        v_provider_ref := nullif(btrim(coalesce(p_inquiry ->> 'provider_ref_id', '')), '');
        IF v_provider_ref IS NULL OR length(v_provider_ref) > 160 THEN
            RAISE EXCEPTION 'PPOB_PROVIDER_REF_REQUIRED' USING ERRCODE = '22023';
        END IF;
        v_inquiry_ref := v_provider_ref;
        v_deduct := p_provider_cost;
    ELSIF v_provider = 'DIGIPRO' THEN
        IF p_bill_amount + p_penalty <> p_provider_cost THEN
            RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
        END IF;
        v_provider_ref := nullif(btrim(coalesce(p_inquiry ->> 'provider_ref_id', '')), '');
        IF v_provider_ref IS NULL OR length(v_provider_ref) > 160 THEN
            RAISE EXCEPTION 'PPOB_PROVIDER_REF_REQUIRED' USING ERRCODE = '22023';
        END IF;
        v_inquiry_ref := v_provider_ref;
        -- For DigiPro, the wallet debit equals provider_cost (Σ nilai_tagihan +
        -- Σ denda). Never use DigiPro price/selling_price as a deduction basis.
        v_deduct := p_provider_cost;
    ELSE
        v_provider_ref := NULL;
        v_inquiry_ref := nullif(btrim(coalesce(p_inquiry ->> 'iak_ref_id', '')), '');
        v_deduct := coalesce(
            nullif(btrim(coalesce(p_inquiry ->> 'selling_price', '')), '')::numeric::bigint,
            p_provider_cost
        );
        IF v_deduct < 0 THEN
            v_deduct := p_provider_cost;
        END IF;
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

    UPDATE public.ppob_wallets
    SET balance = balance - p_provider_cost, updated_at = now()
    WHERE user_id = p_user_id
    RETURNING * INTO v_wallet;

    INSERT INTO public.ppob_transactions (
        user_id, ref_id, inquiry_ref, idpel, customer_name, period, tariff, power,
        bill_amount, penalty, provider_admin, provider_cost, provider_deduct, admin_fee,
        total_customer, wallet_debit, status, provider, provider_ref_id, inquiry
    ) VALUES (
        p_user_id, btrim(p_ref_id),
        v_inquiry_ref,
        btrim(p_idpel),
        nullif(btrim(coalesce(p_customer_name, '')), ''),
        nullif(btrim(coalesce(p_period, '')), ''),
        nullif(btrim(coalesce(p_tariff, '')), ''),
        nullif(btrim(coalesce(p_power, '')), ''),
        p_bill_amount, p_penalty, p_provider_admin, p_provider_cost, v_deduct, p_admin_fee,
        v_total, p_provider_cost, 'PENDING', v_provider, v_provider_ref, p_inquiry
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
-- 2. MARK PROCESSING (pesan provider-aware)
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_mark_processing(p_ref_id text)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_tx public.ppob_transactions%ROWTYPE;
    v_provider_label text;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(btrim(p_ref_id), 0));
    SELECT * INTO v_tx FROM public.ppob_transactions WHERE ref_id = btrim(p_ref_id) FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF v_tx.status = 'PENDING' THEN
        v_provider_label := CASE
            WHEN upper(coalesce(v_tx.provider, '')) = 'DIGIFLAZZ' THEN 'Digiflazz'
            WHEN upper(coalesce(v_tx.provider, '')) = 'DIGIPRO' THEN 'DigiPro'
            WHEN upper(coalesce(v_tx.provider, '')) = 'IAK' THEN 'IAK'
            ELSE coalesce(nullif(btrim(v_tx.provider), ''), 'provider')
        END;
        UPDATE public.ppob_transactions
        SET status = 'PROCESSING', updated_at = now()
        WHERE id = v_tx.id;
        INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
        VALUES (v_tx.id, 'PROCESSING', 'Dikirim ke provider ' || v_provider_label);
    END IF;
END;
$$;

-- ---------------------------------------------------------------------------
-- 3. FINISH PAYMENT (IAK baseline hanya untuk provider IAK; FAILED terminal)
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

    -- SUCCESS is terminal: repeated calls return the row unchanged.
    IF v_tx.status = 'SUCCESS' THEN
        RETURN jsonb_build_object('status', v_tx.status, 'transaction', row_to_json(v_tx)::jsonb);
    END IF;

    -- FAILED is terminal (refund already happened): FAILED->FAILED is
    -- idempotent, every other transition (SUCCESS/UNKNOWN) is rejected.
    IF v_tx.status = 'FAILED' THEN
        IF v_status = 'FAILED' THEN
            RETURN jsonb_build_object('status', v_tx.status, 'transaction', row_to_json(v_tx)::jsonb);
        END IF;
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

    -- Baseline saldo deposit IAK hanya relevan untuk transaksi IAK.
    IF v_status = 'SUCCESS' AND upper(coalesce(v_tx.provider, '')) = 'IAK' THEN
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
-- 4. GUARD IRISAN_CARRY: bypass sempit bukti PPOB DIGIPRO/DIGIFLAZZ SUCCESS
-- ---------------------------------------------------------------------------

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
      IF NOT EXISTS (
        SELECT 1
        FROM public.payments AS p
        WHERE p.billing_id = NEW.id
          AND p.status = 'PAID'
      ) AND NOT (
        coalesce(current_setting('bmax.allow_carry_provider_paid_close', true), '') = 'on'
        AND session_user IN ('postgres', 'supabase_admin')
      ) AND NOT (
        coalesce(current_setting('bmax.allow_carry_ppob_provider_paid_close', true), '') = 'on'
        AND EXISTS (
          SELECT 1
          FROM public.ppob_transactions t
          JOIN public.customers c ON c.id = NEW.customer_id
          WHERE upper(coalesce(t.provider, '')) IN ('DIGIPRO', 'DIGIFLAZZ')
            AND upper(coalesce(t.status, '')) = 'SUCCESS'
            AND t.provider_ref_id IS NOT NULL
            AND regexp_replace(coalesce(t.idpel, ''), '\D', '', 'g')
                = regexp_replace(coalesce(c.id_pelanggan, ''), '\D', '', 'g')
            AND jsonb_typeof(t.inquiry -> 'period_codes') = 'array'
            AND EXISTS (
              SELECT 1
              FROM jsonb_array_elements_text(t.inquiry -> 'period_codes') AS pe(period)
              WHERE pe.period = NEW.period
            )
        )
      ) THEN
        RAISE EXCEPTION 'IRISAN_CARRY close requires a verified PAID payment'
          USING ERRCODE = '23514';
      END IF;
      RETURN NEW;
    END IF;

    RAISE EXCEPTION 'IRISAN_CARRY cannot become IRISAN_MURNI or IRISAN_REVIEW'
      USING ERRCODE = '23514';
  END IF;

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
  'Rejects paid carry rows and allows only an atomic UNPAID carry -> NORMAL/PAID close with unchanged amount and penalty. Amount may be corrected only by a superuser session with bmax.allow_carry_amount_correction=on while penalty stays zero. Provider-paid closure may bypass the local payment check only with bmax.allow_carry_provider_paid_close=on (superuser) or bmax.allow_carry_ppob_provider_paid_close=on backed by a SUCCESS DIGIPRO/DIGIFLAZZ PPOB transaction for the same idpel+period.';

-- ---------------------------------------------------------------------------
-- 5. SINKRONISASI LUNAS PPOB -> MONITORING (+ tutup carry DIGIPRO/DIGIFLAZZ)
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
    v_periods        text[];
    v_count          integer := 0;
    v_carry_count    integer := 0;
    v_tx_id          uuid;
    v_tx_provider    text;
    v_tx_status      text;
    v_allow_carry    boolean := false;
    v_closed_ids     uuid[] := ARRAY[]::uuid[];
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

    SELECT id, upper(coalesce(provider, '')), upper(coalesce(status, ''))
    INTO v_tx_id, v_tx_provider, v_tx_status
    FROM public.ppob_transactions
    WHERE ref_id = btrim(coalesce(p_ref_id, ''))
    LIMIT 1;

    v_allow_carry := v_tx_id IS NOT NULL
        AND v_tx_provider IN ('DIGIPRO', 'DIGIFLAZZ')
        AND v_tx_status = 'SUCCESS';

    IF v_allow_carry THEN
        -- Guard hanya mengizinkan penutupan bila ada bukti transaksi PPOB
        -- DIGIPRO/DIGIFLAZZ SUCCESS untuk idpel+periode yang sama; setting ini
        -- lokal transaksi dan langsung dibersihkan setelah UPDATE.
        PERFORM set_config('bmax.allow_carry_ppob_provider_paid_close', 'on', true);

        WITH target AS (
            SELECT b.id, b.customer_id, c.id_pelanggan, b.period,
                   b.amount, b.penalty
            FROM public.billings b
            JOIN public.customers c ON c.id = b.customer_id
            WHERE btrim(coalesce(c.id_pelanggan, '')) = btrim(coalesce(p_idpel, ''))
              AND b.period = ANY(v_periods)
              AND upper(coalesce(b.status, '')) <> 'PAID'
              AND upper(coalesce(b.irisan_kind, 'NORMAL')) = 'IRISAN_CARRY'
        ),
        logged AS (
            INSERT INTO public.billing_provider_paid_carry_close_log (
                billing_id, customer_id, id_pelanggan, period,
                amount, penalty, validation_status, provider_reason
            )
            SELECT id, customer_id, id_pelanggan, period,
                   amount, penalty, 'PAID',
                   CASE WHEN v_tx_provider = 'DIGIFLAZZ' THEN 'PPOB_DIGIFLAZZ_PAID' ELSE 'PPOB_DIGIPRO_PAID' END
            FROM target
            RETURNING billing_id
        ),
        closed AS (
            UPDATE public.billings b
            SET status = 'PAID',
                irisan_kind = 'NORMAL',
                synced_at = now(),
                external_reference = coalesce(
                    nullif(btrim(coalesce(b.external_reference, '')), ''),
                    nullif(btrim(coalesce(p_ref_id, '')), '')
                ),
                updated_at = now()
            FROM logged l
            WHERE b.id = l.billing_id
            RETURNING b.id
        )
        SELECT count(*), coalesce(array_agg(id), ARRAY[]::uuid[])
        INTO v_carry_count, v_closed_ids
        FROM closed;

        PERFORM set_config('bmax.allow_carry_ppob_provider_paid_close', '', true);

        IF v_carry_count > 0 THEN
            DELETE FROM public.user_notifications un
            WHERE un.type = 'BILLING_PAID'
              AND un.entity_type = 'BILLING'
              AND un.entity_id = ANY (v_closed_ids);
            v_count := v_count + v_carry_count;
        END IF;
    END IF;

    IF v_tx_id IS NOT NULL THEN
        INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
        VALUES (
            v_tx_id,
            'SUCCESS',
            'Monitoring: ' || v_count || ' tagihan ditandai PAID'
            || CASE WHEN v_carry_count > 0 THEN ' (carry ' || v_carry_count || ')' ELSE '' END
            || CASE WHEN p_serial IS NOT NULL AND btrim(p_serial) <> '' THEN ' (serial ' || btrim(p_serial) || ')' ELSE '' END
        );
    END IF;

    RETURN v_count;
END;
$$;

-- ---------------------------------------------------------------------------
-- 6. GRANT
-- ---------------------------------------------------------------------------

REVOKE ALL ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_mark_processing(text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_mark_processing(text) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_finish_payment(text, text, text, text, text, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_finish_payment(text, text, text, text, text, text) TO service_role;

REVOKE ALL ON FUNCTION public.ppob_sync_monitoring_paid(text, text[], text, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ppob_sync_monitoring_paid(text, text[], text, text) TO service_role;

NOTIFY pgrst, 'reload schema';

COMMIT;
