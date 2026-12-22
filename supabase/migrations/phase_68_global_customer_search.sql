-- ============================================================================================
-- PHASE 68 — PENCARIAN PELANGGAN GLOBAL (SEMUA BILLER)
-- --------------------------------------------------------------------------------------------
-- MASALAH: RPC `search_operational_customers` (phase_7) dan seluruh SELECT langsung ke
-- `public.customers` membatasi baris ke scope biller yang login. Akibatnya kotak pencarian di
-- menu Info Pelanggan / Tagihan hanya bisa menemukan pelanggan milik biller itu sendiri, padahal
-- biller perlu mencari IDPEL / nama / kode RBM / gardu / tiang / tarif-daya milik biller lain
-- (mis. pelanggan yang dibayar di lokasi berbeda).
--
-- SOLUSI: satu fungsi SECURITY DEFINER yang menjalankan pencarian TANPA filter biller, memakai
-- medan pencarian yang SAMA dengan aturan di aplikasi (CustomerSearchFilter):
--   ID pelanggan, nama, alamat, tarif, daya, kode RBM, gardu, tiang, dan nama biller.
-- Token dipisah spasi/koma/garis miring dan digabung AND, sehingga "R1/450" menemukan tarif R1
-- dengan daya 450, dan "JLSC SAAKKGB" menemukan pelanggan yang gardu + RBM-nya cocok.
--
-- Scope TIDAK berubah untuk daftar biasa: halaman daftar/total operasional tetap memakai jalur
-- ter-scope seperti sebelumnya. Yang dilepas hanya pencarian (dipicu kata kunci), sesuai
-- permintaan biller. Baris tetap milik data pelanggan yang sah (bukan data karangan) dan fungsi
-- hanya bisa dipanggil sesi terautentikasi.
-- ============================================================================================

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
as $$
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
  -- Kata kunci WAJIB: fungsi ini tidak pernah dipakai untuk "daftar semua pelanggan".
  if nullif(trim(coalesce(p_query, '')), '') is null then
    raise exception 'Search keyword required';
  end if;

  return query
  with assignment as (
    select distinct on (s.idpel)
      s.idpel, s.username, s.kode_petugas, s.rbm, s.gardu, s.tiang, s.name
    from public.customer_import_staging_v2 s
    order by s.idpel, s.id desc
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
    case when c.koordinat is not null then st_y(c.koordinat::geometry) end,
    case when c.koordinat is not null then st_x(c.koordinat::geometry) end,
    coalesce(lb.rbm_code, a.rbm),
    a.gardu,
    a.tiang
  from public.customers c
  left join assignment a on a.idpel = c.id_pelanggan
  left join latest_bill lb on lb.customer_id = c.id
  left join public.profiles p on p.biller_id = coalesce(lb.biller_id, a.username, a.kode_petugas)
  left join public.profiles pm on pm.biller_id = lb.biller_id
  -- Semua token harus cocok pada salah satu medan (AND antar token, OR antar medan).
  where not exists (
    select 1
    from regexp_split_to_table(lower(trim(coalesce(p_query, ''))), '[[:space:],/]+') as tok
    where tok <> ''
      and not (
           c.id_pelanggan ilike '%' || tok || '%'
        or c.nama ilike '%' || tok || '%'
        or c.alamat ilike '%' || tok || '%'
        or coalesce(c.tarif, '') ilike '%' || tok || '%'
        or c.daya::text = tok
        or coalesce(a.rbm, '') ilike '%' || tok || '%'
        or coalesce(a.gardu, '') ilike '%' || tok || '%'
        or coalesce(a.tiang, '') ilike '%' || tok || '%'
        or coalesce(pm.full_name, p.full_name, a.name, '') ilike '%' || tok || '%'
      )
  )
  order by c.nama, c.id_pelanggan
  limit p_limit offset greatest(p_offset, 0);
end;
$$;

revoke execute on function public.search_global_customers(text, integer, integer) from anon;
grant execute on function public.search_global_customers(text, integer, integer) to authenticated;

comment on function public.search_global_customers(text, integer, integer) is
  'Pencarian pelanggan lintas-biller (phase_68): medan IDPEL/nama/alamat/tarif/daya/RBM/gardu/tiang/nama biller, token AND. Kata kunci wajib diisi.';
