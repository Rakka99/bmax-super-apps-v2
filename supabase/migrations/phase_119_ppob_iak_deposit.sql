-- ============================================================================
-- PHASE 119 - DEPOSIT IAK RESMI (PENCATATAN + VERIFIKASI)
-- ----------------------------------------------------------------------------
-- Berdasarkan dokumentasi resmi IAK:
--   * Top up deposit TIDAK tersedia lewat API; deposit dilakukan di halaman
--     resmi iak.id (QRIS / transfer bank). Aplikasi TIDAK membuat kode deposit
--     atau QRIS sendiri; tujuannya agar dana pasti masuk ke deposit IAK.
--   * Aturan nominal default IAK: min Rp 100.000, kelipatan Rp 100.000,
--     maks Rp 1.000.000 (bisa berbeda bila akun diberi izin free nominal).
--   * Yang tersedia via API: Check Balance (md5(username+api_key+'bl')).
--
-- Tabel ini mencatat deposit yang dibuat admin di halaman resmi IAK, lalu
-- diverifikasi Owner setelah saldo IAK (Check Balance) naik. Deposit IAK adalah
-- aset Owner yang menjadi backing saldo mitra di aplikasi.
--
-- Aditif. Tidak mengubah tabel/fungsi domain penagihan/monitoring.
-- ============================================================================

BEGIN;

ALTER TABLE public.ppob_settings
    ADD COLUMN IF NOT EXISTS iak_free_nominal boolean NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS public.ppob_iak_deposits (
    id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    deposit_code       text NOT NULL,
    method             text NOT NULL DEFAULT 'QRIS'
                       CHECK (method IN ('QRIS', 'TRANSFER')),
    nominal            bigint NOT NULL CHECK (nominal >= 100000),
    fee                bigint NOT NULL DEFAULT 0 CHECK (fee >= 0),
    total_transfer     bigint NOT NULL CHECK (total_transfer = nominal + fee),
    status             text NOT NULL DEFAULT 'PENDING'
                       CHECK (status IN ('PENDING', 'VERIFIED', 'REJECTED')),
    iak_balance_before bigint,
    iak_balance_after  bigint,
    note               text,
    created_by         uuid,
    verified_by        uuid,
    verified_at        timestamptz,
    created_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ppob_iak_deposits_code_key UNIQUE (deposit_code)
);

CREATE INDEX IF NOT EXISTS ppob_iak_deposits_status_idx
    ON public.ppob_iak_deposits (status, created_at DESC);

ALTER TABLE public.ppob_iak_deposits ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS ppob_iak_deposits_select ON public.ppob_iak_deposits;
CREATE POLICY ppob_iak_deposits_select ON public.ppob_iak_deposits
    FOR SELECT TO authenticated
    USING (public.ppob_is_admin());

REVOKE ALL ON public.ppob_iak_deposits FROM PUBLIC, anon;
GRANT SELECT ON public.ppob_iak_deposits TO authenticated;

CREATE OR REPLACE FUNCTION public.ppob_admin_iak_deposits()
RETURNS SETOF public.ppob_iak_deposits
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
    SELECT d.*
    FROM public.ppob_iak_deposits d
    ORDER BY d.created_at DESC
    LIMIT 100;
END;
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_record_iak_deposit(
    p_deposit_code text,
    p_nominal bigint,
    p_fee bigint DEFAULT 0,
    p_method text DEFAULT 'QRIS',
    p_note text DEFAULT NULL
)
RETURNS public.ppob_iak_deposits
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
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
$$;

CREATE OR REPLACE FUNCTION public.ppob_admin_verify_iak_deposit(
    p_id uuid,
    p_approve boolean,
    p_iak_balance bigint DEFAULT NULL,
    p_note text DEFAULT NULL
)
RETURNS public.ppob_iak_deposits
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_before jsonb;
    v_row   public.ppob_iak_deposits%ROWTYPE;
BEGIN
    PERFORM public.ppob_ensure_member();
    IF public.ppob_current_role() <> 'OWNER' THEN
        RAISE EXCEPTION 'PPOB_OWNER_ONLY' USING ERRCODE = '42501';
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
$$;

REVOKE ALL ON FUNCTION public.ppob_admin_iak_deposits() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_record_iak_deposit(text, bigint, bigint, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.ppob_admin_verify_iak_deposit(uuid, boolean, bigint, text) FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.ppob_admin_iak_deposits() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_record_iak_deposit(text, bigint, bigint, text, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.ppob_admin_verify_iak_deposit(uuid, boolean, bigint, text) TO authenticated, service_role;

NOTIFY pgrst, 'reload schema';

COMMIT;
