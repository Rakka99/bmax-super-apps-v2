-- Phase 124e: RPC pencarian IDPEL topologi (gardu/tiang) dengan scope manual.
-- Latar belakang: di bawah RLS, operator ILIKE (~~*) bukan leakproof sehingga planner
-- tidak dapat memakai GIN trigram index customer_import_staging_v2 (terbukti seq scan
-- 202.771 baris, 0,4-0,6 dtk per ketikan). RPC SECURITY DEFINER ini menegakkan scope
-- yang SAMA PERSIS dengan policy customer_import_staging_select_p124 (Phase 124b/124d):
--   * global admin (ADMIN, ulp_id NULL) -> semua baris
--   * BILLER aktif -> hanya username = biller_id profil (lower/trim)
--   * ADMIN/SUPERVISOR ber-ULP -> hanya username biller yang ulp_id-nya = ULP profil
--   * selain itu / profil nonaktif / tanpa ULP -> kosong
-- Input token di-trim, di-lower, dibatasi 64 karakter & 8 token; pola di-quote %L
-- (tidak ada interpolasi SQL mentah dari input).
begin;
set local lock_timeout = '3s';
set local statement_timeout = '60s';

create or replace function public.search_topology_idpels(
  p_tokens text[],
  p_limit integer default 500
)
returns table (idpel text)
language plpgsql
stable
security definer
set search_path = ''
as $fn$
declare
  v_role text;
  v_ulp text;
  v_biller text;
  v_scope text;
  v_tokens text[];
  v_or text;
  v_sql text;
  v_limit integer := greatest(1, least(coalesce(p_limit, 500), 1000));
begin
  select p.role::text, p.ulp_id
    into v_role, v_ulp
    from public.profiles p
   where p.id = (select auth.uid())
     and coalesce(p.active, true) = true
   limit 1;
  if v_role is null then
    return;
  end if;

  if public.is_global_admin() then
    v_scope := 'true';
  elsif v_role = 'BILLER' then
    v_biller := private.current_user_biller_id();
    if v_biller is null then
      return;
    end if;
    v_scope := format(
      'lower(btrim(coalesce(s.username, ''''))) = lower(btrim(%L))',
      v_biller
    );
  elsif v_role in ('ADMIN', 'SUPERVISOR') then
    if nullif(btrim(coalesce(v_ulp, '')), '') is null then
      return;
    end if;
    v_scope := format(
      'nullif(btrim(coalesce(s.username, '''')), '''') is not null and lower(btrim(coalesce(s.username, ''''))) in (select lower(btrim(b.username)) from public.billers b where b.ulp_id::text = %L and nullif(btrim(coalesce(b.username, '''')), '''') is not null)',
      v_ulp
    );
  else
    return;
  end if;

  select array_agg(t) into v_tokens
  from (
    select distinct left(lower(btrim(x)), 64) as t
      from unnest(coalesce(p_tokens, array[]::text[])) as x
     where btrim(coalesce(x, '')) <> ''
     limit 8
  ) q;
  if v_tokens is null then
    return;
  end if;

  select string_agg(
           format('(s.gardu ilike %L or s.tiang ilike %L)',
                  '%' || t || '%', '%' || t || '%'),
           ' or '
         )
    into v_or
    from unnest(v_tokens) as t;

  v_sql := format(
    'select distinct s.idpel::text as idpel from public.customer_import_staging_v2 s where s.idpel is not null and (%s) and (%s) limit $1',
    v_scope, v_or
  );
  return query execute v_sql using v_limit;
end;
$fn$;

revoke all on function public.search_topology_idpels(text[], integer) from public;
revoke all on function public.search_topology_idpels(text[], integer) from anon;
grant execute on function public.search_topology_idpels(text[], integer) to authenticated;
comment on function public.search_topology_idpels(text[], integer) is
  'Phase 124e: IDPEL topologi (gardu/tiang) dalam scope user; pengganti select langsung yang terhalang RLS non-leakproof ILIKE.';

commit;
