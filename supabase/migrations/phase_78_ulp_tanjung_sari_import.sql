-- =============================================================================
-- PHASE 78 — IMPORT MASTER ULP TANJUNG SARI (53517)
-- =============================================================================
-- Sumber  : MASTER Tanjung Sari.xlsx (sheet "user" = 44 akun petugas,
--           sheet "Master" = 102.350 baris -> 53.246 idpel unik)
-- Aturan dedupe: per idpel pilih baris yang memiliki nomet (nomor meter);
--   baris kembar kosong-meter tidak diimpor. 126 idpel tidak punya baris
--   nomet sama sekali (singleton) -> baris pertama dipakai.
-- Keputusan user:
--   * Sandi awal = kode_petugas + "53517" (>=8 karakter), daftar sandi
--     disimpan di /root/tsa_accounts.csv (chmod 600) — TIDAK dicatat di sini.
--   * Segmen DAYA BESAR = pseudo-akun 53517.dayabesar (kode SBAPNA),
--     NONAKTIF (profiles.active=false, billers.active=false).
--   * Konvensi login biller: username dipakai sbg localpart email auth:
--     53517.<slug> -> 53517.<slug>@bmax.local (BuildConfig.BMAX_AUTH_DOMAIN).
--   * ulps baru: TANJUNG-SARI, region mengikuti ULP Sumedang Kota.
--   * customers.ulp_id (text) = id ULP Tanjung Sari (preseden 53511: 1.280
--     pelanggan memakai uuid ULP sbg nilai text).
--   * Kolom Excel nomet/gardu/tiang/WILAYAH tidak ada di skema customers ->
--     tidak diimpor (wilayah hanya dokumentasi; RBM tetap tabel kosong).
-- Idempoten: semua INSERT memakai ON CONFLICT DO NOTHING / where-not-exists;
--   aman dijalankan ulang. Tanpa perubahan data lama (reversible dengan
--   menghapus baris 53517 — backup tidak perlu karena preflight menjamin 0).
-- =============================================================================

\set ON_ERROR_STOP on

begin;

-- ---------------------------------------------------------------------------
-- T0 PREFLIGHT: tidak boleh ada data 53517 sebelumnya
-- ---------------------------------------------------------------------------
do $$
declare
  n_profiles int; n_billers int; n_auth int; n_cust int; n_bm int;
begin
  select count(*) into n_profiles from public.profiles where username like '53517.%';
  select count(*) into n_billers from public.billers  where username like '53517.%';
  select count(*) into n_auth    from auth.users      where email like '53517.%';
  select count(*) into n_cust    from public.customers where biller_id like '53517.%';
  select count(*) into n_bm      from public.biller_master where username like '53517.%';
  if n_profiles + n_billers + n_auth + n_cust + n_bm <> 0 then
    raise exception 'PREFLIGHT: sudah ada data 53517 (profiles=% billers=% auth=% customers=% biller_master=%)',
      n_profiles, n_billers, n_auth, n_cust, n_bm;
  end if;
end $$;

-- ---------------------------------------------------------------------------
-- T1 STAGING (file di host HARUS di-copy ke /tmp DALAM kontainer dulu:
--   docker cp /root/tsa_accounts.csv supabase-db:/tmp/tsa_accounts.csv
--   docker cp /root/tsa_customers.tsv supabase-db:/tmp/tsa_customers.tsv
--   sebab \copy dibaca proses psql di dalam kontainer, bukan dari host)
-- ---------------------------------------------------------------------------
create temp table tsa_accounts (username text, kode text, nama text, email text, password text);
\copy tsa_accounts from '/tmp/tsa_accounts.csv' with (format csv, header true)

create temp table tsa_customers (idpel text, nama text, alamat text, tarif text, daya text, rbm_code text, biller_username text, wilayah text);
\copy tsa_customers from '/tmp/tsa_customers.tsv' with (format csv, header true, delimiter E'\t')

-- validasi staging
do $$
declare
  n_acc int; n_cust int; n_uniq int; n_badmap int; n_badid int; n_badlen int;
begin
  select count(*) into n_acc from tsa_accounts;
  select count(*) into n_cust from tsa_customers;
  select count(distinct idpel) into n_uniq from tsa_customers;
  select count(*) into n_badmap from tsa_customers c
    where not exists (select 1 from tsa_accounts a where a.username = c.biller_username);
  select count(*) into n_badid from tsa_customers where idpel !~ '^[0-9]{12}$';
  select count(*) into n_badlen from tsa_accounts where length(password) < 8;
  if n_acc <> 44 then raise exception 'STAGING: akun != 44 (%)', n_acc; end if;
  if n_cust <> 53246 then raise exception 'STAGING: customers != 53246 (%)', n_cust; end if;
  if n_uniq <> 53246 then raise exception 'STAGING: idpel duplikat (%)', n_uniq; end if;
  if n_badmap <> 0 then raise exception 'STAGING: biller_username tak terpetakan (%)', n_badmap; end if;
  if n_badid <> 0 then raise exception 'STAGING: idpel tidak 12 digit (%)', n_badid; end if;
  if n_badlen <> 0 then raise exception 'STAGING: sandi < 8 karakter (%)', n_badlen; end if;
end $$;

-- ---------------------------------------------------------------------------
-- T2 ULP TANJUNG SARI (region = region ULP Sumedang Kota)
-- ---------------------------------------------------------------------------
insert into public.ulps (region_id, code, name, active)
select (select u.region_id from public.ulps u where u.code = 'SUMEDANG-KOTA' limit 1),
       'TANJUNG-SARI', 'Tanjung Sari', true
where not exists (select 1 from public.ulps where code = 'TANJUNG-SARI');

-- ---------------------------------------------------------------------------
-- T3 AUTH USERS + IDENTITIES (bcrypt via pgcrypto; meta mengikuti preseden 53511.master)
-- ---------------------------------------------------------------------------
insert into auth.users (id, aud, role, email, encrypted_password, email_confirmed_at,
                        raw_app_meta_data, raw_user_meta_data, created_at, updated_at,
                        instance_id, confirmation_token, recovery_token, email_change, email_change_token_new)
select gen_random_uuid(), 'authenticated', 'authenticated', a.email,
       crypt(a.password, gen_salt('bf')), now(),
       '{"provider": "email", "providers": ["email"]}'::jsonb,
       jsonb_build_object('username', a.username, 'full_name', a.nama,
                          'kode_petugas', a.kode, 'email_verified', true,
                          'must_change_password', true),
       now(), now(),
       -- konvensi self-host GoTrue: instance_id zero-uuid, token string kosong
       '00000000-0000-0000-0000-000000000000', '', '', '', ''
from tsa_accounts a
where not exists (select 1 from auth.users u2 where u2.email = a.email);

insert into auth.identities (id, provider_id, user_id, identity_data, provider,
                             last_sign_in_at, created_at, updated_at)
-- catatan: kolom email adalah GENERATED (dari identity_data->>'email') — jadi tidak diisi eksplisit
select gen_random_uuid(), u.id::text, u.id,
       jsonb_build_object('sub', u.id::text, 'email', u.email,
                          'email_verified', false, 'phone_verified', false),
       'email', null, now(), now()
from auth.users u
join tsa_accounts a on a.email = u.email
where not exists (select 1 from auth.identities i
                  where i.provider_id = u.id::text and i.provider = 'email');

-- ---------------------------------------------------------------------------
-- T4 PROFILES (id = id auth.users; DAYA BESAR nonaktif)
-- ---------------------------------------------------------------------------
insert into public.profiles (id, email, full_name, role, active, username, kode_petugas, biller_id)
select u.id, a.email, a.nama, 'BILLER'::user_role,
       (a.username <> '53517.dayabesar'),
       a.username, a.kode, a.username
from tsa_accounts a
join auth.users u on u.email = a.email
where not exists (select 1 from public.profiles p2 where p2.username = a.username);

-- ---------------------------------------------------------------------------
-- T5 BILLERS (code = kode petugas, unik; DAYA BESAR nonaktif)
-- ---------------------------------------------------------------------------
insert into public.billers (code, name, username, active)
select a.kode, a.nama, a.username, (a.username <> '53517.dayabesar')
from tsa_accounts a
where not exists (select 1 from public.billers b2 where b2.username = a.username);

-- ---------------------------------------------------------------------------
-- T6 BILLER_MASTER (customer_count diisi setelah customers masuk)
-- ---------------------------------------------------------------------------
insert into public.biller_master (username, full_name, kode_petugas, customer_count, active)
select a.username, a.nama, a.kode, 0, true
from tsa_accounts a
where not exists (select 1 from public.biller_master bm where bm.username = a.username);

-- ---------------------------------------------------------------------------
-- T7 CUSTOMERS (53.246; ulp_id = id ULP TANJUNG-SARI; status default ACTIVE)
-- ---------------------------------------------------------------------------
insert into public.customers (id_pelanggan, nama, alamat, tarif, daya, status, biller_id, ulp_id, rbm_code)
select c.idpel, c.nama, trim(c.alamat), c.tarif,
       nullif(c.daya, '')::int, 'ACTIVE', c.biller_username,
       (select u.id::text from public.ulps u where u.code = 'TANJUNG-SARI'),
       nullif(c.rbm_code, '')
from tsa_customers c
on conflict (id_pelanggan) do nothing;

-- ---------------------------------------------------------------------------
-- T8 BILLER_MASTER customer_count aktual
-- ---------------------------------------------------------------------------
update public.biller_master bm
set customer_count = s.jml, updated_at = now()
from (select b.biller_id, count(*) as jml
      from public.customers b
      where b.biller_id like '53517.%'
      group by b.biller_id) s
where bm.username = s.biller_id;

-- ---------------------------------------------------------------------------
-- T9 VERIFIKASI (gagal = seluruh transaksi rollback)
-- ---------------------------------------------------------------------------
do $$
declare
  n_auth int; n_ident int; n_prof int; n_prof_act int;
  n_bil int; n_bil_act int; n_bm int; n_bm_count int;
  n_cust int; n_ulpbad int; n_noavail int;
  v_ulp text;
begin
  select count(*) into n_auth   from auth.users where email like '53517.%';
  select count(*) into n_ident  from auth.identities i join auth.users u on u.id = i.user_id where u.email like '53517.%';
  select count(*), count(*) filter (where active) into n_prof, n_prof_act from public.profiles where username like '53517.%';
  select count(*), count(*) filter (where active) into n_bil, n_bil_act from public.billers where username like '53517.%';
  select count(*) into n_bm  from public.biller_master where username like '53517.%';
  select count(*) into n_bm_count from public.biller_master where username like '53517.%' and customer_count > 0;
  select count(*) into n_cust from public.customers where biller_id like '53517.%';
  select u.id::text into v_ulp from public.ulps u where u.code = 'TANJUNG-SARI';
  select count(*) into n_ulpbad from public.customers where biller_id like '53517.%' and coalesce(ulp_id,'') <> v_ulp;
  select count(*) into n_noavail from tsa_customers c
    where not exists (select 1 from public.customers k where k.id_pelanggan = c.idpel and k.biller_id like '53517.%');

  if n_auth <> 44 then raise exception 'VERIFY: auth.users != 44 (%)', n_auth; end if;
  if n_ident <> 44 then raise exception 'VERIFY: identities != 44 (%)', n_ident; end if;
  if n_prof <> 44 or n_prof_act <> 43 then raise exception 'VERIFY: profiles != 44/43 aktif (%/%)', n_prof, n_prof_act; end if;
  if n_bil <> 44 or n_bil_act <> 43 then raise exception 'VERIFY: billers != 44/43 aktif (%/%)', n_bil, n_bil_act; end if;
  if n_bm <> 44 then raise exception 'VERIFY: biller_master != 44 (%)', n_bm; end if;
  if n_bm_count <> 44 then raise exception 'VERIFY: biller_master customer_count kosong (%)', n_bm_count; end if;
  if n_cust <> 53246 then raise exception 'VERIFY: customers != 53246 (%)', n_cust; end if;
  if n_ulpbad <> 0 then raise exception 'VERIFY: customers ulp_id salah (%)', n_ulpbad; end if;
  if n_noavail <> 0 then raise exception 'VERIFY: staging tidak masuk semua (%)', n_noavail; end if;
end $$;

commit;

-- ---------------------------------------------------------------------------
-- T10 REKAP (informatif, di luar transaksi)
-- ---------------------------------------------------------------------------
select 'V1 ulps' as bagian, code, name, active from public.ulps order by code;
select 'V2 role53517' as bagian, p.role::text as role, p.active, count(*) as jml
from public.profiles p where p.username like '53517.%' group by p.role::text, p.active order by p.active;
select 'V3 rekap per biller (top 6 + bottom 6)' as bagian, x.biller_id, x.jml
from (select b.biller_id, count(*) as jml from public.customers b where b.biller_id like '53517.%' group by b.biller_id order by count(*) desc) x
limit 6;
select 'V4 rekap per biller (bottom)' as bagian, x.biller_id, x.jml
from (select b.biller_id, count(*) as jml from public.customers b where b.biller_id like '53517.%' group by b.biller_id order by count(*) asc) x
limit 6;
select 'V5 tarif/daya' as bagian, c.tarif, min(c.daya) as daya_min, max(c.daya) as daya_max, count(*) as jml
from public.customers c where c.biller_id like '53517.%' group by c.tarif order by jml desc limit 12;
select 'V6 rbm_code len' as bagian, length(c.rbm_code) as len, count(*) as jml
from public.customers c where c.biller_id like '53517.%' group by length(c.rbm_code) order by len;
