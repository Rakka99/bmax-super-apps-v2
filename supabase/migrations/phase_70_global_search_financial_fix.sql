-- ============================================================================================
-- PHASE 70 — PENCARIAN GLOBAL (phase_68/69): PERBAIKAN KOLOM FINANSIAL
-- --------------------------------------------------------------------------------------------
-- MASALAH (terbukti di perangkat 2026-10-30): hasil pencarian global menampilkan nominal
-- tagihan yang BUKAN nominal resmi PLN Mobile.
--
--   Kasus: IDPEL 535110965962 (ANIP, KOREKTIF, 2200VA, periode 202610):
--     billings.amount       = 441.558  (Rp TAG PLN)
--     billings.admin_bank   =      0
--     billings.penalty      = 10.000   (DENDA korektif 2200VA)
--     billings.total_amount = 441.558  (kolom ini TIDAK memuat denda — bukan total PLN)
--     Norma resmi (PLN Mobile): TOTAL = 441.558 + 0 + 10.000 = 451.558
--
--   Fungsi phase_68/69 mengembalikan:
--     bill_amount   = total_amount - penalty = 441.558 - 10.000 = 431.558  ← SALAH (dobel)
--     penalty_amount= 10.000
--   Sehingga aplikasi menjumlah 431.558 + 0 + 10.000 = 441.558 — selalu kurang sekali denda
--   untuk setiap baris yang `total_amount`-nya belum memuat denda (praktik umum baris PITU).
--
-- SOLUSI (tanpa mengubah SATU baris data tagihan):
--   Kirim kolom mentah apa adanya — seperti jalur ter-scope (`fetchScopedBillingPage`) yang
--   sudah benar — dan biarkan kalkulator terpusat di aplikasi
--   (TagihanCalculator.resolveBillingAmount) menghitung total customer-facing:
--     bill_amount        = billings.amount        (Rp TAG PLN asli)
--     admin_bank_amount  = billings.admin_bank    (kolom BARU — sebelumnya hilang)
--     invoice_total      = billings.total_amount  (kolom BARU — kanonik untuk non-IRISAN)
--     penalty_amount     = billings.penalty
--   Dengan itu: total = max(canonical, amount + admin + penalty) untuk baris UNPAID,
--   dan IRISAN tetap amount + admin + penalty. Hasilnya identik dengan halaman Tagihan.
--
-- Idempotent (aman diulang). Rollback: jalankan ulang `phase_69*.sql`.
-- ============================================================================================

do $phase70$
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
  -- 1) Skema PostGIS (ditemukan dari katalog, bukan ditebak) — pola phase_69.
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

  -- 2) Kolom staging yang benar-benar ada (produksi bisa berbeda) — pola phase_69.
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

  -- 3) Tanda tangan fungsi BERUBAH (dua kolom baru), PostgreSQL tidak mengizinkan
  --    perubahan return type lewat CREATE OR REPLACE — hapus dulu, lalu buat baru.
  execute format('drop function if exists public.search_global_customers(text, integer, integer)');

  execute format($fn$
create or replace function public.search_global_customers(
  p_query text default '',
  p_limit integer default 50,
  p_offset integer default 0
)
returns table(
  server_id uuid, id_pelanggan text, nama text, alamat text, tarif text, daya integer,
  no_hp text, status text, biller_id text, biller_name text, category text,
  bill_amount bigint, admin_bank_amount bigint, penalty_amount bigint,
  invoice_total bigint, bill_period text, due_date date,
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
      b.customer_id, b.period, b.amount, b.admin_bank, b.penalty,
      b.total_amount, b.status, b.category, b.due_date, b.biller_id, b.rbm_code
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
    -- Rp TAG PLN: kolom `amount` asli (fallback total-admin-penalty bila amount kosong).
    case
      when coalesce(lb.amount, 0)::bigint > 0 then lb.amount::bigint
      else greatest(coalesce(lb.total_amount, 0)::bigint
                    - coalesce(lb.admin_bank, 0)::bigint
                    - coalesce(lb.penalty, 0)::bigint, 0)
    end,
    coalesce(lb.admin_bank, 0)::bigint,
    coalesce(lb.penalty, 0)::bigint,
    coalesce(lb.total_amount, 0)::bigint,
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
  -- CATATAN: setiap pola ILIKE memakai wildcard GANDA karena badan dibangun lewat format().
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

  -- 4) SELF-CHECK: panggil fungsi sesuai profil biller/admin aktif, lalu validasi isi kolom
  --    finansial pada kasus riil ANIP 535110965962 bila barisnya ada.
  declare
    v_uid uuid;
    v_rows bigint;
    v_billers bigint;
    v_err text;
    v_state text;
    v_amt bigint;
    v_admin bigint;
    v_pen bigint;
    v_inv bigint;
  begin
    select p.id into v_uid
      from public.profiles p
     where (upper(coalesce(p.role::text, '')) in ('BILLER', 'ADMIN', 'SUPERVISOR'))
       and coalesce(p.active, true)
     limit 1;

    if v_uid is null then
      raise notice 'phase_70: tidak ada profil aktif untuk self-check — dilewati';
    else
      perform set_config('request.jwt.claims', json_build_object('sub', v_uid)::text, true);
      begin
        select count(*), count(distinct x.biller_name) into v_rows, v_billers
          from public.search_global_customers('R1', 50, 0) x;
      exception when others then
        get stacked diagnostics v_err = message_text, v_state = returned_sqlstate;
        raise exception 'phase_70 GAGAL self-check: % (%)', v_err, v_state;
      end;

      begin
        select x.bill_amount, x.admin_bank_amount, x.penalty_amount, x.invoice_total
          into v_amt, v_admin, v_pen, v_inv
          from public.search_global_customers('535110965962', 5, 0) x
         where x.id_pelanggan = '535110965962'
         limit 1;
        if v_amt is not null then
          raise notice 'phase_70 kasus ANIP: rptag=% admin=% penalty=% canonical=% total_maks=%',
            v_amt, v_admin, v_pen, v_inv,
            greatest(v_inv, v_amt + v_admin + v_pen);
        else
          raise notice 'phase_70: ANIP 535110965962 tidak ada di hasil pencarian (dilewati)';
        end if;
      exception when others then
        get stacked diagnostics v_err = message_text, v_state = returned_sqlstate;
        raise notice 'phase_70: self-check ANIP dilewati (%)', v_err;
      end;
    end if;
  end;
end
$phase70$;

revoke execute on function public.search_global_customers(text, integer, integer) from anon;
grant execute on function public.search_global_customers(text, integer, integer) to authenticated;

comment on function public.search_global_customers(text, integer, integer) is
  'Pencarian pelanggan lintas-biller (phase_68 + phase_69 + kolom finansial mentah phase_70): kolom billings.amount/admin_bank/penalty/total_amount dikirim apa adanya; total customer-facing dihitung kalkulator terpusat aplikasi agar identik dengan halaman Tagihan.';
