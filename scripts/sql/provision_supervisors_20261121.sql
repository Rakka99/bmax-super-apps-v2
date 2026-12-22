-- ============================================================================
-- PROVISIONING AKUN — 2026-11-21
-- 1) Rename admin Tanjung Sari (Andri) menjadi "Andriana Nugraha".
-- 2) Buat akun SUPERVISOR:
--      - Tanjung Sari : spvtanjungsari@bmax.id / <REDACTED_PASSWORD> / Ganjar Ramdani
--      - Sumedang Kota: spvsmdk@bmax.id        / <REDACTED_PASSWORD> / Vera Rolita
-- Password di-hash bcrypt (pgcrypto), email langsung terkonfirmasi.
-- Catatan: password plaintext di-redaksi sebelum sumber dipublikasikan.
-- ============================================================================
\set ON_ERROR_STOP on

BEGIN;

DROP TABLE IF EXISTS public.profiles_backup_20261121;
CREATE TABLE public.profiles_backup_20261121 AS
SELECT p.*
FROM public.profiles p
WHERE p.id = 'b9c2452b-ac1a-4ee2-875b-12e59c3699c0'
   OR lower(p.email) IN ('spvtanjungsari@bmax.id', 'spvsmdk@bmax.id');

SELECT count(*) AS backup_rows FROM public.profiles_backup_20261121;

-- ---------------------------------------------------------------- rename ---
UPDATE public.profiles
SET full_name = 'Andriana Nugraha',
    updated_at = now()
WHERE id = 'b9c2452b-ac1a-4ee2-875b-12e59c3699c0';

UPDATE auth.users
SET raw_user_meta_data = coalesce(raw_user_meta_data, '{}'::jsonb)
                         || jsonb_build_object('full_name', 'Andriana Nugraha'),
    updated_at = now()
WHERE id = 'b9c2452b-ac1a-4ee2-875b-12e59c3699c0';

-- ------------------------------------------------------------ supervisors ---
DO $do$
DECLARE
  v_ts   uuid := gen_random_uuid();
  v_smdk uuid := gen_random_uuid();
  v_ulp_ts   text := (SELECT id::text FROM public.ulps WHERE code = 'TANJUNG-SARI');
  v_ulp_smdk text := (SELECT id::text FROM public.ulps WHERE code = 'SUMEDANG-KOTA');
BEGIN
  IF v_ulp_ts IS NULL OR v_ulp_smdk IS NULL THEN
    RAISE EXCEPTION 'ULP_NOT_FOUND';
  END IF;

  IF EXISTS (SELECT 1 FROM auth.users WHERE lower(email) = 'spvtanjungsari@bmax.id') THEN
    RAISE EXCEPTION 'EMAIL_EXISTS spvtanjungsari@bmax.id';
  END IF;
  IF EXISTS (SELECT 1 FROM auth.users WHERE lower(email) = 'spvsmdk@bmax.id') THEN
    RAISE EXCEPTION 'EMAIL_EXISTS spvsmdk@bmax.id';
  END IF;

  INSERT INTO auth.users (
    id, aud, role, email, encrypted_password, email_confirmed_at,
    raw_app_meta_data, raw_user_meta_data, created_at, updated_at,
    instance_id, confirmation_token, recovery_token, email_change, email_change_token_new
  ) VALUES
  (
    v_ts, 'authenticated', 'authenticated', 'spvtanjungsari@bmax.id',
    crypt('<REDACTED_PASSWORD>', gen_salt('bf')), now(),
    '{"provider": "email", "providers": ["email"]}'::jsonb,
    jsonb_build_object('username', 'spvtanjungsari', 'full_name', 'Ganjar Ramdani',
                       'email_verified', true, 'must_change_password', false),
    now(), now(), '00000000-0000-0000-0000-000000000000', '', '', '', ''
  ),
  (
    v_smdk, 'authenticated', 'authenticated', 'spvsmdk@bmax.id',
    crypt('<REDACTED_PASSWORD>', gen_salt('bf')), now(),
    '{"provider": "email", "providers": ["email"]}'::jsonb,
    jsonb_build_object('username', 'spvsmdk', 'full_name', 'Vera Rolita',
                       'email_verified', true, 'must_change_password', false),
    now(), now(), '00000000-0000-0000-0000-000000000000', '', '', '', ''
  );

  INSERT INTO auth.identities (
    id, provider_id, user_id, identity_data, provider,
    last_sign_in_at, created_at, updated_at
  ) VALUES
  (
    gen_random_uuid(), v_ts::text, v_ts,
    jsonb_build_object('sub', v_ts::text, 'email', 'spvtanjungsari@bmax.id',
                       'email_verified', true, 'phone_verified', false),
    'email', NULL, now(), now()
  ),
  (
    gen_random_uuid(), v_smdk::text, v_smdk,
    jsonb_build_object('sub', v_smdk::text, 'email', 'spvsmdk@bmax.id',
                       'email_verified', true, 'phone_verified', false),
    'email', NULL, now(), now()
  );

  INSERT INTO public.profiles (
    id, email, full_name, role, active, username, ulp_id
  ) VALUES
  (
    v_ts, 'spvtanjungsari@bmax.id', 'Ganjar Ramdani',
    'SUPERVISOR'::public.user_role, true, 'spvtanjungsari', v_ulp_ts
  ),
  (
    v_smdk, 'spvsmdk@bmax.id', 'Vera Rolita',
    'SUPERVISOR'::public.user_role, true, 'spvsmdk', v_ulp_smdk
  );
END
$do$;

-- ------------------------------------------------------------ verifikasi ---
DO $verify$
DECLARE
  v_admin text;
  v_bad bigint;
BEGIN
  SELECT full_name INTO v_admin
  FROM public.profiles
  WHERE id = 'b9c2452b-ac1a-4ee2-875b-12e59c3699c0';

  IF v_admin <> 'Andriana Nugraha' THEN
    RAISE EXCEPTION 'VERIFY_FAIL admin_name=%', v_admin;
  END IF;

  SELECT count(*) INTO v_bad
  FROM public.profiles p
  JOIN auth.users u ON u.id = p.id
  LEFT JOIN auth.identities i
    ON i.user_id = p.id AND i.provider = 'email'
  WHERE lower(p.email) IN ('spvtanjungsari@bmax.id', 'spvsmdk@bmax.id')
    AND (
      p.role <> 'SUPERVISOR'::public.user_role
      OR p.active IS NOT TRUE
      OR p.ulp_id IS NULL
      OR u.email_confirmed_at IS NULL
      OR i.user_id IS NULL
      OR crypt(
           CASE lower(p.email)
             WHEN 'spvtanjungsari@bmax.id' THEN '<REDACTED_PASSWORD>'
             WHEN 'spvsmdk@bmax.id' THEN '<REDACTED_PASSWORD>'
           END,
           u.encrypted_password
         ) <> u.encrypted_password
    );

  IF v_bad <> 0 THEN
    RAISE EXCEPTION 'VERIFY_FAIL supervisor_bad=%', v_bad;
  END IF;

  RAISE NOTICE 'VERIFY_OK akun supervisor + rename admin';
END
$verify$;

SELECT p.id, p.full_name, p.email, p.role, p.active, p.ulp_id,
       u.email_confirmed_at IS NOT NULL AS confirmed,
       (SELECT count(*) FROM auth.identities i WHERE i.user_id = p.id AND i.provider = 'email') AS identities
FROM public.profiles p
JOIN auth.users u ON u.id = p.id
WHERE p.id = 'b9c2452b-ac1a-4ee2-875b-12e59c3699c0'
   OR lower(p.email) IN ('spvtanjungsari@bmax.id', 'spvsmdk@bmax.id')
ORDER BY p.role, p.full_name;

COMMIT;
