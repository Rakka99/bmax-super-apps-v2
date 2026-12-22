-- =============================================================================
-- PHASE 113 - BROADCAST CENTER (BACKOFFICE -> BILLER APP)
-- =============================================================================
-- Aturan:
--   * ADMIN/SUPERVISOR hanya boleh mengirim ke BILLER pada ULP-nya sendiri.
--   * Hanya ADMIN dengan ULP SUMEDANG-KOTA yang boleh ALL_BILLERS (semua ULP).
--   * ADMIN global (ulp_id NULL) TIDAK mendapat hak ALL_BILLERS.
--   * Pengiriman per penerima memakai public.user_notifications yang sudah
--     memiliki RLS per-user + Realtime + pipeline Android.
--   * Client tidak boleh insert broadcasts / user_notifications sendiri.
-- =============================================================================

begin;

create table if not exists public.broadcasts (
  id uuid primary key default gen_random_uuid(),
  title text not null,
  message text not null,
  scope text not null,
  target_ulp_id uuid references public.ulps(id) on delete set null,
  sender_id uuid not null references auth.users(id) on delete cascade,
  sender_role text not null,
  sender_ulp_id uuid references public.ulps(id) on delete set null,
  recipient_count integer not null default 0,
  created_at timestamptz not null default now(),
  constraint broadcasts_scope_check check (scope in ('ULP_BILLERS', 'ALL_BILLERS')),
  constraint broadcasts_title_length check (char_length(btrim(title)) between 1 and 120),
  constraint broadcasts_message_length check (char_length(btrim(message)) between 1 and 1000),
  constraint broadcasts_target_check check (
    (scope = 'ULP_BILLERS' and target_ulp_id is not null)
    or (scope = 'ALL_BILLERS' and target_ulp_id is null)
  )
);

create index if not exists idx_broadcasts_sender_ulp_created
  on public.broadcasts (sender_ulp_id, created_at desc);

create index if not exists idx_broadcasts_created
  on public.broadcasts (created_at desc);

create index if not exists idx_user_notifications_broadcast
  on public.user_notifications (entity_type, entity_id, created_at desc);

alter table public.broadcasts enable row level security;

-- Tidak ada akses langsung dari client. Backoffice memakai RPC SECURITY DEFINER.
revoke all on public.broadcasts from public, anon, authenticated;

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
    where p.active is true
      and upper(p.role::text) = 'BILLER'
      and coalesce(p.ulp_id::text, public.ulp_legacy_id()) = v_ulp_text;
  elsif v_scope = 'ALL_BILLERS' then
    if not v_can_all then
      raise exception 'FORBIDDEN_ALL';
    end if;
    select count(*)::int into v_count
    from public.profiles p
    where p.active is true and upper(p.role::text) = 'BILLER';
  else
    raise exception 'INVALID_SCOPE';
  end if;

  return jsonb_build_object(
    'scope', v_scope,
    'recipient_count', v_count,
    'can_send_all', v_can_all,
    'ulp_name', v_ulp_name,
    'sender_role', v_role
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

  -- Serialisasi per pengirim: dua permintaan bersamaan tidak bisa sama-sama lolos
  -- pemeriksaan rate limit sebelum salah satunya menulis header broadcast.
  perform pg_advisory_xact_lock(hashtext('bmax-broadcast:' || v_uid::text));
  if char_length(v_title) < 1 or char_length(v_title) > 120 then
    raise exception 'INVALID_TITLE';
  end if;
  if char_length(v_message) < 1 or char_length(v_message) > 1000 then
    raise exception 'INVALID_MESSAGE';
  end if;

  -- Anti-spam ringan: maksimal satu broadcast per 30 detik per pengirim.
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
  where p.active is true
    and upper(p.role::text) = 'BILLER'
    and (
      v_scope = 'ALL_BILLERS'
      or coalesce(p.ulp_id::text, public.ulp_legacy_id()) = v_ulp_text
    );

  get diagnostics v_count = row_count;

  update public.broadcasts
  set recipient_count = v_count
  where id = v_broadcast_id;

  insert into public.audit_logs (action, user_id, entity, entity_id, details, ulp_id)
  values (
    'BROADCAST_SENT',
    v_uid,
    'broadcast',
    v_broadcast_id::text,
    'scope=' || v_scope || ';recipients=' || v_count::text,
    v_ulp_text
  );

  return jsonb_build_object(
    'broadcast_id', v_broadcast_id,
    'recipient_count', v_count,
    'scope', v_scope
  );
end;
$$;

create or replace function public.backoffice_list_broadcasts(
  p_limit integer default 25,
  p_offset integer default 0
)
returns table (
  id uuid,
  title text,
  message text,
  scope text,
  target_ulp_id uuid,
  target_ulp_name text,
  sender_id uuid,
  sender_name text,
  sender_role text,
  recipient_count integer,
  read_count bigint,
  created_at timestamptz,
  total_count bigint
)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_uid uuid := auth.uid();
  v_role text;
  v_ulp_text text;
  v_limit integer := least(greatest(coalesce(p_limit, 25), 1), 100);
  v_offset integer := greatest(coalesce(p_offset, 0), 0);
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

  return query
  select
    b.id,
    b.title,
    b.message,
    b.scope,
    b.target_ulp_id,
    tu.name as target_ulp_name,
    b.sender_id,
    coalesce(sp.full_name, sp.email, 'Admin') as sender_name,
    b.sender_role,
    b.recipient_count,
    count(n.id) filter (where n.read_at is not null) as read_count,
    b.created_at,
    count(*) over() as total_count
  from public.broadcasts b
  left join public.ulps tu on tu.id = b.target_ulp_id
  left join public.profiles sp on sp.id = b.sender_id
  left join public.user_notifications n
    on n.entity_type = 'broadcast' and n.entity_id = b.id
  where
    -- Riwayat ULP sendiri + broadcast all-ULP yang juga diterima biller ULP ini.
    (v_ulp_text <> '' and b.sender_ulp_id::text = v_ulp_text)
    or b.scope = 'ALL_BILLERS'
  group by
    b.id, b.title, b.message, b.scope, b.target_ulp_id, b.sender_id,
    b.sender_role, b.recipient_count, b.created_at, tu.name, sp.full_name, sp.email
  order by b.created_at desc
  limit v_limit offset v_offset;
end;
$$;

revoke all on function public.backoffice_broadcast_audience(text) from public, anon;
revoke all on function public.backoffice_send_broadcast(text, text, text) from public, anon;
revoke all on function public.backoffice_list_broadcasts(integer, integer) from public, anon;

grant execute on function public.backoffice_broadcast_audience(text) to authenticated;
grant execute on function public.backoffice_send_broadcast(text, text, text) to authenticated;
grant execute on function public.backoffice_list_broadcasts(integer, integer) to authenticated;

commit;
