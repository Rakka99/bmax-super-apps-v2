-- ============================================================================================
-- PHASE 65 — VALIDASI IDPEL + PERIODE PITUCODE (GERBANG WAJIB SEBELUM UPDATE BILLINGS)
-- --------------------------------------------------------------------------------------------
-- Tujuan: menegakkan aturan "IDPEL menentukan milik siapa, periode menentukan untuk tagihan
--   kapan, status validasi menentukan boleh/tidak data provider dipakai" DI SISI DATABASE,
--   bukan hanya di worker. Worker (edge function pitu-pln-inquiry) memvalidasi lebih dulu,
--   lalu memanggil satu RPC. RPC + TRIGGER di bawah ini adalah garis pertahanan terakhir:
--   tidak ada jalur mana pun yang bisa menulis data provider tanpa baris audit yang VALID.
--
-- Isi:
--   1. Helper murni   : bmax_idpel_key, bmax_period_in, bmax_validation_usable
--   2. Kolom audit    : pitu_inquiry_audit.stand_meter, provider_period_text (+ index)
--   3. Kolom billing  : billings.stand_meter (§14 — Stand Meter per IDPEL + periode)
--   4. RPC tulis audit + update billing terkunci: bmax_record_pitu_inquiry(...)
--   5. RPC reconciliation nominal (AMOUNT_MISMATCH §16–§17): bmax_record_pitu_amount_mismatch(...)
--   6. TRIGGER penjaga  : tolak update billings ber-source 'PITUCODE' tanpa audit VALID
--   7. View bantu      : bmax_latest_valid_audit (fallback §21)
--
-- SIFAT MIGRASI:
--   * NON-DESTRUKTIF & IDEMPOTEN: hanya CREATE ... IF NOT EXISTS / CREATE OR REPLACE /
--     ADD COLUMN IF NOT EXISTS. Tidak ada DROP data, tidak ada penghapusan baris.
--   * TIDAK menyentuh data lama: baris yang sudah ada dibiarkan apa adanya.
--   * SECURITY DEFINER hanya pada RPC yang memeriksa auth.uid() + peran + scope biller.
-- ============================================================================================

-- ============================================================================================
-- 1. HELPER MURNI
-- ============================================================================================

-- Normalisasi IDPEL: trim + buang SELURUH whitespace. Digit TIDAK diubah (§2) — jadi IDPEL
-- dengan karakter asing tetap TIDAK cocok (fail-closed), bukan "dibersihkan" jadi IDPEL lain.
CREATE OR REPLACE FUNCTION public.bmax_idpel_key(p_value text)
RETURNS text
LANGUAGE sql
IMMUTABLE
SET search_path = public
AS $$
    SELECT regexp_replace(btrim(coalesce(p_value, '')), '\s+', '', 'g');
$$;

-- True bila periode target tercakup dalam daftar periode provider (§9–§11). Perbandingan
-- persis pada periode individual hasil normalisasi (bukan LIKE/prefix).
CREATE OR REPLACE FUNCTION public.bmax_period_in(p_months text[], p_target text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path = public
AS $$
    SELECT coalesce(p_target, '') <> ''
       AND coalesce(p_target, '') = ANY (coalesce(p_months, ARRAY[]::text[]));
$$;

-- Allowlist status audit yang berarti "validasi IDPEL + periode LULUS" (§20, §26).
-- PAID / PAID_NO_AMOUNT adalah kontrak produksi yang sudah berjalan (bukti feed Realtime
-- `pitu_inquiry_audit`) dan hanya bisa lahir dari inquiry yang lolos validasi.
-- Semua status REJECT §19 TIDAK pernah lolos fungsi ini.
CREATE OR REPLACE FUNCTION public.bmax_validation_usable(p_status text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path = public
AS $$
    SELECT upper(coalesce(p_status, '')) IN ('VALID', 'PAID', 'PAID_NO_AMOUNT');
$$;

COMMENT ON FUNCTION public.bmax_idpel_key(text) IS
    'Normalisasi IDPEL (trim + hapus whitespace) untuk pencocokan EXACT — §2/§3.';

-- ============================================================================================
-- 2. TABEL AUDIT INQUIRY + KOLOM TAMBAHAN (idempotent, aman untuk DB yang sudah punya tabel)
-- ============================================================================================

CREATE TABLE IF NOT EXISTS public.pitu_inquiry_audit (
    id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    idpel                text,
    period               text,
    provider_status      text,
    provider_http_status integer,
    provider_rescode     text,
    provider_amount      numeric,
    provider_admin       numeric,
    provider_penalty     numeric,
    provider_total       numeric,
    validation_status    text,
    stand_meter          text,
    provider_period_text text,
    last_queried_at      timestamptz,
    created_at           timestamptz DEFAULT now()
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'pitu_inquiry_audit' AND column_name = 'stand_meter'
    ) THEN
        ALTER TABLE public.pitu_inquiry_audit ADD COLUMN stand_meter text;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'pitu_inquiry_audit' AND column_name = 'provider_period_text'
    ) THEN
        ALTER TABLE public.pitu_inquiry_audit ADD COLUMN provider_period_text text;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_pitu_audit_idpel_period
    ON public.pitu_inquiry_audit (public.bmax_idpel_key(idpel), period);
CREATE INDEX IF NOT EXISTS idx_pitu_audit_queried_at
    ON public.pitu_inquiry_audit (last_queried_at DESC);
CREATE INDEX IF NOT EXISTS idx_pitu_audit_validation_status
    ON public.pitu_inquiry_audit (validation_status);

COMMENT ON COLUMN public.pitu_inquiry_audit.period IS
    'Periode billing TARGET Bmax (YYYYMM) — bukan label mentah provider (§7/§8).';
COMMENT ON COLUMN public.pitu_inquiry_audit.provider_period_text IS
    'Label periode mentah provider, mis. "SEP 2026 - OKT 2026 (2 Bulan)" — untuk audit saja.';
COMMENT ON COLUMN public.pitu_inquiry_audit.validation_status IS
    'VALID/PAID/PAID_NO_AMOUNT = lolos validasi IDPEL+periode; status REJECT §19 = audit saja.';

-- ============================================================================================
-- 3. KOLOM STAND METER DI BILLINGS (§14)
-- ============================================================================================

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'billings' AND column_name = 'stand_meter'
    ) THEN
        ALTER TABLE public.billings ADD COLUMN stand_meter text;
    END IF;
END
$$;

COMMENT ON COLUMN public.billings.stand_meter IS
    'Stand Meter untuk (IDPEL, periode) baris ini — hanya diisi dari inquiry VALID (§14).';

-- ============================================================================================
-- 4. RECONCILIATION NOMINAL (§16–§17) — tabel terpisah, tidak menyentuh billings
-- ============================================================================================

CREATE TABLE IF NOT EXISTS public.pitu_amount_reconciliation (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    billing_id       text,
    customer_id      text,
    idpel            text,
    target_period    text,
    bmax_amount      numeric,
    provider_amount  numeric,
    difference       numeric,
    provider_rescode text,
    queried_at       timestamptz,
    status           text NOT NULL DEFAULT 'PENDING',
    notes            text,
    created_by       uuid,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pitu_amount_reconciliation_status_chk CHECK (status IN ('PENDING', 'REVIEWED', 'CLOSED'))
);

CREATE INDEX IF NOT EXISTS idx_pitu_amount_recon_period
    ON public.pitu_amount_reconciliation (target_period, status);
CREATE INDEX IF NOT EXISTS idx_pitu_amount_recon_idpel
    ON public.pitu_amount_reconciliation (public.bmax_idpel_key(idpel), target_period);

COMMENT ON TABLE public.pitu_amount_reconciliation IS
    'Antrian selisih nominal provider vs billings.amount (§16/§17). Nominal Bmax TIDAK PERNAH '
    'ditimpa otomatis dari jalur inquiry — perubahan hanya lewat reconciliation yang ditinjau.';

-- ============================================================================================
-- 5a. RPC: PENCARIAN CUSTOMER EXACT IDPEL (dengan scope peran)
-- --------------------------------------------------------------------------------------------
-- Dipakai worker SEBELUM update (§4/§24 langkah 4–5). Pencocokan memakai normalisasi yang
-- sama dengan pembanding di atas (trim + hapus whitespace) — bukan LIKE/prefix.
-- SECURITY DEFINER + pemeriksaan peran/scope eksplisit: baris di luar wewenang TIDAK dikirim.
-- ============================================================================================

CREATE OR REPLACE FUNCTION public.bmax_find_customer_by_idpel(p_idpel text)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid       uuid := auth.uid();
    v_role      text;
    v_biller_id text;
    v_ulp_id    text;
    v_key       text := public.bmax_idpel_key(p_idpel);
    v_customer  jsonb;
BEGIN
    IF v_key = '' THEN
        RETURN NULL;
    END IF;

    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    SELECT upper(coalesce(p.role::text, '')), p.biller_id::text, p.ulp_id::text
      INTO v_role, v_biller_id, v_ulp_id
      FROM public.profiles p
     WHERE p.id = v_uid
       AND coalesce(p.active, true) = true
     LIMIT 1;

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'SUPERVISOR', 'BILLER', 'SUPER_ADMIN') THEN
        RAISE EXCEPTION 'FORBIDDEN';
    END IF;

    SELECT to_jsonb(c) INTO v_customer
      FROM public.customers c
     WHERE public.bmax_idpel_key(c.id_pelanggan) = v_key
       AND (
            v_role IN ('ADMIN', 'SUPER_ADMIN')
         OR (v_role = 'SUPERVISOR' AND c.ulp_id::text = v_ulp_id)
         OR (v_role = 'BILLER' AND c.biller_id::text = v_biller_id)
       )
     ORDER BY c.id
     LIMIT 1;

    RETURN v_customer;
END;
$$;

REVOKE ALL ON FUNCTION public.bmax_find_customer_by_idpel(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.bmax_find_customer_by_idpel(text) TO authenticated;

-- ============================================================================================
-- 5. RPC: CATAT AUDIT + (HANYA JIKA VALID) UPDATE BILLING YANG DIIZINKAN
-- ============================================================================================

CREATE OR REPLACE FUNCTION public.bmax_record_pitu_inquiry(
    p_idpel             text,
    p_period            text,
    p_audit             jsonb,
    p_provider_months   text[] DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid            uuid := auth.uid();
    v_role           text;
    v_biller_id      text;
    v_idpel_key      text := public.bmax_idpel_key(p_idpel);
    v_status         text := upper(coalesce(p_audit->>'validation_status', ''));
    v_customer       jsonb;
    v_billing        jsonb;
    v_audit_id       uuid;
    v_target_period  text := nullif(btrim(coalesce(p_period, '')), '');
    v_stand_meter    text := nullif(btrim(coalesce(p_audit->>'stand_meter', '')), '');
    -- Cast defensif: nilai kosong/null menjadi NULL, bukan error (§ semua kolom audit opsional).
    v_provider_paid  boolean := nullif(btrim(coalesce(p_audit->>'provider_paid', '')), '')::boolean;
    v_update_status  text;
    v_applied        jsonb := '{}'::jsonb;
    v_usable         boolean := public.bmax_validation_usable(v_status);
    v_billing_id     text;
BEGIN
    -- 5.1 Auth + peran + scope (§ sama dengan pola phase_16/22/23/33).
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    SELECT upper(coalesce(p.role::text, '')), p.biller_id::text
      INTO v_role, v_biller_id
      FROM public.profiles p
     WHERE p.id = v_uid
       AND coalesce(p.active, true) = true
     LIMIT 1;

    IF v_role IS NULL OR v_role = '' THEN
        RAISE EXCEPTION 'FORBIDDEN';
    END IF;
    IF v_role NOT IN ('ADMIN', 'SUPERVISOR', 'BILLER', 'SUPER_ADMIN') THEN
        RAISE EXCEPTION 'FORBIDDEN';
    END IF;

    -- 5.2 Periode wajib YYYYMM (§7) — alat ini tidak pernah menebak periode.
    IF v_target_period IS NULL OR v_target_period !~ '^\d{6}$' THEN
        RAISE EXCEPTION 'INVALID_PERIOD_FORMAT';
    END IF;
    IF v_idpel_key = '' THEN
        RAISE EXCEPTION 'INVALID_IDPEL';
    END IF;

    -- 5.3 Scope biller: biller hanya boleh IDPEL miliknya (tanpa IDPEL = tidak boleh menebak).
    IF v_role = 'BILLER' THEN
        IF v_biller_id IS NULL OR v_biller_id = '' THEN
            RAISE EXCEPTION 'FORBIDDEN_SCOPE';
        END IF;
        SELECT to_jsonb(c) INTO v_customer
          FROM public.customers c
         WHERE public.bmax_idpel_key(c.id_pelanggan) = v_idpel_key
           AND c.biller_id::text = v_biller_id
         LIMIT 1;
        IF v_customer IS NULL THEN
            RAISE EXCEPTION 'FORBIDDEN_SCOPE';
        END IF;
    END IF;

    -- 5.4 Tulis/segarkan baris audit untuk (IDPEL, periode target).
    SELECT a.id INTO v_audit_id
      FROM public.pitu_inquiry_audit a
     WHERE public.bmax_idpel_key(a.idpel) = v_idpel_key
       AND btrim(coalesce(a.period, '')) = v_target_period
     ORDER BY a.last_queried_at DESC NULLS LAST
     LIMIT 1;

    IF v_audit_id IS NULL THEN
        INSERT INTO public.pitu_inquiry_audit (
            idpel, period, provider_status, provider_http_status, provider_rescode,
            provider_amount, provider_admin, provider_penalty, provider_total,
            validation_status, stand_meter, provider_period_text, last_queried_at
        ) VALUES (
            v_idpel_key, v_target_period,
            nullif(btrim(coalesce(p_audit->>'provider_status', '')), ''),
            nullif(btrim(coalesce(p_audit->>'provider_http_status', '')), '')::integer,
            nullif(btrim(coalesce(p_audit->>'provider_rescode', '')), ''),
            nullif(btrim(coalesce(p_audit->>'provider_amount', '')), '')::numeric,
            nullif(btrim(coalesce(p_audit->>'provider_admin', '')), '')::numeric,
            nullif(btrim(coalesce(p_audit->>'provider_penalty', '')), '')::numeric,
            nullif(btrim(coalesce(p_audit->>'provider_total', '')), '')::numeric,
            v_status, v_stand_meter,
            nullif(btrim(coalesce(p_audit->>'provider_period_text', '')), ''),
            coalesce(nullif(btrim(coalesce(p_audit->>'last_queried_at', '')), '')::timestamptz, now())
        )
        RETURNING id INTO v_audit_id;
    ELSE
        UPDATE public.pitu_inquiry_audit
           SET provider_status      = nullif(btrim(coalesce(p_audit->>'provider_status', '')), ''),
               provider_http_status = nullif(btrim(coalesce(p_audit->>'provider_http_status', '')), '')::integer,
               provider_rescode     = nullif(btrim(coalesce(p_audit->>'provider_rescode', '')), ''),
               provider_amount      = nullif(btrim(coalesce(p_audit->>'provider_amount', '')), '')::numeric,
               provider_admin       = nullif(btrim(coalesce(p_audit->>'provider_admin', '')), '')::numeric,
               provider_penalty     = nullif(btrim(coalesce(p_audit->>'provider_penalty', '')), '')::numeric,
               provider_total       = nullif(btrim(coalesce(p_audit->>'provider_total', '')), '')::numeric,
               validation_status    = v_status,
               stand_meter          = v_stand_meter,
               provider_period_text = nullif(btrim(coalesce(p_audit->>'provider_period_text', '')), ''),
               last_queried_at      = coalesce(nullif(btrim(coalesce(p_audit->>'last_queried_at', '')), '')::timestamptz, now())
         WHERE id = v_audit_id;
    END IF;

    -- 5.5 Selisih nominal -> antrian reconciliation; TIDAK menyentuh billings (§16/§17).
    IF v_status = 'AMOUNT_MISMATCH' THEN
        SELECT to_jsonb(c), to_jsonb(b)
          INTO v_customer, v_billing
          FROM public.customers c
          JOIN public.billings b ON b.customer_id = c.id AND btrim(coalesce(b.period, '')) = v_target_period
         WHERE public.bmax_idpel_key(c.id_pelanggan) = v_idpel_key
         ORDER BY b.id
         LIMIT 1;

        INSERT INTO public.pitu_amount_reconciliation (
            billing_id, customer_id, idpel, target_period, bmax_amount, provider_amount,
            difference, provider_rescode, queried_at, notes, created_by
        ) VALUES (
            v_billing->>'id',
            v_customer->>'id',
            v_idpel_key,
            v_target_period,
            nullif(btrim(coalesce(v_billing->>'amount', '')), '')::numeric,
            nullif(btrim(coalesce(p_audit->>'provider_amount', '')), '')::numeric,
            CASE
                WHEN coalesce(v_billing->>'amount', '') = '' OR coalesce(p_audit->>'provider_amount', '') = '' THEN NULL
                ELSE nullif(btrim(coalesce(p_audit->>'provider_amount', '')), '')::numeric
                     - nullif(btrim(coalesce(v_billing->>'amount', '')), '')::numeric
            END,
            nullif(btrim(coalesce(p_audit->>'provider_rescode', '')), ''),
            coalesce(nullif(btrim(coalesce(p_audit->>'last_queried_at', '')), '')::timestamptz, now()),
            'Selisih nominal inquiry provider vs billings.amount — menunggu verifikasi manusia',
            v_uid
        );

        RETURN jsonb_build_object(
            'success', true, 'validation_status', v_status, 'audit_id', v_audit_id,
            'billing_update', '{}'::jsonb, 'reconciliation', 'QUEUED'
        );
    END IF;

    -- 5.6 Status REJECT lain: audit saja, tidak menyentuh billing (§26).
    IF NOT v_usable THEN
        RETURN jsonb_build_object(
            'success', true, 'validation_status', v_status, 'audit_id', v_audit_id,
            'billing_update', '{}'::jsonb, 'reconciliation', 'NONE'
        );
    END IF;

    -- 5.7 VALID: cari customer EXACT + billing periode target (§3, §6, §24 langkah 5–10).
    IF v_customer IS NULL THEN
        SELECT to_jsonb(c) INTO v_customer
          FROM public.customers c
         WHERE public.bmax_idpel_key(c.id_pelanggan) = v_idpel_key
         LIMIT 1;
    END IF;

    IF v_customer IS NULL THEN
        RETURN jsonb_build_object(
            'success', true, 'validation_status', v_status, 'audit_id', v_audit_id,
            'billing_update', '{}'::jsonb, 'reason', 'CUSTOMER_NOT_FOUND'
        );
    END IF;

    SELECT to_jsonb(b), b.id::text INTO v_billing, v_billing_id
      FROM public.billings b
     WHERE b.customer_id::text = (v_customer->>'id')
       AND btrim(coalesce(b.period, '')) = v_target_period
     ORDER BY b.id
     LIMIT 1;

    IF v_billing IS NULL THEN
        RETURN jsonb_build_object(
            'success', true, 'validation_status', v_status, 'audit_id', v_audit_id,
            'billing_update', '{}'::jsonb, 'reason', 'BILLING_NOT_FOUND'
        );
    END IF;

    -- 5.8 Status hanya ditulis bila buktinya cukup: UNPAID aman; PAID wajib ada nominal
    --     (baris "PAID tanpa nominal" justru harus ditandai anomaly, bukan ditambah).
    IF v_provider_paid IS TRUE AND nullif(btrim(coalesce(p_audit->>'provider_amount', '')), '') IS NOT NULL THEN
        v_update_status := 'PAID';
    ELSIF v_provider_paid IS FALSE THEN
        v_update_status := 'UNPAID';
    END IF;

    -- 5.9 Update HANYA kolom yang diizinkan; nominal TIDAK PERNAH ditulis (§16, AC-AMOUNT-01).
    UPDATE public.billings b
       SET stand_meter = COALESCE(v_stand_meter, b.stand_meter),
           status      = COALESCE(v_update_status, b.status),
           source      = 'PITUCODE',
           synced_at   = coalesce(nullif(btrim(coalesce(p_audit->>'last_queried_at', '')), '')::timestamptz, now()),
           updated_at  = now()
     WHERE b.id::text = v_billing_id
       AND (v_stand_meter IS NOT NULL OR v_update_status IS NOT NULL)
    RETURNING jsonb_build_object(
        'stand_meter', b.stand_meter, 'status', b.status, 'source', b.source
    ) INTO v_applied;

    RETURN jsonb_build_object(
        'success', true,
        'validation_status', v_status,
        'audit_id', v_audit_id,
        'billing_update', coalesce(v_applied, '{}'::jsonb),
        'provider_months', coalesce(p_provider_months, ARRAY[]::text[]),
        'reconciliation', 'NONE'
    );
END;
$$;

COMMENT ON FUNCTION public.bmax_record_pitu_inquiry(text, text, jsonb, text[]) IS
    'Gerbang tunggal penulisan hasil inquiry PituCode: upsert audit, lalu update billings '
    'HANYA bila status audit usable (§14/§16/§20/§24/§26). Nominal tidak pernah ditulis di sini.';

-- ============================================================================================
-- 6. RPC: CATAT SELISIH NOMINAL KE RECONCILIATION (jalur tinjau manusia)
-- ============================================================================================

CREATE OR REPLACE FUNCTION public.bmax_record_pitu_amount_mismatch(
    p_idpel          text,
    p_period         text,
    p_provider_amount numeric,
    p_bmax_amount    numeric DEFAULT NULL,
    p_notes          text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid        uuid := auth.uid();
    v_role       text;
    v_idpel_key  text := public.bmax_idpel_key(p_idpel);
    v_customer   jsonb;
    v_billing    jsonb;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    SELECT upper(coalesce(p.role::text, '')) INTO v_role
      FROM public.profiles p
     WHERE p.id = v_uid AND coalesce(p.active, true) = true
     LIMIT 1;

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'SUPERVISOR', 'SUPER_ADMIN') THEN
        -- Reconciliation adalah jalur tinjau: biller hanya membuat antrean lewat inquiry.
        RAISE EXCEPTION 'FORBIDDEN';
    END IF;

    IF p_period IS NULL OR p_period !~ '^\d{6}$' THEN
        RAISE EXCEPTION 'INVALID_PERIOD_FORMAT';
    END IF;

    SELECT to_jsonb(c), to_jsonb(b)
      INTO v_customer, v_billing
      FROM public.customers c
      LEFT JOIN public.billings b
        ON b.customer_id = c.id AND btrim(coalesce(b.period, '')) = p_period
     WHERE public.bmax_idpel_key(c.id_pelanggan) = v_idpel_key
     ORDER BY b.id
     LIMIT 1;

    INSERT INTO public.pitu_amount_reconciliation (
        billing_id, customer_id, idpel, target_period, bmax_amount, provider_amount,
        difference, status, notes, created_by
    ) VALUES (
        v_billing->>'id', v_customer->>'id', v_idpel_key, p_period,
        coalesce(p_bmax_amount, (v_billing->>'amount')::numeric),
        p_provider_amount,
        CASE
            WHEN coalesce(p_bmax_amount, (v_billing->>'amount')::numeric) IS NULL OR p_provider_amount IS NULL THEN NULL
            ELSE p_provider_amount - coalesce(p_bmax_amount, (v_billing->>'amount')::numeric)
        END,
        'PENDING',
        coalesce(p_notes, 'Selisih nominal provider vs billings.amount (§16/§17)'),
        v_uid
    );

    RETURN jsonb_build_object('success', true, 'idpel', v_idpel_key, 'period', p_period, 'status', 'PENDING');
END;
$$;

REVOKE ALL ON FUNCTION public.bmax_record_pitu_inquiry(text, text, jsonb, text[]) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.bmax_record_pitu_inquiry(text, text, jsonb, text[]) TO authenticated;
REVOKE ALL ON FUNCTION public.bmax_record_pitu_amount_mismatch(text, text, numeric, numeric, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.bmax_record_pitu_amount_mismatch(text, text, numeric, numeric, text) TO authenticated;

-- ============================================================================================
-- 7. TRIGGER PENJAGA: BARIS BER-SOURCE 'PITUCODE' WAJIB PUNYA AUDIT USABLE + TANPA NOMINAL
-- ============================================================================================

CREATE OR REPLACE FUNCTION public.bmax_guard_pitu_billing_write()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_idpel_key text;
    v_audit_ok  boolean;
BEGIN
    IF upper(coalesce(NEW.source, '')) <> 'PITUCODE' THEN
        RETURN NEW;
    END IF;

    -- Nominal Bmax tidak boleh diubah dari jalur provider (AC-AMOUNT-01, §16/§17).
    IF NEW.amount IS DISTINCT FROM OLD.amount
       OR NEW.admin_bank IS DISTINCT FROM OLD.admin_bank
       OR NEW.penalty IS DISTINCT FROM OLD.penalty THEN
        RAISE EXCEPTION 'PITU_NOMINAL_WRITE_FORBIDDEN: nominal hanya berubah lewat reconciliation';
    END IF;

    IF NEW.status IS NOT DISTINCT FROM OLD.status
       AND NEW.stand_meter IS NOT DISTINCT FROM OLD.stand_meter THEN
        RETURN NEW;
    END IF;

    SELECT public.bmax_idpel_key(c.id_pelanggan) INTO v_idpel_key
      FROM public.customers c
     WHERE c.id::text = NEW.customer_id::text
     LIMIT 1;

    SELECT EXISTS (
        SELECT 1
          FROM public.pitu_inquiry_audit a
         WHERE public.bmax_idpel_key(a.idpel) = coalesce(v_idpel_key, '')
           AND btrim(coalesce(a.period, '')) = btrim(coalesce(NEW.period, ''))
           AND public.bmax_validation_usable(a.validation_status)
    ) INTO v_audit_ok;

    IF NOT v_audit_ok THEN
        RAISE EXCEPTION 'PITU_UNVALIDATED_BILLING_UPDATE: IDPEL=% PERIOD=% tanpa audit VALID',
            coalesce(v_idpel_key, '?'), coalesce(NEW.period, '?');
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_bmax_guard_pitu_billing_write ON public.billings;
CREATE TRIGGER trg_bmax_guard_pitu_billing_write
    BEFORE UPDATE ON public.billings
    FOR EACH ROW
    EXECUTE FUNCTION public.bmax_guard_pitu_billing_write();

COMMENT ON FUNCTION public.bmax_guard_pitu_billing_write() IS
    'Menolak setiap update billings ber-source PITUCODE yang bukan hasil audit usable '
    '(§14/§20/§24) atau yang mencoba mengubah nominal (§16/§17, AC-AMOUNT-01).';

-- ============================================================================================
-- 8. VIEW BANTU FALLBACK (§21) — audit usable terbaru per IDPEL + periode
-- ============================================================================================

CREATE OR REPLACE VIEW public.bmax_latest_valid_audit AS
SELECT DISTINCT ON (public.bmax_idpel_key(a.idpel), btrim(coalesce(a.period, '')))
       a.id,
       public.bmax_idpel_key(a.idpel) AS idpel_key,
       btrim(coalesce(a.period, ''))  AS period,
       a.validation_status,
       a.stand_meter,
       a.provider_amount,
       a.provider_rescode,
       a.last_queried_at
  FROM public.pitu_inquiry_audit a
 WHERE public.bmax_validation_usable(a.validation_status)
 ORDER BY public.bmax_idpel_key(a.idpel), btrim(coalesce(a.period, '')), a.last_queried_at DESC NULLS LAST;

COMMENT ON VIEW public.bmax_latest_valid_audit IS
    'Audit inquiry terbaru yang lolos validasi, per (IDPEL, periode) — sumber fallback Stand Meter (§21).';

REVOKE ALL ON public.bmax_latest_valid_audit FROM PUBLIC, anon;
REVOKE ALL ON public.pitu_amount_reconciliation FROM PUBLIC, anon;
GRANT SELECT ON public.bmax_latest_valid_audit TO authenticated;
