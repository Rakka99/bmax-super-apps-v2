-- Phase 124a: ULP isolation core helpers + customer search RPCs
-- Scope:
--   * Only active global ADMIN (ulp_id NULL/blank) may cross ULP.
--   * ADMIN/SUPERVISOR with ULP are scoped to their ULP (legacy NULL ulp = SUMEDANG-KOTA).
--   * SUPERVISOR without ULP is denied (sentinel FORBIDDEN_ULP_SCOPE).
--   * BILLER: valid active biller mapping only, own biller, shared RBM SAKOTA% hidden.
-- Additive / rollback-safe (function replace only). No business data changes.

-- ---------------------------------------------------------------------------
-- 1. Strict active helper cleanup + global admin helper
-- ---------------------------------------------------------------------------
create or replace function public.current_profile_role()
returns text
language sql
stable
security definer
set search_path to ''
as $function$
  select p.role::text from public.profiles p
  where p.id = (select auth.uid()) and p.active = true
  limit 1
$function$;

create or replace function public.current_profile_ulp_id()
returns text
language sql
stable
security definer
set search_path to ''
as $function$
  select p.ulp_id from public.profiles p
  where p.id = (select auth.uid()) and p.active = true
  limit 1
$function$;

create or replace function public.current_profile_biller_id()
returns text
language sql
stable
security definer
set search_path to ''
as $function$
  select p.biller_id from public.profiles p
  where p.id = (select auth.uid()) and p.active = true and p.role::text = 'BILLER'
  limit 1
$function$;

create or replace function public.is_global_admin()
returns boolean
language sql
stable
security definer
set search_path to ''
as $function$
  select exists (
    select 1
    from public.profiles p
    where p.id = (select auth.uid())
      and p.active = true
      and p.role::text = 'ADMIN'
      and nullif(btrim(coalesce(p.ulp_id::text, '')), '') is null
  )
$function$;

-- NULL only for an active global ADMIN. Every other caller (scoped ADMIN,
-- scoped SUPERVISOR, SUPERVISOR without ULP, inactive/missing profile) gets a
-- non-null value, so legacy `scope IS NULL` branches can no longer go global.
create or replace function public.current_admin_ulp_scope()
returns text
language sql
stable
security definer
set search_path to ''
as $function$
  select case
    when not exists (
      select 1 from public.profiles p where p.id = (select auth.uid())
    ) then '__FORBIDDEN_ULP_SCOPE__'
    else (
      select case
        when p.active is distinct from true then '__FORBIDDEN_ULP_SCOPE__'
        when p.role::text = 'ADMIN'
             and nullif(btrim(coalesce(p.ulp_id::text, '')), '') is null then null
        when p.role::text in ('ADMIN', 'SUPERVISOR')
             and nullif(btrim(coalesce(p.ulp_id::text, '')), '') is not null then p.ulp_id::text
        else '__FORBIDDEN_ULP_SCOPE__'
      end
      from public.profiles p
      where p.id = (select auth.uid())
      limit 1
    )
  end
$function$;

create or replace function public.admin_assert_access(p_allow_supervisor boolean default false)
returns text
language plpgsql
stable
security definer
set search_path to 'public', 'pg_temp'
as $function$
declare
    v_uid  uuid := auth.uid();
    v_role text;
    v_ulp  text;
begin
    if v_uid is null then
        raise exception 'AUTH_REQUIRED' using errcode = '42501';
    end if;

    select upper(coalesce(p.role::text, '')),
           nullif(btrim(coalesce(p.ulp_id::text, '')), '')
      into v_role, v_ulp
    from public.profiles p
    where p.id = v_uid and p.active = true
    limit 1;

    if v_role = 'ADMIN' then
        return v_role;
    end if;
    if p_allow_supervisor and v_role = 'SUPERVISOR' then
        if v_ulp is null then
            raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
        end if;
        return v_role;
    end if;

    raise exception 'FORBIDDEN_NOT_ADMIN' using errcode = '42501';
end $function$;

-- ---------------------------------------------------------------------------
-- 2. search_global_customers: scope MV by ULP + biller ownership
-- ---------------------------------------------------------------------------
create or replace function public.search_global_customers(p_query text default ''::text, p_limit integer default 50, p_offset integer default 0)
returns table(server_id uuid, id_pelanggan text, nama text, alamat text, tarif text, daya integer, no_hp text, status text, biller_id text, biller_name text, category text, bill_amount bigint, admin_bank_amount bigint, penalty_amount bigint, invoice_total bigint, bill_period text, due_date date, is_paid boolean, latitude double precision, longitude double precision, rbm_code text, gardu text, tiang text)
language plpgsql
stable
security definer
set search_path to 'public'
as $function$
declare
  v_role   text;
  v_scope  text;
  v_biller text;
  v_tokens text[];
  v_token  text;
  v_filter text := '';
  v_sql    text;
begin
  if auth.uid() is null then
    raise exception 'AUTH_REQUIRED';
  end if;

  select p.role::text into v_role
  from public.profiles p
  where p.id = auth.uid() and p.active = true
  limit 1;

  if v_role is null then
    raise exception 'FORBIDDEN_INACTIVE_OR_MISSING_PROFILE';
  end if;

  if p_limit is null or p_limit < 1 or p_limit > 200 then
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

  -- Setiap token harus cocok dengan search_text (literal ILIKE substring) ATAU
  -- daya_text (exact). Literal konstan agar GIN trigram tetap dipakai.
  foreach v_token in array v_tokens loop
    if v_token <> '' then
      v_filter := v_filter || format(
        ' and (m.search_text like %L or m.daya_text = %L)',
        '%' || v_token || '%',
        v_token
      );
    end if;
  end loop;

  if v_role in ('ADMIN', 'SUPERVISOR') then
    if public.is_global_admin() then
      v_scope := null; -- global admin: semua ULP
    else
      v_scope := nullif(btrim(coalesce(public.current_profile_ulp_id(), '')), '');
      if v_scope is null then
        raise exception 'FORBIDDEN_ULP_SCOPE';
      end if;
      v_filter := v_filter || format(' and m.scope_ulp_id = %L', v_scope);
    end if;
  elsif v_role = 'BILLER' then
    v_biller := nullif(btrim(coalesce(private.current_user_biller_id(), '')), '');
    if v_biller is null then
      raise exception 'FORBIDDEN';
    end if;
    v_scope := nullif(btrim(coalesce(public.current_profile_ulp_id(), '')), '');
    v_filter := v_filter || format(
      ' and lower(btrim(m.biller_id)) = lower(btrim(%L)) and not public.is_shared_supervisor_rbm(m.rbm_code)',
      v_biller
    );
    if v_scope is not null then
      v_filter := v_filter || format(' and m.scope_ulp_id = %L', v_scope);
    end if;
  else
    raise exception 'FORBIDDEN';
  end if;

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
    where true
      %s
    order by m.nama, m.id_pelanggan
    limit $1 offset $2
  $sql$, v_filter);

  return query execute v_sql using p_limit, greatest(coalesce(p_offset, 0), 0);
end;
$function$;

-- ---------------------------------------------------------------------------
-- 3. app_list_customer_info
-- ---------------------------------------------------------------------------
create or replace function public.app_list_customer_info(p_query text default ''::text, p_limit integer default 50, p_offset integer default 0)
returns table(idpel text, name text, address text, no_meter text, gardu_tiang text, tariff_daya text, rbm text, wilker_biller text, status text, latitude double precision, longitude double precision)
language sql
stable
security definer
set search_path to ''
as $function$
with me as (
  select
    upper(coalesce(public.current_profile_role(), '')) as role,
    public.current_profile_ulp_id() as ulp_id,
    private.current_user_biller_id() as biller_id,
    public.is_global_admin() as global_admin
),
topo as (
  select distinct on (s.idpel)
    s.idpel, s.gardu, s.tiang, s.rbm, s.nama_bil, s.username, s.kode_petugas
  from public.customer_import_staging_v2 s
  order by s.idpel, s.id desc
),
pd as (
  select distinct on (m.idpel)
    m.idpel, m.latitude, m.longitude, m.rbm, m.gardu, m.tiang, m.biller_id, m.ulp_id
  from public.pdil_customer_master m
  order by m.idpel, m.updated_at desc nulls last, m.id desc
)
select
  c.id_pelanggan,
  c.nama,
  c.alamat,
  '-'::text,
  coalesce(nullif(trim(concat_ws(' ', coalesce(pd.gardu, topo.gardu), coalesce(pd.tiang, topo.tiang))), ''), '-'),
  trim(concat_ws(' / ', nullif(c.tarif, ''), case when c.daya is not null then c.daya::text end)),
  coalesce(nullif(trim(c.rbm_code), ''), nullif(trim(pd.rbm), ''), nullif(trim(topo.rbm), ''), '-'),
  coalesce(nullif(trim(b.name), ''), nullif(trim(topo.nama_bil), ''), nullif(trim(c.biller_id), ''), '-'),
  coalesce(c.status, 'ACTIVE'),
  coalesce(pd.latitude, case when c.koordinat is not null then extensions.st_y(c.koordinat::extensions.geometry) end),
  coalesce(pd.longitude, case when c.koordinat is not null then extensions.st_x(c.koordinat::extensions.geometry) end)
from public.customers c
cross join me u
left join topo on lower(trim(topo.idpel)) = lower(trim(c.id_pelanggan))
left join pd on lower(trim(pd.idpel)) = lower(trim(c.id_pelanggan))
left join public.billers b on lower(trim(b.username)) = lower(trim(c.biller_id))
where u.role <> ''
  and (
    u.global_admin
    or (u.role in ('ADMIN', 'SUPERVISOR')
        and u.ulp_id is not null
        and coalesce(c.ulp_id, public.ulp_legacy_id()) = u.ulp_id)
    or (u.role = 'BILLER'
        and u.biller_id is not null
        and lower(trim(c.biller_id)) = lower(trim(u.biller_id))
        and not public.is_shared_supervisor_rbm(c.rbm_code))
  )
  and (
    nullif(trim(coalesce(p_query, '')), '') is null
    or c.id_pelanggan ilike '%' || trim(p_query) || '%'
    or c.nama ilike '%' || trim(p_query) || '%'
    or c.alamat ilike '%' || trim(p_query) || '%'
    or coalesce(c.rbm_code, '') ilike '%' || trim(p_query) || '%'
  )
order by c.nama, c.id_pelanggan
limit greatest(least(coalesce(p_limit, 50), 100), 1)
offset greatest(coalesce(p_offset, 0), 0)
$function$;

-- ---------------------------------------------------------------------------
-- 4. get_nearby_customers
-- ---------------------------------------------------------------------------
create or replace function public.get_nearby_customers(lat double precision, lng double precision, radius_meters double precision)
returns setof customers
language plpgsql
security definer
set search_path to ''
as $function$
declare
  v_role   text;
  v_biller text;
  v_ulp    text;
  v_global boolean;
begin
  if (select auth.uid()) is null then
    raise exception 'AUTH_REQUIRED';
  end if;

  if lat is null or lng is null or lat < -90 or lat > 90
     or lng < -180 or lng > 180
     or radius_meters is null or radius_meters <= 0 or radius_meters > 100000 then
    raise exception 'INVALID_GEO_QUERY';
  end if;

  select upper(coalesce(p.role::text, '')),
         nullif(btrim(coalesce(p.ulp_id::text, '')), '')
    into v_role, v_ulp
  from public.profiles p
  where p.id = (select auth.uid()) and p.active = true
  limit 1;

  if v_role is null then
    raise exception 'FORBIDDEN_INACTIVE_OR_MISSING_PROFILE';
  end if;

  v_global := public.is_global_admin();

  if v_role not in ('ADMIN', 'SUPERVISOR') then
    if v_role = 'BILLER' then
      v_biller := private.current_user_biller_id();
      if v_biller is null then
        raise exception 'FORBIDDEN';
      end if;
    else
      raise exception 'FORBIDDEN';
    end if;
  elsif not v_global and v_ulp is null then
    raise exception 'FORBIDDEN_ULP_SCOPE';
  end if;

  return query
  select c.*
  from public.customers c
  where extensions.st_dwithin(
          c.koordinat,
          extensions.st_point(lng, lat)::extensions.geography,
          radius_meters
        )
    and (
      v_global
      or (v_role in ('ADMIN', 'SUPERVISOR')
          and coalesce(c.ulp_id, public.ulp_legacy_id()) = v_ulp)
      or (v_role = 'BILLER'
          and lower(trim(c.biller_id)) = lower(trim(v_biller))
          and not public.is_shared_supervisor_rbm(c.rbm_code))
    );
end;
$function$;

-- ---------------------------------------------------------------------------
-- 5. get_customer_change_history
-- ---------------------------------------------------------------------------
create or replace function public.get_customer_change_history(p_customer_id text, p_limit integer default 50)
returns setof customer_change_history
language sql
security definer
set search_path to 'public'
as $function$
  select h.*
  from public.customer_change_history h
  where h.customer_id = p_customer_id
    and (
      public.is_global_admin()
      or (upper(coalesce(public.current_profile_role(), '')) in ('ADMIN', 'SUPERVISOR')
          and public.current_profile_ulp_id() is not null
          and exists (
            select 1 from public.customers c
            where c.id_pelanggan = h.customer_id
              and coalesce(c.ulp_id, public.ulp_legacy_id()) = public.current_profile_ulp_id()
          ))
      or (private.current_user_biller_id() is not null
          and exists (
            select 1 from public.customers c
            where c.id_pelanggan = h.customer_id
              and lower(trim(c.biller_id)) = lower(trim(private.current_user_biller_id()))
              and not public.is_shared_supervisor_rbm(c.rbm_code)
          ))
      or h.changed_by = auth.uid()
    )
  order by h.created_at desc
  limit least(greatest(coalesce(p_limit, 50), 1), 200)
$function$;

-- ---------------------------------------------------------------------------
-- 6. Privileges: never executable by anon/PUBLIC, available to authenticated
-- ---------------------------------------------------------------------------
revoke all on function public.is_global_admin() from public, anon;
grant execute on function public.is_global_admin() to authenticated;

revoke all on function public.search_global_customers(text, integer, integer) from public, anon;
grant execute on function public.search_global_customers(text, integer, integer) to authenticated;

revoke all on function public.app_list_customer_info(text, integer, integer) from public, anon;
grant execute on function public.app_list_customer_info(text, integer, integer) to authenticated;

revoke all on function public.get_nearby_customers(double precision, double precision, double precision) from public, anon;
grant execute on function public.get_nearby_customers(double precision, double precision, double precision) to authenticated;

revoke all on function public.get_customer_change_history(text, integer) from public, anon;
grant execute on function public.get_customer_change_history(text, integer) to authenticated;

notify pgrst, 'reload schema';
