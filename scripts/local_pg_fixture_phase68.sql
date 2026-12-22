-- ============================================================================================
-- FIXTURE LOKAL (dry-run) untuk phase_68 + phase_69 — TIDAK menyentuh produksi.
--
-- Meniru tata letak DATABASE PRODUKSI menurut catatan phase_42: objek PostGIS (tipe `geometry`,
-- `st_y`, `st_x`) TIDAK berada di skema `public`, melainkan di skema lain (`%%GEOM_SCHEMA%%`).
-- Itulah sebabnya badah phase_68 (`st_y(c.koordinat::geometry)` dengan `set search_path=public`)
-- gagal di produksi walau fungsinya ada.
--
-- Pemakaian: sed 's/%%GEOM_SCHEMA%%/extensions/' fixture ini | psql -h /tmp -p 55433 -U bmax -d bmax_a -f -
-- ============================================================================================

drop schema if exists auth cascade;
drop schema if exists %%GEOM_SCHEMA%% cascade;
drop schema if exists public cascade;
create schema public;
create schema auth;
create schema %%GEOM_SCHEMA%%;

-- ---- peran Supabase (dipakai GRANT/REVOKE migrasi) ----
do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'anon') then
    create role anon nologin noinherit;
  end if;
  if not exists (select 1 from pg_roles where rolname = 'authenticated') then
    create role authenticated nologin noinherit;
  end if;
end $$;

-- ---- enum peran (dipakai `declare v_role public.user_role`) ----
create type public.user_role as enum ('ADMIN', 'SUPERVISOR', 'BILLER');

-- ---- shim auth.uid() seperti Supabase (membaca klaim JWT) ----
create or replace function auth.uid() returns uuid
language sql stable as $$
  select nullif(coalesce(
           current_setting('request.jwt.claim.sub', true),
           current_setting('request.jwt.claims', true)::jsonb ->> 'sub'), '')::uuid
$$;

-- ---- PostGIS tiruan di skema %%GEOM_SCHEMA%% (domain teks + st_y/st_x) ----
create domain %%GEOM_SCHEMA%%.geometry as text;
create or replace function %%GEOM_SCHEMA%%.st_y(g %%GEOM_SCHEMA%%.geometry) returns double precision
language sql immutable as $$
  select nullif(trim(both ')' from split_part(split_part(g, '(', 2), ' ', 2)), '')::double precision
$$;
create or replace function %%GEOM_SCHEMA%%.st_x(g %%GEOM_SCHEMA%%.geometry) returns double precision
language sql immutable as $$
  select split_part(split_part(g, '(', 2), ' ', 1)::double precision
$$;

-- ---- tabel produksi (kolom seperti yang dipakai aplikasi) ----
create table public.profiles (
  id uuid primary key,
  role public.user_role not null,
  full_name text,
  biller_id text,
  ulp_id text,
  active boolean default true
);

create table public.customers (
  id uuid primary key default gen_random_uuid(),
  id_pelanggan text,
  nama text,
  alamat text,
  tarif text,
  daya integer,
  no_hp text,
  status text,
  biller_id text,
  rbm_code text,
  koordinat %%GEOM_SCHEMA%%.geometry
);

create table public.billings (
  id uuid primary key default gen_random_uuid(),
  customer_id uuid references public.customers(id),
  period text,
  total_amount bigint default 0,
  penalty bigint default 0,
  admin_bank bigint default 0,
  status text,
  category text,
  due_date date,
  biller_id text,
  rbm_code text,
  updated_at timestamptz default now()
);

create table public.customer_import_staging_v2 (
  id bigserial primary key,
  idpel text,
  username text,
  kode_petugas text,
  rbm text,
  gardu text,
  tiang text,
  name text
);

-- ---- data: DUA biller berbeda, keduanya punya pelanggan tarif R1 ----
insert into public.profiles (id, role, full_name, biller_id, ulp_id, active) values
  ('11111111-1111-1111-1111-111111111111', 'BILLER', 'RAHMAT KARDIAT', '53511.wildan', 'UP3 SUMEDANG', true),
  ('22222222-2222-2222-2222-222222222222', 'BILLER', 'SUHERMAN',       '53512.suherman', 'UP3 SUMEDANG', true);

insert into public.customers (id, id_pelanggan, nama, alamat, tarif, daya, no_hp, status, biller_id, rbm_code, koordinat) values
  ('aaaaaaaa-0000-0000-0000-000000000001', '535110966391', 'ANDI PELANGGAN A1', 'JL. SAKAMBU', 'R1', 900, '0812', 'ACTIVE', '53511.wildan',   'SAAKKGB', 'SRID=4326;POINT(107.900 -6.800)'),
  ('aaaaaaaa-0000-0000-0000-000000000002', '535110966392', 'BUDI PELANGGAN A2', 'JL. SAKAMBU', 'R1', 450, '0813', 'ACTIVE', '53511.wildan',   'SAAKKGB', null),
  ('bbbbbbbb-0000-0000-0000-000000000001', '535120966391', 'CECEP PELANGGAN B1', 'JL. JLSC',   'R1', 900, '0814', 'ACTIVE', '53512.suherman', 'JLSCRBM', 'SRID=4326;POINT(107.910 -6.810)'),
  ('bbbbbbbb-0000-0000-0000-000000000002', '535120966392', 'DEDI PELANGGAN B2',  'JL. JLSC',   'R1', 900, '0815', 'ACTIVE', '53512.suherman', 'JLSCRBM', null);

insert into public.billings (customer_id, period, total_amount, penalty, status, category, due_date, biller_id, rbm_code) values
  ('aaaaaaaa-0000-0000-0000-000000000001', '202610', 24460, 0, 'UNPAID', 'PREVENTIF', '2026-10-20', '53511.wildan',   'SAAKKGB'),
  ('aaaaaaaa-0000-0000-0000-000000000002', '202610', 30000, 0, 'UNPAID', 'PREVENTIF', '2026-10-20', '53511.wildan',   'SAAKKGB'),
  ('bbbbbbbb-0000-0000-0000-000000000001', '202610', 50000, 0, 'UNPAID', 'PREVENTIF', '2026-10-20', '53512.suherman', 'JLSCRBM'),
  ('bbbbbbbb-0000-0000-0000-000000000002', '202610', 60000, 0, 'PAID',   'PREVENTIF', '2026-10-20', '53512.suherman', 'JLSCRBM');

insert into public.customer_import_staging_v2 (idpel, username, kode_petugas, rbm, gardu, tiang, name) values
  ('535110966391', '53511.wildan',   'KP11', 'SAAKKGB', 'JLSC', '402L04', 'RAHMAT KARDIAT'),
  ('535110966392', '53511.wildan',   'KP11', 'SAAKKGB', 'JLSC', '402L05', 'RAHMAT KARDIAT'),
  ('535120966391', '53512.suherman', 'KP12', 'JLSCRBM', 'JLSC', '402L06', 'SUHERMAN'),
  ('535120966392', '53512.suherman', 'KP12', 'JLSCRBM', 'JLSC', '402L07', 'SUHERMAN');

-- hak akses dasar agar peran `authenticated` bisa memanggil (seperti produksi)
grant usage on schema public, auth, %%GEOM_SCHEMA%% to public;
