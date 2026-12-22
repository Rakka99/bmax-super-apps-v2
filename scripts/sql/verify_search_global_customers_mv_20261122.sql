-- ============================================================================
-- verify_search_global_customers_mv_20261122.sql
--
-- Membandingkan hasil fungsi lama `search_global_customers` (live tables)
-- dengan prototipe baru yang membaca snapshot `customer_search_mv`.
--
-- Dijalankan dalam satu transaksi REPEATABLE READ agar kedua sisi melihat
-- snapshot data yang sama. Temp table `verify_customer_search` dibangun dari
-- definisi MV yang sama, sehingga perbedaan staleness MV tidak ikut terukur.
-- ============================================================================

\set ON_ERROR_STOP on
\pset pager off
\timing on

begin isolation level repeatable read;

create temp table verify_customer_search as
with assignment as (
  select distinct on (s.idpel)
    s.idpel, s.username as username, s.kode_petugas as kode_petugas,
    s.rbm as rbm, s.gardu, s.tiang, s.name as name
  from public.customer_import_staging_v2 s
  order by s.idpel, s.id desc
),
latest_bill as (
  select distinct on (b.customer_id)
    b.customer_id, b.period, b.amount, b.admin_bank, b.penalty,
    b.total_amount, b.status, b.category, b.due_date, b.biller_id, b.rbm_code
  from public.billings b
  order by b.customer_id, b.period desc, b.updated_at desc
)
select
  c.id as server_id,
  c.id_pelanggan,
  c.nama,
  c.alamat,
  c.tarif,
  c.daya,
  c.no_hp,
  c.status,
  coalesce(lb.biller_id, p.biller_id, a.username, a.kode_petugas) as biller_id,
  coalesce(pm.full_name, p.full_name, a.name) as biller_name,
  coalesce(lb.category, 'PREVENTIF') as category,
  case
    when coalesce(lb.amount, 0)::bigint > 0 then lb.amount::bigint
    else greatest(coalesce(lb.total_amount, 0)::bigint
                  - coalesce(lb.admin_bank, 0)::bigint
                  - coalesce(lb.penalty, 0)::bigint, 0)
  end as bill_amount,
  coalesce(lb.admin_bank, 0)::bigint as admin_bank_amount,
  coalesce(lb.penalty, 0)::bigint as penalty_amount,
  coalesce(lb.total_amount, 0)::bigint as invoice_total,
  lb.period as bill_period,
  lb.due_date,
  coalesce(lb.status = 'PAID', false) as is_paid,
  c.koordinat,
  coalesce(lb.rbm_code, a.rbm) as rbm_code,
  a.gardu,
  a.tiang,
  coalesce(c.ulp_id, public.ulp_legacy_id()) as scope_ulp_id,
  lower(concat_ws(' ',
    c.id_pelanggan,
    c.nama,
    c.alamat,
    coalesce(c.tarif, ''),
    coalesce(a.rbm, ''),
    coalesce(a.gardu, ''),
    coalesce(a.tiang, ''),
    coalesce(pm.full_name, p.full_name, a.name, '')
  )) as search_text,
  c.daya::text as daya_text
from public.customers c
left join assignment a on a.idpel = c.id_pelanggan
left join latest_bill lb on lb.customer_id = c.id
left join public.profiles p on p.biller_id = coalesce(lb.biller_id, a.username, a.kode_petugas)
left join public.profiles pm on pm.biller_id = lb.biller_id;

create or replace function pg_temp.verify_new_search(
  p_query text,
  p_role text,
  p_scope text,
  p_limit integer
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
as $function$
declare
  v_tokens text[];
  v_token text;
  v_filter text := '';
  v_sql text;
begin
  v_tokens := regexp_split_to_array(lower(trim(coalesce(p_query, ''))), '[[:space:],/]+');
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
      m.server_id, m.id_pelanggan, m.nama, m.alamat, m.tarif, m.daya,
      m.no_hp, m.status, m.biller_id, m.biller_name, m.category,
      m.bill_amount, m.admin_bank_amount, m.penalty_amount, m.invoice_total,
      m.bill_period, m.due_date, m.is_paid,
      case when m.koordinat is not null then extensions.st_y(m.koordinat::extensions.geometry) end as latitude,
      case when m.koordinat is not null then extensions.st_x(m.koordinat::extensions.geometry) end as longitude,
      m.rbm_code, m.gardu, m.tiang
    from pg_temp.verify_customer_search m
    where ($1::text = 'BILLER' or $2::text is null or m.scope_ulp_id = $2::text)
      %s
    order by m.nama, m.id_pelanggan
    limit $3
  $sql$, v_filter);

  return query execute v_sql using p_role, p_scope, p_limit;
end;
$function$;

-- 1) ADMIN tanpa ULP scope (lihat semua).
select set_config('request.jwt.claims', '{"sub":"0a873d03-4e04-4b22-bf2a-94cf15b7f3d8","role":"authenticated"}', true);

with q(q) as (values
  ('siti'), ('53511'), ('R1'), ('900'), ('SUMEDANG'),
  ('budi santoso'), ('zzzznotfound'), ('R1 900'), ('53511.aap'), ('jl. raya')
)
select q,
       (select md5(string_agg(row_to_json(t)::text, '|' order by t.nama, t.id_pelanggan))
          from public.search_global_customers(q, 200, 0) t) as old_hash,
       (select md5(string_agg(row_to_json(t)::text, '|' order by t.nama, t.id_pelanggan))
          from pg_temp.verify_new_search(q, 'ADMIN', null, 200) t) as new_hash
from q;

-- 2) ADMIN dengan ULP scope c7c2bd75-43e7-418b-b999-2ef873883def.
select set_config('request.jwt.claims', '{"sub":"18552ac2-27da-4cf0-9f4a-d75cb32cec18","role":"authenticated"}', true);

with q(q) as (values
  ('siti'), ('53511'), ('R1'), ('900'), ('SUMEDANG'),
  ('budi santoso'), ('zzzznotfound'), ('R1 900'), ('53511.aap'), ('jl. raya')
)
select q,
       (select md5(string_agg(row_to_json(t)::text, '|' order by t.nama, t.id_pelanggan))
          from public.search_global_customers(q, 200, 0) t) as old_hash,
       (select md5(string_agg(row_to_json(t)::text, '|' order by t.nama, t.id_pelanggan))
          from pg_temp.verify_new_search(q, 'ADMIN', 'c7c2bd75-43e7-418b-b999-2ef873883def', 200) t) as new_hash
from q;

-- 3) BILLER (bypass scope).
select set_config('request.jwt.claims', '{"sub":"bb3f79a3-3f19-4277-b6f7-d577a18594c5","role":"authenticated"}', true);

with q(q) as (values
  ('siti'), ('53511'), ('R1'), ('900'), ('SUMEDANG'),
  ('budi santoso'), ('zzzznotfound'), ('R1 900'), ('53511.aap'), ('jl. raya')
)
select q,
       (select md5(string_agg(row_to_json(t)::text, '|' order by t.nama, t.id_pelanggan))
          from public.search_global_customers(q, 200, 0) t) as old_hash,
       (select md5(string_agg(row_to_json(t)::text, '|' order by t.nama, t.id_pelanggan))
          from pg_temp.verify_new_search(q, 'BILLER', null, 200) t) as new_hash
from q;

rollback;
