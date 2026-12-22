-- ============================================================================================
-- FIXTURE POSTGRES SEKALI PAKAI — UJI FASE 65 & 66
-- --------------------------------------------------------------------------------------------
-- Menyiapkan bentuk minimum yang dibutuhkan migrasi fase 65/66: skema `auth` (fungsi uid()
-- ala Supabase), peran `anon`/`authenticated`/`service_role`, serta tabel `profiles`,
-- `customers`, dan `billings` dengan `total_amount` GENERATED mengikuti fakta produksi
-- (lihat phase_58). Kolom `stand_meter` SENGAJA tidak dibuat di sini — kolom itu harus
-- lahir dari fase 65, sehingga uji ini juga membuktikan migrasinya benar-benar bekerja.
--
-- Dipakai HANYA di database sekali pakai (data contoh), bukan di produksi.
-- ============================================================================================

CREATE SCHEMA IF NOT EXISTS auth;

CREATE OR REPLACE FUNCTION auth.uid()
RETURNS uuid
LANGUAGE sql
STABLE
AS $$
    SELECT nullif(current_setting('request.jwt.claim.sub', true), '')::uuid;
$$;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anon') THEN
        CREATE ROLE anon NOLOGIN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'authenticated') THEN
        CREATE ROLE authenticated NOLOGIN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'service_role') THEN
        CREATE ROLE service_role NOLOGIN;
    END IF;
END
$$;

-- ---------------------------------------------------------------------------------------------
-- Tabel inti (bentuk produksi yang relevan saja)
-- ---------------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.profiles (
    id        uuid PRIMARY KEY,
    role      text,
    active    boolean DEFAULT true,
    biller_id uuid,
    ulp_id    uuid
);

CREATE TABLE IF NOT EXISTS public.customers (
    id           uuid PRIMARY KEY,
    id_pelanggan text,
    nama         text,
    tarif        text,
    daya         integer,
    biller_id    uuid,
    ulp_id       uuid
);

CREATE TABLE IF NOT EXISTS public.billings (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id uuid,
    period      text,
    amount      numeric,
    admin_bank  numeric,
    penalty     numeric,
    category    text,
    status      text,
    source      text DEFAULT 'MANUAL',
    synced_at   timestamptz,
    updated_at  timestamptz,
    rbm_code    text,
    biller_id   uuid,
    ulp_id      uuid,
    -- Kolom GENERATED seperti di produksi (phase_58): total != amount+admin+penalty mustahil.
    total_amount numeric GENERATED ALWAYS AS
        (coalesce(amount, 0) + coalesce(admin_bank, 0) + coalesce(penalty, 0)) STORED
);

CREATE INDEX IF NOT EXISTS idx_fixture_billings_period ON public.billings (period);

GRANT USAGE ON SCHEMA public TO authenticated, anon, service_role;

-- ---------------------------------------------------------------------------------------------
-- Data contoh: 1 admin, 1 supervisor, 2 biller, 2 pelanggan (IDPEL mirip tapi BERBEDA)
-- ---------------------------------------------------------------------------------------------
INSERT INTO public.profiles (id, role, active, biller_id, ulp_id) VALUES
    ('11111111-1111-4111-8111-111111111111', 'ADMIN',      true, NULL, NULL),
    ('22222222-2222-4222-8222-222222222222', 'BILLER',     true, 'aaaaaaaa-0000-4000-8000-000000000001', NULL),
    ('33333333-3333-4333-8333-333333333333', 'BILLER',     true, 'aaaaaaaa-0000-4000-8000-000000000002', NULL),
    ('44444444-4444-4444-8444-444444444444', 'SUPERVISOR', true, NULL, 'bbbbbbbb-0000-4000-8000-000000000001')
ON CONFLICT (id) DO UPDATE
    SET role = excluded.role, active = excluded.active,
        biller_id = excluded.biller_id, ulp_id = excluded.ulp_id;

INSERT INTO public.customers (id, id_pelanggan, nama, tarif, daya, biller_id, ulp_id) VALUES
    ('c0000000-0000-4000-8000-000000000001', '535110562204', 'ENI',
     'R1', 450, 'aaaaaaaa-0000-4000-8000-000000000001', 'bbbbbbbb-0000-4000-8000-000000000001'),
    ('c0000000-0000-4000-8000-000000000002', '535110562205', 'PELANGGAN IDPEL SEBELAHNYA',
     'R1', 450, 'aaaaaaaa-0000-4000-8000-000000000002', 'bbbbbbbb-0000-4000-8000-000000000001')
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.billings (id, customer_id, period, amount, admin_bank, penalty, category, status, source) VALUES
    ('b0000000-0000-4000-8000-000000000001', 'c0000000-0000-4000-8000-000000000001', '202610',
     17848, 8900, 0, 'IRISAN', 'UNPAID', 'PIPELINE'),
    ('b0000000-0000-4000-8000-000000000002', 'c0000000-0000-4000-8000-000000000002', '202610',
     55555, 0, 0, 'PREVENTIF', 'UNPAID', 'PIPELINE')
ON CONFLICT (id) DO UPDATE
    SET amount = excluded.amount, admin_bank = excluded.admin_bank, penalty = excluded.penalty,
        category = excluded.category, status = excluded.status, source = excluded.source;

-- Hak baca dasar (view security_invoker mengandalkan RLS/GRANT tabel di bawahnya).
GRANT SELECT ON public.billings, public.customers TO authenticated;
