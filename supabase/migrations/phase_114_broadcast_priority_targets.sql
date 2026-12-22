-- =============================================================================
-- PHASE 114 - BROADCAST HANYA KE USERNAME PRIORITAS
-- =============================================================================
-- Aturan baru:
--   * Target broadcast = daftar username prioritas, bukan semua biller aktif.
--   * ULP Sumedang Kota: 24 username prioritas.
--   * ULP Tanjung Sari: 43 username prioritas.
--   * ALL_BILLERS dari Admin Sumedang Kota: 24 + 43 = 67 username prioritas.
--   * Penerima tetap harus profile BILLER aktif dengan biller_id/username yang
--     cocok dengan daftar prioritas.
-- =============================================================================

begin;

create table if not exists public.broadcast_priority_billers (
  username text primary key,
  ulp_id uuid not null references public.ulps(id) on delete cascade,
  active boolean not null default true,
  created_at timestamptz not null default now()
);

create index if not exists idx_broadcast_priority_ulp
  on public.broadcast_priority_billers (ulp_id, active);

alter table public.broadcast_priority_billers enable row level security;
revoke all on public.broadcast_priority_billers from public, anon, authenticated;

insert into public.broadcast_priority_billers (username, ulp_id, active) values
  -- Sumedang Kota: 24 username prioritas (PRIORITY_53511_BASE)
  ('53511.tonipsh',      'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.dadanwijaya',  'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.restumuhamad', 'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.gigin',        'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.sholahudin',   'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.sigit',        'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.yadiskw',      'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.jujunsw',      'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.wildan',       'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.danikuswandi', 'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.risnapebrian', 'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.sandi',        'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.master',       'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.rubihidayat',  'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.syarifhidayat','c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.elirohyana',   'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.ceppytaufik',  'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.dedendian',    'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.nanoromansyah','c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.bangbang.w',   'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.irpan.s',      'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.kegi',         'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.adipsh',       'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  ('53511.adesudtm',     'c7c2bd75-43e7-418b-b999-2ef873883def', true),
  -- Tanjung Sari: 43 username prioritas (PRIORITY_53517_LIST)
  ('53517.ahmad',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.ahid',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.adang',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.amud',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.apik',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.ajay',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.cicim',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.denny',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.depa',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.deri',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.deyan',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.didin',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.diky',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.egi',          '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.engkos',       '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.fajar',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.febri',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.firmansyah',   '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.geri',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.hilman',       '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.junaedi',      '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.majid',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.mamat',        '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.muharam',      '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.nana',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.ogi',          '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.ramdan',       '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.rizcki',       '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.rudi',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.ryan',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.sopian',       '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.suhendar',     '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.sumarna',      '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.suryana',      '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.tatangrsh',    '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.tedi',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.tediagustiana','13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.tomi',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.wawa',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.yadi',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.yana',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.yuyu',         '13db0839-386a-4b4c-9429-f442bbc26208', true),
  ('53517.zulhakim',     '13db0839-386a-4b4c-9429-f442bbc26208', true)
on conflict (username) do update
  set ulp_id = excluded.ulp_id,
      active = excluded.active;

create or replace function public.backoffice_broadcast_audience(p_scope text)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_ulp_text text;
  v_scope text := upper(btrim(coalesce(p_scope, '')));
  v_count integer := 0;
  v_can_all boolean := false;
  v_ulp_name text;
begin
  if v_uid is null then
    raise exception 'AUTH_REQUIRED';
  end if;

  select upper(coalesce(p.role::text, '')), btrim(coalesce(p.ulp_id::text, ''))
    into v_role, v_ulp_text
  from public.profiles p
  where p.id = v_uid and p.active is true
  limit 1;

  if v_role not in ('ADMIN', 'SUPERVISOR') then
    raise exception 'FORBIDDEN';
  end if;

  if v_ulp_text <> '' then
    select u.name into v_ulp_name
    from public.ulps u
    where u.id::text = v_ulp_text
    limit 1;
  end if;

  v_can_all := (
    v_role = 'ADMIN'
    and v_ulp_text <> ''
    and exists (
      select 1 from public.ulps u
      where u.id::text = v_ulp_text and u.code = 'SUMEDANG-KOTA'
    )
  );

  if v_scope = 'ULP_BILLERS' then
    if v_ulp_text = '' then
      raise exception 'NO_ULP_SCOPE';
    end if;
    select count(*)::int into v_count
    from public.profiles p
    join public.broadcast_priority_billers pb
      on pb.username = lower(trim(coalesce(p.biller_id, p.username)))
    where upper(p.role::text) = 'BILLER'
      and pb.active is true
      and pb.ulp_id::text = v_ulp_text;
  elsif v_scope = 'ALL_BILLERS' then
    if not v_can_all then
      raise exception 'FORBIDDEN_ALL';
    end if;
    select count(*)::int into v_count
    from public.profiles p
    join public.broadcast_priority_billers pb
      on pb.username = lower(trim(coalesce(p.biller_id, p.username)))
    where upper(p.role::text) = 'BILLER'
      and pb.active is true;
  else
    raise exception 'INVALID_SCOPE';
  end if;

  return jsonb_build_object(
    'scope', v_scope,
    'recipient_count', v_count,
    'can_send_all', v_can_all,
    'ulp_name', v_ulp_name,
    'sender_role', v_role,
    'target_mode', 'PRIORITY_BILLERS'
  );
end;
$$;

create or replace function public.backoffice_send_broadcast(
  p_title text,
  p_message text,
  p_scope text
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_ulp_text text;
  v_scope text := upper(btrim(coalesce(p_scope, '')));
  v_title text := btrim(coalesce(p_title, ''));
  v_message text := btrim(coalesce(p_message, ''));
  v_broadcast_id uuid;
  v_count integer := 0;
  v_can_all boolean := false;
  v_target_ulp uuid;
  v_sender_ulp uuid;
begin
  if v_uid is null then
    raise exception 'AUTH_REQUIRED';
  end if;

  select upper(coalesce(p.role::text, '')), btrim(coalesce(p.ulp_id::text, ''))
    into v_role, v_ulp_text
  from public.profiles p
  where p.id = v_uid and p.active is true
  limit 1;

  if v_role not in ('ADMIN', 'SUPERVISOR') then
    raise exception 'FORBIDDEN';
  end if;
  if v_scope not in ('ULP_BILLERS', 'ALL_BILLERS') then
    raise exception 'INVALID_SCOPE';
  end if;

  perform pg_advisory_xact_lock(hashtext('bmax-broadcast:' || v_uid::text));
  if char_length(v_title) < 1 or char_length(v_title) > 120 then
    raise exception 'INVALID_TITLE';
  end if;
  if char_length(v_message) < 1 or char_length(v_message) > 1000 then
    raise exception 'INVALID_MESSAGE';
  end if;

  if exists (
    select 1 from public.broadcasts b
    where b.sender_id = v_uid
      and b.created_at > now() - interval '30 seconds'
  ) then
    raise exception 'RATE_LIMITED';
  end if;

  v_can_all := (
    v_role = 'ADMIN'
    and v_ulp_text <> ''
    and exists (
      select 1 from public.ulps u
      where u.id::text = v_ulp_text and u.code = 'SUMEDANG-KOTA'
    )
  );

  if v_scope = 'ULP_BILLERS' then
    if v_ulp_text = '' then
      raise exception 'NO_ULP_SCOPE';
    end if;
    v_target_ulp := v_ulp_text::uuid;
    v_sender_ulp := v_ulp_text::uuid;
  else
    if not v_can_all then
      raise exception 'FORBIDDEN_ALL';
    end if;
    v_target_ulp := null;
    v_sender_ulp := v_ulp_text::uuid;
  end if;

  insert into public.broadcasts (
    title, message, scope, target_ulp_id, sender_id, sender_role, sender_ulp_id
  ) values (
    v_title, v_message, v_scope, v_target_ulp, v_uid, v_role, v_sender_ulp
  )
  returning id into v_broadcast_id;

  insert into public.user_notifications (
    user_id, type, title, message, entity_type, entity_id
  )
  select
    p.id,
    'BROADCAST',
    v_title,
    v_message,
    'broadcast',
    v_broadcast_id
  from public.profiles p
  join public.broadcast_priority_billers pb
    on pb.username = lower(trim(coalesce(p.biller_id, p.username)))
  where upper(p.role::text) = 'BILLER'
    and pb.active is true
    and (
      v_scope = 'ALL_BILLERS'
      or pb.ulp_id::text = v_ulp_text
    );

  get diagnostics v_count = row_count;

  if v_count = 0 then
    raise exception 'NO_PRIORITY_RECIPIENTS';
  end if;

  update public.broadcasts
  set recipient_count = v_count
  where id = v_broadcast_id;

  insert into public.audit_logs (action, user_id, entity, entity_id, details, ulp_id)
  values (
    'BROADCAST_SENT',
    v_uid,
    'broadcast',
    v_broadcast_id::text,
    'scope=' || v_scope || ';recipients=' || v_count::text || ';target=PRIORITY_BILLERS',
    v_ulp_text
  );

  return jsonb_build_object(
    'broadcast_id', v_broadcast_id,
    'recipient_count', v_count,
    'scope', v_scope,
    'target_mode', 'PRIORITY_BILLERS'
  );
end;
$$;

revoke all on public.broadcast_priority_billers from public, anon, authenticated;
revoke all on function public.backoffice_broadcast_audience(text) from public, anon;
revoke all on function public.backoffice_send_broadcast(text, text, text) from public, anon;
grant execute on function public.backoffice_broadcast_audience(text) to authenticated;
grant execute on function public.backoffice_send_broadcast(text, text, text) to authenticated;

commit;

