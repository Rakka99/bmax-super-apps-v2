-- =====================================================================================
-- PHASE 92 — GPS BILLER: DETAIL LOKASI + RIWAYAT 30 HARI
--
-- Melanjutkan phase_70 (posisi live) dan phase_81 (scope ULP):
--   * `biller_live_locations` menyimpan detail heartbeat: provider, mock, baterai,
--     status pengisian, kecepatan, arah, versi aplikasi, dan izin latar belakang.
--   * `biller_location_history` menyimpan jejak posisi append-only untuk peta trail
--     backoffice. Retensi 30 hari (dibersihkan saat heartbeat + cron harian bila ada).
--
-- Keamanan:
--   * Hanya role BILLER yang dapat menulis; baris selalu memakai auth.uid().
--   * Biller tidak dapat membaca posisi biller lain.
--   * ADMIN global membaca semua; ADMIN per-ULP dan SUPERVISOR dibatasi ULP-nya.
--   * RPC baca memvalidasi role dan scope di server.
--
-- Tidak mengubah tabel bisnis. Aman dijalankan berulang (idempotent).
-- =====================================================================================

begin;

-- ---------------------------------------------------------------------------------
-- 1. DETAIL PADA POSISI LIVE
-- ---------------------------------------------------------------------------------
alter table public.biller_live_locations
    add column if not exists provider text,
    add column if not exists is_mocked boolean,
    add column if not exists battery_pct integer,
    add column if not exists is_charging boolean,
    add column if not exists speed_mps double precision,
    add column if not exists heading_deg double precision,
    add column if not exists app_version text,
    add column if not exists background_granted boolean;

comment on column public.biller_live_locations.provider is
    'Sumber lokasi perangkat (gps/network/fused/passive) saat heartbeat terakhir.';
comment on column public.biller_live_locations.is_mocked is
    'True bila perangkat melaporkan lokasi mock. Indikator, bukan bukti tunggal.';
comment on column public.biller_live_locations.background_granted is
    'True bila izin lokasi latar belakang (Allow all the time) diberikan.';

-- ---------------------------------------------------------------------------------
-- 2. RIWAYAT POSISI (APPEND-ONLY)
-- ---------------------------------------------------------------------------------
create table if not exists public.biller_location_history (
    id            bigint generated always as identity primary key,
    profile_id    uuid not null references public.profiles(id) on delete cascade,
    biller_id     text,
    username      text,
    full_name     text,
    ulp_id        text,
    region_id     text,
    latitude      double precision not null,
    longitude     double precision not null,
    accuracy_m    double precision,
    provider      text,
    is_mocked     boolean,
    battery_pct   integer,
    is_charging   boolean,
    speed_mps     double precision,
    heading_deg   double precision,
    background_granted boolean,
    recorded_at   timestamptz not null default now()
);

create index if not exists biller_location_history_profile_time_idx
    on public.biller_location_history (profile_id, recorded_at desc);
create index if not exists biller_location_history_time_idx
    on public.biller_location_history (recorded_at);

comment on table public.biller_location_history is
    'Jejak posisi biller untuk trail backoffice. Retensi 30 hari; hanya baca Admin/Supervisor sesuai scope ULP.';

alter table public.biller_location_history enable row level security;

-- Baca langsung (defense in depth). Backoffice memakai RPC security definer.
drop policy if exists bl_history_read_scope on public.biller_location_history;
create policy bl_history_read_scope on public.biller_location_history
    for select to authenticated
    using (
        exists (
            select 1
            from public.profiles me
            where me.id = (select auth.uid())
              and me.active = true
              and me.role in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role)
              and (
                  (me.role = 'ADMIN'::public.user_role and me.ulp_id is null)
                  or exists (
                      select 1
                      from public.profiles target
                      where target.id = biller_location_history.profile_id
                        and coalesce(target.ulp_id, public.ulp_legacy_id()) = me.ulp_id
                  )
              )
        )
    );

-- Tidak ada policy tulis: penulisan hanya lewat RPC security definer.
revoke insert, update, delete on public.biller_location_history from anon, authenticated;
grant select on public.biller_location_history to authenticated;

-- ---------------------------------------------------------------------------------
-- 3. PENULISAN POSISI (LIVE + HISTORY)
-- ---------------------------------------------------------------------------------
create or replace function public.upsert_biller_live_location_v2(
    p_latitude double precision,
    p_longitude double precision,
    p_accuracy double precision default null,
    p_provider text default null,
    p_is_mocked boolean default null,
    p_battery_pct integer default null,
    p_is_charging boolean default null,
    p_speed_mps double precision default null,
    p_heading_deg double precision default null,
    p_app_version text default null,
    p_background_granted boolean default null,
    p_recorded_at timestamptz default null
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    v_uid uuid := auth.uid();
    v_profile public.profiles%rowtype;
    v_recorded_at timestamptz := least(coalesce(p_recorded_at, now()), now());
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;
    if p_latitude is null or p_longitude is null
       or p_latitude not between -90 and 90
       or p_longitude not between -180 and 180
       or (p_latitude = 0 and p_longitude = 0) then
        raise exception 'Invalid coordinates';
    end if;
    if p_accuracy is not null and (p_accuracy < 0 or p_accuracy > 100000) then
        raise exception 'Invalid accuracy';
    end if;
    if p_battery_pct is not null and (p_battery_pct < 0 or p_battery_pct > 100) then
        raise exception 'Invalid battery percentage';
    end if;

    select * into v_profile from public.profiles where id = v_uid limit 1;
    if v_profile.id is null or v_profile.active is distinct from true then
        raise exception 'User inactive';
    end if;
    if v_profile.role <> 'BILLER'::public.user_role then
        raise exception 'Only biller can publish live location';
    end if;

    insert into public.biller_live_locations as t (
        profile_id, biller_id, username, full_name,
        latitude, longitude, accuracy_m,
        provider, is_mocked, battery_pct, is_charging,
        speed_mps, heading_deg, app_version, background_granted,
        recorded_at, updated_at
    ) values (
        v_uid, v_profile.biller_id, v_profile.username, v_profile.full_name,
        p_latitude, p_longitude, p_accuracy,
        nullif(btrim(coalesce(p_provider, '')), ''), p_is_mocked, p_battery_pct, p_is_charging,
        p_speed_mps, p_heading_deg, nullif(btrim(coalesce(p_app_version, '')), ''), p_background_granted,
        v_recorded_at, now()
    )
    on conflict (profile_id) do update set
        biller_id          = excluded.biller_id,
        username           = excluded.username,
        full_name          = excluded.full_name,
        latitude           = excluded.latitude,
        longitude          = excluded.longitude,
        accuracy_m         = excluded.accuracy_m,
        provider           = excluded.provider,
        is_mocked          = excluded.is_mocked,
        battery_pct        = excluded.battery_pct,
        is_charging        = excluded.is_charging,
        speed_mps          = excluded.speed_mps,
        heading_deg        = excluded.heading_deg,
        app_version        = excluded.app_version,
        background_granted = excluded.background_granted,
        recorded_at        = excluded.recorded_at,
        updated_at         = now();

    insert into public.biller_location_history (
        profile_id, biller_id, username, full_name, ulp_id, region_id,
        latitude, longitude, accuracy_m,
        provider, is_mocked, battery_pct, is_charging,
        speed_mps, heading_deg, background_granted, recorded_at
    ) values (
        v_uid, v_profile.biller_id, v_profile.username, v_profile.full_name,
        v_profile.ulp_id, v_profile.region_id,
        p_latitude, p_longitude, p_accuracy,
        nullif(btrim(coalesce(p_provider, '')), ''), p_is_mocked, p_battery_pct, p_is_charging,
        p_speed_mps, p_heading_deg, p_background_granted, v_recorded_at
    );

    -- Retensi 30 hari per biller: indeks (profile_id, recorded_at) membuat ini murah.
    delete from public.biller_location_history
    where profile_id = v_uid
      and recorded_at < now() - interval '30 days';
end;
$$;

revoke all on function public.upsert_biller_live_location_v2(
    double precision, double precision, double precision, text, boolean, integer,
    boolean, double precision, double precision, text, boolean, timestamptz
) from public, anon;
grant execute on function public.upsert_biller_live_location_v2(
    double precision, double precision, double precision, text, boolean, integer,
    boolean, double precision, double precision, text, boolean, timestamptz
) to authenticated;

-- Kompatibilitas klien lama (3 argumen): tetap menulis live + history tanpa detail.
create or replace function public.upsert_biller_live_location(
    p_latitude double precision,
    p_longitude double precision,
    p_accuracy double precision default null
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
    perform public.upsert_biller_live_location_v2(
        p_latitude => p_latitude,
        p_longitude => p_longitude,
        p_accuracy => p_accuracy
    );
end;
$$;

revoke all on function public.upsert_biller_live_location(
    double precision, double precision, double precision
) from public, anon;
grant execute on function public.upsert_biller_live_location(
    double precision, double precision, double precision
) to authenticated;

-- ---------------------------------------------------------------------------------
-- 4. BACA POSISI LIVE (DETAIL LENGKAP)
-- ---------------------------------------------------------------------------------
-- Return type berubah, jadi fungsi lama harus di-drop lebih dulu.
drop function if exists public.admin_live_biller_locations();

create or replace function public.admin_live_biller_locations()
returns table (
    profile_id  uuid,
    biller_id   text,
    username    text,
    full_name   text,
    role        text,
    region_name text,
    ulp_name    text,
    latitude    double precision,
    longitude   double precision,
    accuracy_m  double precision,
    recorded_at timestamptz,
    age_seconds double precision,
    provider    text,
    is_mocked   boolean,
    battery_pct integer,
    is_charging boolean,
    speed_mps   double precision,
    heading_deg double precision,
    app_version text,
    background_granted boolean
)
language plpgsql
security definer
set search_path = public
as $$
declare
    v_me public.profiles%rowtype;
begin
    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;
    select * into v_me from public.profiles where public.profiles.id = auth.uid() limit 1;
    if v_me.id is null or v_me.active is distinct from true then
        raise exception 'User inactive';
    end if;
    if v_me.role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'Unauthorized role';
    end if;
    if v_me.role = 'SUPERVISOR'::public.user_role and v_me.ulp_id is null then
        raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;

    return query
    select
        l.profile_id,
        coalesce(l.biller_id, p.biller_id),
        coalesce(l.username, p.username),
        coalesce(l.full_name, p.full_name),
        p.role::text,
        coalesce(r.name, p.region_id),
        coalesce(u.name, p.ulp_id),
        l.latitude,
        l.longitude,
        l.accuracy_m,
        l.recorded_at,
        extract(epoch from (now() - l.recorded_at))::double precision,
        l.provider,
        l.is_mocked,
        l.battery_pct,
        l.is_charging,
        l.speed_mps,
        l.heading_deg,
        l.app_version,
        l.background_granted
    from public.biller_live_locations l
    join public.profiles p on p.id = l.profile_id
    left join public.regions r on r.id::text = p.region_id
    left join public.ulps u on u.id::text = p.ulp_id
    where p.active = true
      and p.role = 'BILLER'::public.user_role
      and (
          (v_me.role = 'ADMIN'::public.user_role
           and (v_me.ulp_id is null
                or coalesce(p.ulp_id, public.ulp_legacy_id()) = v_me.ulp_id))
          or (v_me.role = 'SUPERVISOR'::public.user_role
              and coalesce(p.ulp_id, public.ulp_legacy_id()) = v_me.ulp_id)
      )
    order by l.recorded_at desc
    limit 500;
end;
$$;

revoke all on function public.admin_live_biller_locations() from public, anon;
grant execute on function public.admin_live_biller_locations() to authenticated;

-- ---------------------------------------------------------------------------------
-- 5. BACA RIWAYAT POSISI (TRAIL)
-- ---------------------------------------------------------------------------------
create or replace function public.admin_biller_location_history(
    p_profile_id uuid,
    p_from timestamptz default null,
    p_to timestamptz default null,
    p_limit integer default 1000
)
returns table (
    latitude double precision,
    longitude double precision,
    accuracy_m double precision,
    provider text,
    is_mocked boolean,
    battery_pct integer,
    is_charging boolean,
    speed_mps double precision,
    heading_deg double precision,
    background_granted boolean,
    recorded_at timestamptz
)
language plpgsql
security definer
set search_path = public
as $$
declare
    v_me public.profiles%rowtype;
    v_target public.profiles%rowtype;
    v_from timestamptz := coalesce(p_from, now() - interval '24 hours');
    v_to timestamptz := least(coalesce(p_to, now()), now());
    v_lim integer := least(greatest(coalesce(p_limit, 1000), 1), 2000);
begin
    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;
    if p_profile_id is null then
        raise exception 'Profile required';
    end if;

    select * into v_me from public.profiles where public.profiles.id = auth.uid() limit 1;
    if v_me.id is null or v_me.active is distinct from true then
        raise exception 'User inactive';
    end if;
    if v_me.role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'Unauthorized role';
    end if;
    if v_me.role = 'SUPERVISOR'::public.user_role and v_me.ulp_id is null then
        raise exception 'FORBIDDEN_ULP_SCOPE' using errcode = '42501';
    end if;

    select * into v_target from public.profiles where id = p_profile_id limit 1;
    if v_target.id is null or v_target.role <> 'BILLER'::public.user_role then
        return;
    end if;

    if v_me.role = 'ADMIN'::public.user_role then
        if v_me.ulp_id is not null
           and coalesce(v_target.ulp_id, public.ulp_legacy_id()) is distinct from v_me.ulp_id then
            return;
        end if;
    else
        if coalesce(v_target.ulp_id, public.ulp_legacy_id()) is distinct from v_me.ulp_id then
            return;
        end if;
    end if;

    return query
    select
        h.latitude,
        h.longitude,
        h.accuracy_m,
        h.provider,
        h.is_mocked,
        h.battery_pct,
        h.is_charging,
        h.speed_mps,
        h.heading_deg,
        h.background_granted,
        h.recorded_at
    from public.biller_location_history h
    where h.profile_id = p_profile_id
      and h.recorded_at >= v_from
      and h.recorded_at <= v_to
    order by h.recorded_at desc
    limit v_lim;
end;
$$;

revoke all on function public.admin_biller_location_history(
    uuid, timestamptz, timestamptz, integer
) from public, anon;
grant execute on function public.admin_biller_location_history(
    uuid, timestamptz, timestamptz, integer
) to authenticated;

-- ---------------------------------------------------------------------------------
-- 6. RETENSI GLOBAL 30 HARI
-- ---------------------------------------------------------------------------------
create or replace function public.prune_biller_location_history()
returns integer
language plpgsql
security definer
set search_path = public
as $$
declare
    v_deleted integer;
begin
    delete from public.biller_location_history
    where recorded_at < now() - interval '30 days';
    get diagnostics v_deleted = row_count;
    return v_deleted;
end;
$$;

-- Hanya pemilik/service yang boleh memanggil; bukan anon/authenticated.
revoke all on function public.prune_biller_location_history() from public, anon, authenticated;

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        if exists (select 1 from cron.job where jobname = 'biller-location-history-prune') then
            perform cron.unschedule('biller-location-history-prune');
        end if;
        perform cron.schedule(
            'biller-location-history-prune',
            '15 3 * * *',
            $cmd$select public.prune_biller_location_history();$cmd$
        );
    end if;
exception when others then
    raise notice 'Cron retensi riwayat lokasi tidak dapat dijadwalkan: %', sqlerrm;
end $$;

commit;
