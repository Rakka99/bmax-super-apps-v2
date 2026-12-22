-- ============================================================================================
-- PHASE 69 — PENCARIAN GLOBAL (phase_68): PERBAIKAN GEOMETRI & KOLOM STAGING
-- --------------------------------------------------------------------------------------------
-- MASALAH (terbukti di perangkat uji 2026-10-13): setiap panggilan `search_global_customers`
-- dari sesi TERAUTENTIKASI gagal, padahal:
--   * fungsinya ADA (verifikasi katalog: rpc_ada = true),
--   * GRANT ke `authenticated` ADA (boleh_authenticated = true),
--   * SECURITY DEFINER AKTIF (security_definer = true),
--   * RPC terdaftar di PostgREST — probe dengan kunci anon berhenti di cek `auth.uid()` dan
--     mengembalikan `Authentication required`, artinya permintaan sampai ke badan fungsi.
-- Kegagalan karena itu tidak terlihat dari luar (anon selalu berhenti di cek autentikasi).
--
-- AKAR MASALAH: badan phase_68 menyebut tipe/fungsi PostGIS TANPA kualifikasi skema
-- (`st_y(c.koordinat::geometry)`) sementara fungsi dijalankan dengan `set search_path = public`.
-- Di database produksi, objek PostGIS tidak berada di skema `public` — phase_42 mencatatnya
-- di skema `extensions` (dan phase_8/39/12 memakai `extensions.st_*`). PostgreSQL menyelesaikan
-- nama tipe saat pernyataan DISIAPKAN, jadi seluruh panggilan gagal dengan
-- SQLSTATE 42704 `type "geometry" does not exist`. Aplikasi menerima kegagalan itu, lalu
-- menulis apa adanya "pencarian global belum aktif di server" — laporan yang benar untuk
-- kegagalan yang salah alamat.
--
-- SOLUSI: skema PostGIS DITEMUKAN dari katalog saat migrasi dijalankan, lalu badan fungsi
-- dibangun dengan kualifikasi skema itu — TIDAK menebak `public` atau `extensions`. Bila
-- PostGIS tidak ada sama sekali, latitude/longitude diisi NULL dan pencarian tetap berjalan.
-- Kolom `customer_import_staging_v2` yang benar-benar ada juga diperiksa satu per satu; kolom
-- yang tidak ada diganti NULL agar satu kolom yang hilang tidak mematikan seluruh pencarian.
--
-- Idempotent (aman diulang), tidak mengubah data. Rollback: jalankan ulang
-- `supabase/migrations/phase_68_global_customer_search.sql` (mengembalikan versi lama).
-- ============================================================================================

do $phase69$
declare
  v_geom_schema text;
  v_sty_schema  text;
  v_lat_expr    text;
  v_lon_expr    text;
  v_cols        text[];
  v_expr_user   text;
  v_expr_kode   text;
  v_expr_rbm    text;
  v_expr_name   text;
  v_order_stage text;
begin
  -- 1) Di mana PostGIS berada? (tipe `geometry` dan fungsi `st_y` bisa berbeda skema)
  select n.nspname into v_geom_schema
    from pg_type t join pg_namespace n on n.oid = t.typnamespace
   where t.typname = 'geometry'
     and n.nspname not in ('pg_catalog', 'information_schema')
   order by (n.nspname = 'public') desc, n.nspname
   limit 1;

  select n.nspname into v_sty_schema
    from pg_proc p join pg_namespace n on n.oid = p.pronamespace
   where p.proname = 'st_y'
   order by (n.nspname = 'public') desc, n.nspname
   limit 1;

  if v_geom_schema is not null and v_sty_schema is not null then
    v_lat_expr := format('case when c.koordinat is not null then %I.st_y(c.koordinat::%I.geometry) end', v_sty_schema, v_geom_schema);
    v_lon_expr := format('case when c.koordinat is not null then %I.st_x(c.koordinat::%I.geometry) end', v_sty_schema, v_geom_schema);
  else
    v_lat_expr := 'null::double precision';
    v_lon_expr := 'null::double precision';
  end if;

  -- 2) Kolom mana saja yang benar-benar ada di tabel staging (produksi bisa berbeda).
  select coalesce(array_agg(column_name::text), '{}'::text[]) into v_cols
    from information_schema.columns
   where table_schema = 'public'
     and table_name = 'customer_import_staging_v2'
     and column_name in ('idpel', 'username', 'kode_petugas', 'rbm', 'gardu', 'tiang', 'name', 'id');

  v_expr_user := case when 'username'     = any(v_cols) then 's.username'     else 'null::text' end;
  v_expr_kode := case when 'kode_petugas' = any(v_cols) then 's.kode_petugas' else 'null::text' end;
  v_expr_rbm  := case when 'rbm'          = any(v_cols) then 's.rbm'          else 'null::text' end;
  v_expr_name := case when 'name'         = any(v_cols) then 's.name'         else 'null::text' end;
  v_order_stage := case when 'id' = any(v_cols) then 'order by s.idpel, s.id desc' else 'order by s.idpel' end;

  -- 3) Bangun ulang fungsi dengan fragmen yang sudah pasti dapat diselesaikan.
  execute format($fn$
create or replace function public.search_global_customers(
  p_query text default '',
  p_limit integer default 50,
  p_offset integer default 0
)
returns table(
  server_id uuid, id_pelanggan text, nama text, alamat text, tarif text, daya integer,
  no_hp text, status text, biller_id text, biller_name text, category text,
  bill_amount bigint, penalty_amount bigint, bill_period text, due_date date,
  is_paid boolean, latitude double precision, longitude double precision, rbm_code text,
  gardu text, tiang text
)
language plpgsql security definer stable set search_path=public
as $body$
declare
  v_role public.user_role;
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;
  select role into v_role from public.profiles where id = auth.uid();
  if v_role is null then
    raise exception 'Profile not found';
  end if;
  if p_limit < 1 or p_limit > 200 then
    raise exception 'Invalid page size';
  end if;
  if nullif(trim(coalesce(p_query, '')), '') is null then
    raise exception 'Search keyword required';
  end if;

  return query
  with assignment as (
    select distinct on (s.idpel)
      s.idpel, %1$s as username, %2$s as kode_petugas, %3$s as rbm, s.gardu, s.tiang, %4$s as name
    from public.customer_import_staging_v2 s
    %5$s
  ),
  latest_bill as (
    select distinct on (b.customer_id)
      b.customer_id, b.period, b.total_amount, b.penalty, b.status, b.category,
      b.due_date, b.biller_id, b.rbm_code
    from public.billings b
    order by b.customer_id, b.period desc, b.updated_at desc
  )
  select
    c.id,
    c.id_pelanggan,
    c.nama,
    c.alamat,
    c.tarif,
    c.daya,
    c.no_hp,
    c.status,
    coalesce(lb.biller_id, p.biller_id, a.username, a.kode_petugas),
    coalesce(pm.full_name, p.full_name, a.name),
    coalesce(lb.category, 'PREVENTIF'),
    coalesce((coalesce(lb.total_amount, 0) - coalesce(lb.penalty, 0))::bigint, 0),
    coalesce(lb.penalty, 0)::bigint,
    lb.period,
    lb.due_date,
    coalesce(lb.status = 'PAID', false),
    %6$s,
    %7$s,
    coalesce(lb.rbm_code, a.rbm),
    a.gardu,
    a.tiang
  from public.customers c
  left join assignment a on a.idpel = c.id_pelanggan
  left join latest_bill lb on lb.customer_id = c.id
  left join public.profiles p on p.biller_id = coalesce(lb.biller_id, a.username, a.kode_petugas)
  left join public.profiles pm on pm.biller_id = lb.biller_id
  -- CATATAN: setiap pola ILIKE di bawah memakai penanda wildcard GANDA karena badan fungsi
  -- dibangun lewat format() — penanda wildcard tunggal dibaca sebagai penanda format.
  where not exists (
    select 1
    from regexp_split_to_table(lower(trim(coalesce(p_query, ''))), '[[:space:],/]+') as tok
    where tok <> ''
      and not (
           c.id_pelanggan ilike '%%' || tok || '%%'
        or c.nama ilike '%%' || tok || '%%'
        or c.alamat ilike '%%' || tok || '%%'
        or coalesce(c.tarif, '') ilike '%%' || tok || '%%'
        or c.daya::text = tok
        or coalesce(a.rbm, '') ilike '%%' || tok || '%%'
        or coalesce(a.gardu, '') ilike '%%' || tok || '%%'
        or coalesce(a.tiang, '') ilike '%%' || tok || '%%'
        or coalesce(pm.full_name, p.full_name, a.name, '') ilike '%%' || tok || '%%'
      )
  )
  order by c.nama, c.id_pelanggan
  limit p_limit offset greatest(p_offset, 0);
end;
$body$;
$fn$,
    v_expr_user, v_expr_kode, v_expr_rbm, v_expr_name, v_order_stage, v_lat_expr, v_lon_expr);

  -- 4) SELF-CHECK: jalankan fungsi SEKALI sebagai sesi biller tiruan. Bila badan fungsi masih
  -- gagal (mis. kolom lain tidak ada), migrasi ini BERHENTI dengan pesan aslinya — bukan
  -- "Success" palsu yang membuat aplikasi tetap dilabeli "belum aktif di server".
  declare
    v_uid uuid;
    v_rows bigint;
    v_billers bigint;
    v_err text;
    v_state text;
  begin
    select p.id into v_uid
      from public.profiles p
     where upper(coalesce(p.role::text, '')) = 'BILLER'
       and coalesce(p.active, true)
     limit 1;

    if v_uid is null then
      raise notice 'phase_69: tidak ada profil BILLER aktif untuk self-check — dilewati';
    else
      perform set_config('request.jwt.claims', json_build_object('sub', v_uid)::text, true);
      begin
        select count(*), count(distinct x.biller_name) into v_rows, v_billers
          from public.search_global_customers('R1', 50, 0) x;
      exception when others then
        get stacked diagnostics v_err = message_text, v_state = returned_sqlstate;
        raise exception 'phase_69 GAGAL self-check: % (%)', v_err, v_state;
      end;
      raise notice 'phase_69 self-check OK: baris=% biller_berbeda=%', v_rows, v_billers;
    end if;
  end;
end
$phase69$;

revoke execute on function public.search_global_customers(text, integer, integer) from anon;
grant execute on function public.search_global_customers(text, integer, integer) to authenticated;

comment on function public.search_global_customers(text, integer, integer) is
  'Pencarian pelanggan lintas-biller (phase_68 + perbaikan skema PostGIS phase_69): medan IDPEL/nama/alamat/tarif/daya/RBM/gardu/tiang/nama biller, token AND. Kata kunci wajib diisi.';

-- --------------------------------------------------------------------------------------------
-- LAPORAN TATA LETAK (hasil query ini dapat disalin kembali): skema PostGIS yang dipakai dan
-- kolom staging yang benar-benar ada. Bila skema_geometry/st_y bernilai kosong, PostGIS belum
-- terpasang dan kolom latitude/longitude akan berisi NULL (pencarian tetap berfungsi).
-- --------------------------------------------------------------------------------------------
select
  (select n.nspname from pg_type t join pg_namespace n on n.oid = t.typnamespace
    where t.typname = 'geometry' and n.nspname not in ('pg_catalog','information_schema')
    order by (n.nspname = 'public') desc, n.nspname limit 1)                as skema_geometry,
  (select n.nspname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where p.proname = 'st_y' order by (n.nspname = 'public') desc, n.nspname limit 1) as skema_st_y,
  (select string_agg(column_name, ',' order by column_name)
     from information_schema.columns
    where table_schema = 'public' and table_name = 'customer_import_staging_v2') as kolom_staging,
  exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname = 'public' and p.proname = 'search_global_customers') as rpc_ada;
