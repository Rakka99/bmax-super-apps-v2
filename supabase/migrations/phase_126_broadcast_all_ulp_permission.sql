-- ============================================================================
-- Phase 126 — Broadcast ALL ULP permission for designated ADMIN (Rahmat Kardiat)
-- ----------------------------------------------------------------------------
-- Tujuan:
--   * Menambahkan izin eksplisit `can_broadcast_all` pada profil admin yang
--     tetap memiliki scope ULP (mis. Admin Sumedang Kota) agar dapat mengirim
--     broadcast ke seluruh ULP tanpa kehilangan scope ULP-nya.
--   * Memperbarui RPC broadcast audience/send agar memakai izin tersebut.
--
-- Catatan performa: pengiriman tetap satu INSERT ... SELECT (set-based), sehingga
-- seluruh penerima (priority billers) dibuat serentak dalam satu transaksi.
-- ============================================================================

begin;

alter table public.profiles
  add column if not exists can_broadcast_all boolean not null default false;

comment on column public.profiles.can_broadcast_all is
  'Izin khusus mengirim broadcast ke seluruh ULP (ALL_BILLERS) tanpa harus menjadi Admin global.';

update public.profiles
set can_broadcast_all = true,
    updated_at = now()
where id = '18552ac2-27da-4cf0-9f4a-d75cb32cec18'::uuid
  and active is true
  and upper(coalesce(role::text, '')) = 'ADMIN';

-- ---------------------------------------------------------------------------
-- 1. Audience
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.backoffice_broadcast_audience(p_scope text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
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

  if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR') then
    raise exception 'FORBIDDEN';
  end if;
  if v_role = 'SUPERVISOR' and v_ulp_text = '' then
    raise exception 'NO_ULP_SCOPE';
  end if;

  if v_ulp_text <> '' then
    select u.name into v_ulp_name
    from public.ulps u
    where u.id::text = v_ulp_text
    limit 1;
  end if;

  -- Admin global (tanpa ULP) ATAU admin dengan izin khusus can_broadcast_all.
  v_can_all := (v_role = 'ADMIN' and v_ulp_text = '')
            or coalesce((select p.can_broadcast_all from public.profiles p where p.id = v_uid), false);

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
$function$;

-- ---------------------------------------------------------------------------
-- 2. Send broadcast (insert penerima serentak: satu INSERT ... SELECT)
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.backoffice_send_broadcast(p_title text, p_message text, p_scope text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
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

  if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR') then
    raise exception 'FORBIDDEN';
  end if;
  if v_role = 'SUPERVISOR' and v_ulp_text = '' then
    raise exception 'NO_ULP_SCOPE';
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

  v_can_all := (v_role = 'ADMIN' and v_ulp_text = '')
            or coalesce((select p.can_broadcast_all from public.profiles p where p.id = v_uid), false);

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
    v_sender_ulp := null;
  end if;

  insert into public.broadcasts (
    title, message, scope, target_ulp_id, sender_id, sender_role, sender_ulp_id
  ) values (
    v_title, v_message, v_scope, v_target_ulp, v_uid, v_role, v_sender_ulp
  )
  returning id into v_broadcast_id;

  -- Satu pernyataan INSERT ... SELECT: seluruh penerima (priority billers) dibuat
  -- dalam satu transaksi sehingga notifikasi masuk ke semua biller secara serentak.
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
    v_sender_ulp::text
  );

  return jsonb_build_object(
    'broadcast_id', v_broadcast_id,
    'recipient_count', v_count,
    'scope', v_scope,
    'target_mode', 'PRIORITY_BILLERS'
  );
end;
$function$;

-- ---------------------------------------------------------------------------
-- ACL (tetap sama)
-- ---------------------------------------------------------------------------
revoke all on function public.backoffice_broadcast_audience(text) from public, anon;
grant execute on function public.backoffice_broadcast_audience(text) to authenticated, service_role;

revoke all on function public.backoffice_send_broadcast(text, text, text) from public, anon;
grant execute on function public.backoffice_send_broadcast(text, text, text) to authenticated, service_role;

commit;

-- ROLLBACK (manual):
-- update public.profiles set can_broadcast_all = false where id = '18552ac2-27da-4cf0-9f4a-d75cb32cec18'::uuid;
-- alter table public.profiles drop column if exists can_broadcast_all;
-- (kembalikan fungsi dari supabase/migrations/phase_124f_rpc_scope_hardening.sql bila perlu)