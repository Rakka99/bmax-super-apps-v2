-- ============================================================================
-- optimize_search_global_customers_20261122.sql
--
-- Masalah:
--   `search_global_customers` dipanggil ~12.653 kali/hari dengan mean 4,2 detik
--   (total ~14,9 jam eksekusi/hari) dan menulis ~686 GB temp file. Fungsi lama
--   mematerialisasi SELURUH `customer_import_staging_v2` (199k baris) dan
--   `billings` (288k baris) lewat CTE `DISTINCT ON`, lalu baru memfilter.
--
-- Solusi:
--   1) Snapshot pencarian `public.customer_search_mv` (199.001 baris, 119 MB)
--      berisi customer + assignment terakhir + billing terakhir + nama biller.
--   2) Indeks GIN trigram pada `search_text`, B-tree pada
--      `(scope_ulp_id, nama, id_pelanggan)`, `(nama, id_pelanggan)`, dan
--      `daya_text`.
--   3) Fungsi baru membangun predikat token secara dinamis dengan literal
--      konstan, sehingga GIN trigram dipakai (0,2-15 ms per pencarian).
--   4) Refresh CONCURRENTLY tiap 2 menit lewat pg_cron
--      `refresh-customer-search-mv`.
--
-- Kesetaraan semantik sudah diuji di
-- `scripts/sql/verify_search_global_customers_mv_20261122.sql`:
-- 10 query x 3 peran (ADMIN tanpa scope, ADMIN dengan scope, BILLER)
-- menghasilkan hash hasil identik dengan fungsi lama.
-- ============================================================================

\set ON_ERROR_STOP on
\pset pager off

begin;

-- 1. Backup definisi fungsi lama.
create table if not exists public.search_global_customers_backup_20261122 (
  captured_at timestamptz not null default now(),
  function_def text not null
);

insert into public.search_global_customers_backup_20261122 (function_def)
select pg_get_functiondef(p.oid)
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.proname = 'search_global_customers';

-- 2. Fungsi baru: baca snapshot MV, predikat token sebagai literal konstan.
create or replace function public.search_global_customers(
  p_query text default '',
  p_limit integer default 50,
  p_offset integer default 0
)
returns table(
  server_id uuid,
  id_pelanggan text,
  nama text,
  alamat text,
  tarif text,
  daya integer,
  no_hp text,
  status text,
  biller_id text,
  biller_name text,
  category text,
  bill_amount bigint,
  admin_bank_amount bigint,
  penalty_amount bigint,
  invoice_total bigint,
  bill_period text,
  due_date date,
  is_paid boolean,
  latitude double precision,
  longitude double precision,
  rbm_code text,
  gardu text,
  tiang text
)
language plpgsql
stable
security definer
set search_path to 'public'
as $function$
declare
  v_role public.user_role;
  v_scope text := public.current_admin_ulp_scope();
  v_tokens text[];
  v_token text;
  v_filter text := '';
  v_sql text;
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

  -- Tokenisasi sama persis dengan fungsi lama.
  v_tokens := regexp_split_to_array(
    lower(trim(coalesce(p_query, ''))),
    '[[:space:],/]+'
  );

  -- Setiap token harus cocok dengan search_text (ILIKE substring) ATAU
  -- daya_text (exact). Literal konstan agar GIN trigram bisa dipakai.
  foreach v_token in array v_tokens loop
    if v_token <> '' then
      v_filter := v_filter || format(
        ' and (m.search_text like %L or m.daya_text = %L)',
        '%' || v_token || '%',
        v_token
      );
    end if;
  end loop;

  v_sql := format($sql$
    select
      m.server_id,
      m.id_pelanggan,
      m.nama,
      m.alamat,
      m.tarif,
      m.daya,
      m.no_hp,
      m.status,
      m.biller_id,
      m.biller_name,
      m.category,
      m.bill_amount,
      m.admin_bank_amount,
      m.penalty_amount,
      m.invoice_total,
      m.bill_period,
      m.due_date,
      m.is_paid,
      case when m.koordinat is not null
           then extensions.st_y(m.koordinat::extensions.geometry) end,
      case when m.koordinat is not null
           then extensions.st_x(m.koordinat::extensions.geometry) end,
      m.rbm_code,
      m.gardu,
      m.tiang
    from public.customer_search_mv m
    where ($1::text = 'BILLER' or $2::text is null or m.scope_ulp_id = $2::text)
      %s
    order by m.nama, m.id_pelanggan
    limit $3 offset $4
  $sql$, v_filter);

  return query execute v_sql
    using v_role::text, v_scope, p_limit, greatest(p_offset, 0);
end;
$function$;

comment on function public.search_global_customers(text, integer, integer) is
  'Pencarian pelanggan lintas-biller dari snapshot customer_search_mv (refresh 2 menit). Semantik token sama dengan versi live-table: substring pada id_pelanggan/nama/alamat/tarif/rbm/gardu/tiang/nama biller, exact pada daya.';

-- 3. MV hanya boleh dibaca lewat fungsi SECURITY DEFINER.
revoke all on public.customer_search_mv from anon, authenticated;
grant select on public.customer_search_mv to service_role;

-- 4. Jadwalkan refresh CONCURRENTLY tiap 2 menit.
do $do$
declare
  v_jobid bigint;
begin
  select jobid into v_jobid
  from cron.job
  where jobname = 'refresh-customer-search-mv';

  if v_jobid is not null then
    perform cron.unschedule(v_jobid);
  end if;
end
$do$;

select cron.schedule(
  'refresh-customer-search-mv',
  '*/2 * * * *',
  'refresh materialized view concurrently public.customer_search_mv'
);

commit;

-- 5. Verifikasi.
select jobid, jobname, schedule, active
from cron.job
where jobname = 'refresh-customer-search-mv';

select matviewname, matviewowner, ispopulated
from pg_matviews
where matviewname = 'customer_search_mv';

select grantee, privilege_type
from information_schema.role_table_grants
where table_schema = 'public'
  and table_name = 'customer_search_mv'
order by grantee, privilege_type;
