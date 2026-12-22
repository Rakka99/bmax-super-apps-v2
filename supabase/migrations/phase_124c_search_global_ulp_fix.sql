-- Phase 124c: fix search_global_customers scope for BILLER within own ULP
-- Root cause (124a): BILLER branch filtered m.biller_id = own biller, so other
-- billers in the same ULP were invisible; BILLER with NULL ULP was not rejected.
-- New rule:
--   * BILLER must have a non-blank ULP (FORBIDDEN_ULP_SCOPE otherwise).
--   * BILLER may search every biller inside that ULP, except shared RBM SAKOTA%.
--   * ADMIN/SUPERVISOR scoping unchanged (active global ADMIN = all ULP).
--   * p_limit NULL guard added.
-- Function replace only; no business data changes. Rollback = previous definition
-- (captured in .work/phase_124_20261219/diag_search_out.txt).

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
  v_role   text;
  v_scope  text;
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
    v_scope := nullif(btrim(coalesce(public.current_profile_ulp_id(), '')), '');
    if v_scope is null then
      raise exception 'FORBIDDEN_ULP_SCOPE';
    end if;
    -- BILLER: semua biller di ULP yang sama, kecuali RBM bersama SAKOTA%.
    v_filter := v_filter || format(
      ' and m.scope_ulp_id = %L and not public.is_shared_supervisor_rbm(m.rbm_code)',
      v_scope
    );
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

  return query execute v_sql
    using p_limit, greatest(coalesce(p_offset, 0), 0);
end;
$function$;

revoke all on function public.search_global_customers(text, integer, integer) from public, anon;
grant execute on function public.search_global_customers(text, integer, integer) to authenticated;
notify pgrst, 'reload schema';
