-- ============================================================================
-- PHASE 118 - PPOB CORE (PLN PASCABAYAR, PROVIDER IAK)
-- ----------------------------------------------------------------------------
-- Modul PPOB di dalam aplikasi BMAX Super Apps. Semua objek baru berprefix
-- `ppob_`; TIDAK ada perubahan pada tabel/fungsi penagihan/monitoring yang
-- sudah berjalan (profiles, billings, pitu_*, dsb).
--
-- Prinsip:
--   * Satu database yang sama, tanpa database/schema baru.
--   * Semua penulisan saldo/transaksi lewat RPC SECURITY DEFINER.
--   * Ledger append-only + unique idempotency key.
--   * Fitur dibuka lewat ppob_settings.enabled / pay_enabled (default MATI).
--   * Member dibuat lazy dari public.profiles saat pertama membuka PPOB;
--     tidak ada trigger pada tabel profiles.
--
-- Read-only terhadap domain lama. Aman dijalankan saat monitoring produksi
-- berjalan.
-- ============================================================================

BEGIN;

-- ---------------------------------------------------------------------------
-- 1. TABEL
-- ---------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.ppob_members (
    user_id            uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    role               text NOT NULL DEFAULT 'MITRA'
                       CHECK (role IN ('OWNER', 'ADMIN', 'MITRA', 'KASIR')),
    active             boolean NOT NULL DEFAULT true,
    admin_fee_default  bigint NOT NULL DEFAULT 3000 CHECK (admin_fee_default >= 0),
    admin_fee_min      bigint NOT NULL DEFAULT 0 CHECK (admin_fee_min >= 0),
    admin_fee_max      bigint NOT NULL DEFAULT 10000 CHECK (admin_fee_max >= 0),
    can_edit_fee       boolean NOT NULL DEFAULT true,
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ppob_members_fee_range CHECK (
        admin_fee_min <= admin_fee_default AND admin_fee_default <= admin_fee_max
    )
);

CREATE INDEX IF NOT EXISTS ppob_members_role_active_idx
    ON public.ppob_members (role, active);

CREATE TABLE IF NOT EXISTS public.ppob_wallets (
    user_id    uuid PRIMARY KEY REFERENCES public.ppob_members(user_id) ON DELETE CASCADE,
    balance    bigint NOT NULL DEFAULT 0 CHECK (balance >= 0),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.ppob_wallet_ledger (
    id            bigserial PRIMARY KEY,
    user_id       uuid NOT NULL REFERENCES public.ppob_members(user_id) ON DELETE CASCADE,
    delta         bigint NOT NULL CHECK (delta <> 0),
    balance_after bigint NOT NULL CHECK (balance_after >= 0),
    kind          text NOT NULL CHECK (kind IN ('TOPUP', 'PAYMENT', 'REFUND', 'ADJUSTMENT')),
    ref_type      text NOT NULL,
    ref_id        uuid NOT NULL,
    note          text,
    created_by    uuid,
    created_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ppob_wallet_ledger_once UNIQUE (kind, ref_type, ref_id)
);

CREATE INDEX IF NOT EXISTS ppob_wallet_ledger_user_idx
    ON public.ppob_wallet_ledger (user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS public.ppob_topups (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid NOT NULL REFERENCES public.ppob_members(user_id) ON DELETE CASCADE,
    amount      bigint NOT NULL CHECK (amount BETWEEN 10000 AND 50000000),
    method      text NOT NULL DEFAULT 'TRANSFER'
                CHECK (method IN ('TRANSFER', 'CASH', 'QRIS')),
    proof_path  text,
    status      text NOT NULL DEFAULT 'PENDING'
                CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    note        text,
    reviewed_by uuid,
    reviewed_at timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ppob_topups_user_idx
    ON public.ppob_topups (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ppob_topups_status_idx
    ON public.ppob_topups (status, created_at DESC);

CREATE TABLE IF NOT EXISTS public.ppob_transactions (
    id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id        uuid NOT NULL REFERENCES public.ppob_members(user_id) ON DELETE RESTRICT,
    ref_id         text NOT NULL UNIQUE,
    /** ref_id inquiry IAK; dipakai checkstatus (bukan ref_id pembayaran). */
    inquiry_ref    text,
    idpel          text NOT NULL,
    customer_name  text,
    period         text,
    tariff         text,
    power          text,
    bill_amount    bigint NOT NULL DEFAULT 0 CHECK (bill_amount >= 0),
    penalty        bigint NOT NULL DEFAULT 0 CHECK (penalty >= 0),
    provider_admin bigint NOT NULL DEFAULT 0 CHECK (provider_admin >= 0),
    provider_cost  bigint NOT NULL CHECK (provider_cost > 0),
    admin_fee      bigint NOT NULL DEFAULT 0 CHECK (admin_fee >= 0),
    total_customer bigint NOT NULL CHECK (total_customer >= provider_cost),
    wallet_debit   bigint NOT NULL CHECK (wallet_debit = provider_cost),
    status         text NOT NULL DEFAULT 'PENDING'
                   CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCESS', 'FAILED', 'UNKNOWN')),
    provider       text NOT NULL DEFAULT 'IAK',
    provider_ref   text,
    serial         text,
    inquiry        jsonb,
    error_code     text,
    error_message  text,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    paid_at        timestamptz
);

-- Untuk database yang sudah pernah menjalankan versi awal phase 118.
ALTER TABLE public.ppob_transactions
    ADD COLUMN IF NOT EXISTS inquiry_ref text;

CREATE INDEX IF NOT EXISTS ppob_transactions_user_idx
    ON public.ppob_transactions (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ppob_transactions_unresolved_idx
    ON public.ppob_transactions (status, created_at)
    WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN');
CREATE INDEX IF NOT EXISTS ppob_transactions_idpel_idx
    ON public.ppob_transactions (idpel);

CREATE TABLE IF NOT EXISTS public.ppob_transaction_events (
    id             bigserial PRIMARY KEY,
    transaction_id uuid NOT NULL REFERENCES public.ppob_transactions(id) ON DELETE CASCADE,
    status         text NOT NULL,
    message        text,
    created_at     timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ppob_transaction_events_tx_idx
    ON public.ppob_transaction_events (transaction_id, created_at);

CREATE TABLE IF NOT EXISTS public.ppob_settings (
    id               smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    enabled          boolean NOT NULL DEFAULT false,
    pay_enabled      boolean NOT NULL DEFAULT false,
    company_name     text NOT NULL DEFAULT 'BMAX PPOB',
    receipt_footer   text,
    bank_accounts    jsonb NOT NULL DEFAULT '[]'::jsonb,
    default_fee      bigint NOT NULL DEFAULT 3000 CHECK (default_fee >= 0),
    default_fee_min  bigint NOT NULL DEFAULT 0 CHECK (default_fee_min >= 0),
    default_fee_max  bigint NOT NULL DEFAULT 10000 CHECK (default_fee_max >= 0),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    updated_by       uuid
);

CREATE TABLE IF NOT EXISTS public.ppob_audit (
    id         bigserial PRIMARY KEY,
    actor      uuid,
    action     text NOT NULL,
    entity     text NOT NULL,
    entity_id  text,
    before     jsonb,
    after      jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ppob_audit_created_idx
    ON public.ppob_audit (created_at DESC);

-- ---------------------------------------------------------------------------
-- 2. HELPER ROLE / MEMBER
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_current_role()
RETURNS text
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT m.role
    FROM public.ppob_members m
    WHERE m.user_id = auth.uid()
      AND m.active IS TRUE
    LIMIT 1;
$$;

CREATE OR REPLACE FUNCTION public.ppob_is_admin()
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT coalesce(public.ppob_current_role() IN ('OWNER', 'ADMIN'), false);
$$;

CREATE OR REPLACE FUNCTION public.ppob_ensure_member()
RETURNS public.ppob_members
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid     uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_member  public.ppob_members%ROWTYPE;
    v_role    text;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'PPOB_UNAUTHORIZED' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_member FROM public.ppob_members WHERE user_id = v_uid;
    IF FOUND THEN
        RETURN v_member;
    END IF;

    SELECT * INTO v_profile FROM public.profiles WHERE id = v_uid;
    IF NOT FOUND OR v_profile.active IS DISTINCT FROM true THEN
        RAISE EXCEPTION 'PPOB_PROFILE_INACTIVE' USING ERRCODE = '42501';
    END IF;

    v_role := CASE
        WHEN v_profile.role = 'ADMIN' THEN 'OWNER'
        WHEN v_profile.role = 'SUPERVISOR' THEN 'ADMIN'
        ELSE 'MITRA'
    END;

    INSERT INTO public.ppob_members (user_id, role)
    VALUES (v_uid, v_role)
    ON CONFLICT (user_id) DO NOTHING;

    INSERT INTO public.ppob_wallets (user_id)
    VALUES (v_uid)
    ON CONFLICT (user_id) DO NOTHING;

    SELECT * INTO v_member FROM public.ppob_members WHERE user_id = v_uid;
    RETURN v_member;
END;
$$;

-- ---------------------------------------------------------------------------
-- 3. RPC CLIENT (MITRA / ADMIN)
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_home()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid      uuid := auth.uid();
    v_member   public.ppob_members%ROWTYPE;
    v_wallet   public.ppob_wallets%ROWTYPE;
    v_settings public.ppob_settings%ROWTYPE;
    v_recent   jsonb;
    v_today    jsonb;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'PPOB_UNAUTHORIZED' USING ERRCODE = '42501';
    END IF;

    v_member := public.ppob_ensure_member();
    SELECT * INTO v_wallet FROM public.ppob_wallets WHERE user_id = v_uid;
    SELECT * INTO v_settings FROM public.ppob_settings WHERE id = 1;

    SELECT coalesce(jsonb_agg(row_to_json(t)::jsonb ORDER BY t.created_at DESC), '[]'::jsonb)
    INTO v_recent
    FROM (
        SELECT id, ref_id, idpel, customer_name, period, tariff, power,
               bill_amount, penalty, provider_admin, provider_cost,
               admin_fee, total_customer, status, serial, created_at
        FROM public.ppob_transactions
        WHERE user_id = v_uid
        ORDER BY created_at DESC
        LIMIT 5
    ) t;

    SELECT jsonb_build_object(
        'count', count(*),
        'volume', coalesce(sum(total_customer), 0),
        'margin', coalesce(sum(admin_fee), 0)
    )
    INTO v_today
    FROM public.ppob_transactions
    WHERE user_id = v_uid
      AND status = 'SUCCESS'
      AND (paid_at AT TIME ZONE 'Asia/Jakarta')::date =
          (now() AT TIME ZONE 'Asia/Jakarta')::date;

    RETURN jsonb_build_object(
        'enabled', coalesce(v_settings.enabled, false),
        'pay_enabled', coalesce(v_settings.pay_enabled, false),
        'member', jsonb_build_object(
            'role', v_member.role,
            'active', v_member.active,
            'admin_fee_default', v_member.admin_fee_default,
            'admin_fee_min', v_member.admin_fee_min,
            'admin_fee_max', v_member.admin_fee_max,
            'can_edit_fee', v_member.can_edit_fee
        ),
        'wallet', jsonb_build_object('balance', coalesce(v_wallet.balance, 0)),
        'today', coalesce(v_today, '{}'::jsonb),
        'recent', v_recent
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.ppob_history(
    p_limit integer DEFAULT 20,
    p_offset integer DEFAULT 0,
    p_status text DEFAULT NULL,
    p_query text DEFAULT NULL
)
RETURNS SETOF public.ppob_transactions
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT t.*
    FROM public.ppob_transactions t
    WHERE (public.ppob_is_admin() OR t.user_id = auth.uid())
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
$$;

CREATE OR REPLACE FUNCTION public.ppob_transaction_detail(p_ref_id text)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_tx     public.ppob_transactions%ROWTYPE;
    v_events jsonb;
BEGIN
    SELECT * INTO v_tx
    FROM public.ppob_transactions
    WHERE ref_id = btrim(p_ref_id)
    LIMIT 1;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF NOT public.ppob_is_admin() AND v_tx.user_id IS DISTINCT FROM auth.uid() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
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
$$;

CREATE OR REPLACE FUNCTION public.ppob_request_topup(
    p_amount bigint,
    p_method text DEFAULT 'TRANSFER',
    p_proof_path text DEFAULT NULL
)
RETURNS public.ppob_topups
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid      uuid := auth.uid();
    v_member   public.ppob_members%ROWTYPE;
    v_settings public.ppob_settings%ROWTYPE;
    v_topup    public.ppob_topups%ROWTYPE;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'PPOB_UNAUTHORIZED' USING ERRCODE = '42501';
    END IF;

    v_member := public.ppob_ensure_member();
    SELECT * INTO v_settings FROM public.ppob_settings WHERE id = 1;
    IF NOT coalesce(v_settings.enabled, false) THEN
        RAISE EXCEPTION 'PPOB_DISABLED' USING ERRCODE = '42501';
    END IF;
    IF v_member.active IS NOT TRUE THEN
        RAISE EXCEPTION 'PPOB_MEMBER_INACTIVE' USING ERRCODE = '42501';
    END IF;
    IF p_amount IS NULL OR p_amount < 10000 OR p_amount > 50000000 THEN
        RAISE EXCEPTION 'PPOB_INVALID_AMOUNT' USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.ppob_topups (user_id, amount, method, proof_path)
    VALUES (v_uid, p_amount, upper(btrim(coalesce(p_method, 'TRANSFER'))), nullif(btrim(coalesce(p_proof_path, '')), ''))
    RETURNING * INTO v_topup;

    RETURN v_topup;
END;
$$;

CREATE OR REPLACE FUNCTION public.ppob_my_topups(p_limit integer DEFAULT 20)
RETURNS SETOF public.ppob_topups
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT t.*
    FROM public.ppob_topups t
    WHERE t.user_id = auth.uid()
    ORDER BY t.created_at DESC
    LIMIT greatest(1, least(coalesce(p_limit, 20), 100));
$$;

CREATE OR REPLACE FUNCTION public.ppob_set_my_admin_fee(p_fee bigint)
RETURNS public.ppob_members
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid    uuid := auth.uid();
    v_member public.ppob_members%ROWTYPE;
    v_before jsonb;
BEGIN
    v_member := public.ppob_ensure_member();
    IF v_member.can_edit_fee IS NOT TRUE THEN
        RAISE EXCEPTION 'PPOB_FEE_EDIT_DISABLED' USING ERRCODE = '42501';
    END IF;
    IF p_fee IS NULL OR p_fee < v_member.admin_fee_min OR p_fee > v_member.admin_fee_max THEN
        RAISE EXCEPTION 'PPOB_FEE_OUT_OF_RANGE' USING ERRCODE = '22023';
    END IF;

    v_before := jsonb_build_object(
        'admin_fee_default', v_member.admin_fee_default,
        'admin_fee_min', v_member.admin_fee_min,
        'admin_fee_max', v_member.admin_fee_max
    );

    UPDATE public.ppob_members
    SET admin_fee_default = p_fee, updated_at = now()
    WHERE user_id = v_uid
    RETURNING * INTO v_member;

    INSERT INTO public.ppob_audit (actor, action, entity, entity_id, before, after)
    VALUES (
        v_uid, 'SET_ADMIN_FEE', 'ppob_members', v_uid::text, v_before,
        jsonb_build_object(
            'admin_fee_default', v_member.admin_fee_default,
            'admin_fee_min', v_member.admin_fee_min,
            'admin_fee_max', v_member.admin_fee_max
        )
    );

    RETURN v_member;
END;
$$;

-- ---------------------------------------------------------------------------
-- 4. RPC ADMIN PPOB
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ppob_admin_home()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_settings public.ppob_settings%ROWTYPE;
    v_result   jsonb;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_settings FROM public.ppob_settings WHERE id = 1;

    SELECT jsonb_build_object(
        'enabled', coalesce(v_settings.enabled, false),
        'pay_enabled', coalesce(v_settings.pay_enabled, false),
        'members', (SELECT count(*) FROM public.ppob_members WHERE active),
        'total_balance', (SELECT coalesce(sum(balance), 0) FROM public.ppob_wallets),
        'pending_topups', (SELECT count(*) FROM public.ppob_topups WHERE status = 'PENDING'),
        'pending_topup_amount', (SELECT coalesce(sum(amount), 0) FROM public.ppob_topups WHERE status = 'PENDING'),
        'unresolved', (SELECT count(*) FROM public.ppob_transactions WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN')),
        'today', (
            SELECT jsonb_build_object(
                'count', count(*),
                'volume', coalesce(sum(total_customer), 0),
                'margin', coalesce(sum(admin_fee), 0)
            )
            FROM public.ppob_transactions
            WHERE status = 'SUCCESS'
              AND (paid_at AT TIME ZONE 'Asia/Jakarta')::date =
                  (now() AT TIME ZONE 'Asia/Jakarta')::date
        )
    ) INTO v_result;

    RETURN v_result;
END;
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_list_members()
RETURNS TABLE (
    user_id uuid,
    full_name text,
    email text,
    username text,
    role text,
    active boolean,
    balance bigint,
    admin_fee_default bigint,
    admin_fee_min bigint,
    admin_fee_max bigint,
    can_edit_fee boolean,
    created_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
    RETURN QUERY
    SELECT m.user_id, p.full_name, p.email, p.username, m.role, m.active,
           coalesce(w.balance, 0), m.admin_fee_default, m.admin_fee_min,
           m.admin_fee_max, m.can_edit_fee, m.created_at
    FROM public.ppob_members m
    JOIN public.profiles p ON p.id = m.user_id
    LEFT JOIN public.ppob_wallets w ON w.user_id = m.user_id
    ORDER BY p.full_name;
END;
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_list_topups(p_status text DEFAULT 'PENDING')
RETURNS TABLE (
    id uuid,
    user_id uuid,
    full_name text,
    username text,
    amount bigint,
    method text,
    proof_path text,
    status text,
    note text,
    created_at timestamptz,
    reviewed_at timestamptz,
    balance bigint
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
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
    ORDER BY t.created_at DESC
    LIMIT 100;
END;
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_review_topup(
    p_topup_id uuid,
    p_approve boolean,
    p_note text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_actor  uuid := auth.uid();
    v_topup  public.ppob_topups%ROWTYPE;
    v_wallet public.ppob_wallets%ROWTYPE;
    v_before jsonb;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
        RAISE EXCEPTION 'PPOB_FORBIDDEN' USING ERRCODE = '42501';
    END IF;

    SELECT * INTO v_topup FROM public.ppob_topups WHERE id = p_topup_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TOPUP_NOT_FOUND' USING ERRCODE = 'P0002';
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
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_adjust_balance(
    p_user_id uuid,
    p_delta bigint,
    p_note text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_actor  uuid := auth.uid();
    v_wallet public.ppob_wallets%ROWTYPE;
    v_ref    uuid := gen_random_uuid();
    v_role   text;
BEGIN
    PERFORM public.ppob_ensure_member();
    v_role := public.ppob_current_role();
    IF v_role NOT IN ('OWNER', 'ADMIN') THEN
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
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_set_member(
    p_user_id uuid,
    p_role text,
    p_active boolean,
    p_fee_min bigint,
    p_fee_max bigint,
    p_fee_default bigint,
    p_can_edit boolean
)
RETURNS public.ppob_members
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_actor  uuid := auth.uid();
    v_member public.ppob_members%ROWTYPE;
    v_before jsonb;
    v_role   text := upper(btrim(coalesce(p_role, 'MITRA')));
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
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
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_set_flags(
    p_enabled boolean,
    p_pay_enabled boolean
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_actor  uuid := auth.uid();
    v_before jsonb;
    v_after  jsonb;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF public.ppob_current_role() <> 'OWNER' THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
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
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_resolve_transaction(
    p_ref_id text,
    p_status text,
    p_note text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_actor  uuid := auth.uid();
    v_tx     public.ppob_transactions%ROWTYPE;
    v_wallet public.ppob_wallets%ROWTYPE;
    v_status text := upper(btrim(coalesce(p_status, '')));
BEGIN
    PERFORM public.ppob_ensure_member();
    IF NOT public.ppob_is_admin() THEN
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
$$;

-- ---------------------------------------------------------------------------
-- 5. RPC SERVICE (hanya dipanggil edge function dengan service_role)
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

    UPDATE public.ppob_wallets
    SET balance = balance - p_provider_cost, updated_at = now()
    WHERE user_id = p_user_id
    RETURNING * INTO v_wallet;

    INSERT INTO public.ppob_transactions (
        user_id, ref_id, inquiry_ref, idpel, customer_name, period, tariff, power,
        bill_amount, penalty, provider_admin, provider_cost, admin_fee,
        total_customer, wallet_debit, status, provider, inquiry
    ) VALUES (
        p_user_id, btrim(p_ref_id),
        nullif(btrim(coalesce(p_inquiry ->> 'iak_ref_id', '')), ''),
        btrim(p_idpel),
        nullif(btrim(coalesce(p_customer_name, '')), ''),
        nullif(btrim(coalesce(p_period, '')), ''),
        nullif(btrim(coalesce(p_tariff, '')), ''),
        nullif(btrim(coalesce(p_power, '')), ''),
        p_bill_amount, p_penalty, p_provider_admin, p_provider_cost, p_admin_fee,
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

CREATE OR REPLACE FUNCTION public.ppob_mark_processing(p_ref_id text)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_tx public.ppob_transactions%ROWTYPE;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(btrim(p_ref_id), 0));
    SELECT * INTO v_tx FROM public.ppob_transactions WHERE ref_id = btrim(p_ref_id) FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'PPOB_TRANSACTION_NOT_FOUND' USING ERRCODE = 'P0002';
    END IF;
    IF v_tx.status = 'PENDING' THEN
        UPDATE public.ppob_transactions
        SET status = 'PROCESSING', updated_at = now()
        WHERE id = v_tx.id;
        INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
        VALUES (v_tx.id, 'PROCESSING', 'Dikirim ke provider IAK');
    END IF;
END;
$$;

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

    INSERT INTO public.ppob_transaction_events (transaction_id, status, message)
    VALUES (v_tx.id, v_status, nullif(btrim(coalesce(p_message, '')), ''));

    RETURN jsonb_build_object('status', v_tx.status, 'transaction', row_to_json(v_tx)::jsonb);
END;
$$;

-- ---------------------------------------------------------------------------
-- 6. RLS
-- ---------------------------------------------------------------------------

ALTER TABLE public.ppob_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ppob_wallets ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ppob_wallet_ledger ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ppob_topups ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ppob_transactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ppob_transaction_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ppob_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ppob_audit ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS ppob_members_select ON public.ppob_members;
CREATE POLICY ppob_members_select ON public.ppob_members
    FOR SELECT TO authenticated
    USING (user_id = auth.uid() OR public.ppob_is_admin());

DROP POLICY IF EXISTS ppob_wallets_select ON public.ppob_wallets;
CREATE POLICY ppob_wallets_select ON public.ppob_wallets
    FOR SELECT TO authenticated
    USING (user_id = auth.uid() OR public.ppob_is_admin());

DROP POLICY IF EXISTS ppob_wallet_ledger_select ON public.ppob_wallet_ledger;
CREATE POLICY ppob_wallet_ledger_select ON public.ppob_wallet_ledger
    FOR SELECT TO authenticated
    USING (user_id = auth.uid() OR public.ppob_is_admin());

DROP POLICY IF EXISTS ppob_topups_select ON public.ppob_topups;
CREATE POLICY ppob_topups_select ON public.ppob_topups
    FOR SELECT TO authenticated
    USING (user_id = auth.uid() OR public.ppob_is_admin());

DROP POLICY IF EXISTS ppob_transactions_select ON public.ppob_transactions;
CREATE POLICY ppob_transactions_select ON public.ppob_transactions
    FOR SELECT TO authenticated
    USING (user_id = auth.uid() OR public.ppob_is_admin());

DROP POLICY IF EXISTS ppob_transaction_events_select ON public.ppob_transaction_events;
CREATE POLICY ppob_transaction_events_select ON public.ppob_transaction_events
    FOR SELECT TO authenticated
    USING (EXISTS (
        SELECT 1 FROM public.ppob_transactions t
        WHERE t.id = transaction_id
          AND (t.user_id = auth.uid() OR public.ppob_is_admin())
    ));

DROP POLICY IF EXISTS ppob_settings_select ON public.ppob_settings;
CREATE POLICY ppob_settings_select ON public.ppob_settings
    FOR SELECT TO authenticated
    USING (true);

DROP POLICY IF EXISTS ppob_audit_select ON public.ppob_audit;
CREATE POLICY ppob_audit_select ON public.ppob_audit
    FOR SELECT TO authenticated
    USING (public.ppob_is_admin());

-- ---------------------------------------------------------------------------
-- 7. GRANT
-- ---------------------------------------------------------------------------

REVOKE ALL ON public.ppob_members, public.ppob_wallets, public.ppob_wallet_ledger,
    public.ppob_topups, public.ppob_transactions, public.ppob_transaction_events,
    public.ppob_settings, public.ppob_audit FROM PUBLIC, anon;

GRANT SELECT ON public.ppob_members, public.ppob_wallets, public.ppob_wallet_ledger,
    public.ppob_topups, public.ppob_transactions, public.ppob_transaction_events,
    public.ppob_settings TO authenticated;

GRANT SELECT ON public.ppob_audit TO authenticated;

REVOKE ALL ON FUNCTION public.ppob_current_role() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_is_admin() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_ensure_member() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_home() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_history(integer, integer, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_transaction_detail(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_request_topup(bigint, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_my_topups(integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_set_my_admin_fee(bigint) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_home() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_list_members() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_list_topups(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_review_topup(uuid, boolean, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_adjust_balance(uuid, bigint, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_set_member(uuid, text, boolean, bigint, bigint, bigint, boolean) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_set_flags(boolean, boolean) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_resolve_transaction(text, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.ppob_mark_processing(text) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.ppob_finish_payment(text, text, text, text, text, text) FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.ppob_current_role() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_is_admin() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_ensure_member() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_home() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_history(integer, integer, text, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_transaction_detail(text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_request_topup(bigint, text, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_my_topups(integer) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_set_my_admin_fee(bigint) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_home() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_list_members() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_list_topups(text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_review_topup(uuid, boolean, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_adjust_balance(uuid, bigint, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_set_member(uuid, text, boolean, bigint, bigint, bigint, boolean) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_set_flags(boolean, boolean) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_resolve_transaction(text, text, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_begin_payment(uuid, uuid, text, text, text, text, text, text, bigint, bigint, bigint, bigint, bigint, jsonb) TO service_role;
GRANT EXECUTE ON FUNCTION public.ppob_mark_processing(text) TO service_role;
GRANT EXECUTE ON FUNCTION public.ppob_finish_payment(text, text, text, text, text, text) TO service_role;

-- ---------------------------------------------------------------------------
-- 8. SETTINGS AWAL (fitur MATI sampai diuji)
-- ---------------------------------------------------------------------------

INSERT INTO public.ppob_settings (
    id, enabled, pay_enabled, company_name, receipt_footer,
    bank_accounts, default_fee, default_fee_min, default_fee_max
) VALUES (
    1, false, false, 'BMAX PPOB',
    'Terima kasih telah menggunakan BMAX PPOB.',
    '[]'::jsonb, 3000, 0, 10000
)
ON CONFLICT (id) DO NOTHING;

-- Provision awal seluruh profil aktif agar admin bisa melihat/mengisi saldo
-- semua user tanpa harus menunggu user membuka PPOB. Aditif: hanya menulis
-- tabel ppob_*; profiles tidak diubah.
INSERT INTO public.ppob_members (user_id, role)
SELECT p.id,
       CASE
           WHEN p.role = 'ADMIN' THEN 'OWNER'
           WHEN p.role = 'SUPERVISOR' THEN 'ADMIN'
           ELSE 'MITRA'
       END
FROM public.profiles p
WHERE p.active IS TRUE
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO public.ppob_wallets (user_id)
SELECT m.user_id FROM public.ppob_members m
ON CONFLICT (user_id) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 9. STORAGE BUKTI TOP UP (bucket privat)
-- ---------------------------------------------------------------------------

INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
VALUES (
    'ppob-proofs', 'ppob-proofs', false, 262144,
    ARRAY['image/jpeg', 'image/png', 'image/webp']
)
ON CONFLICT (id) DO NOTHING;

DROP POLICY IF EXISTS ppob_proof_upload_own ON storage.objects;
CREATE POLICY ppob_proof_upload_own ON storage.objects
    FOR INSERT TO authenticated
    WITH CHECK (
        bucket_id = 'ppob-proofs'
        AND (storage.foldername(name))[1] = auth.uid()::text
    );

DROP POLICY IF EXISTS ppob_proof_read_own_or_admin ON storage.objects;
CREATE POLICY ppob_proof_read_own_or_admin ON storage.objects
    FOR SELECT TO authenticated
    USING (
        bucket_id = 'ppob-proofs'
        AND (
            (storage.foldername(name))[1] = auth.uid()::text
            OR public.ppob_is_admin()
        )
    );

NOTIFY pgrst, 'reload schema';

COMMIT;
