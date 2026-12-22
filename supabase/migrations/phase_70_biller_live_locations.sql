-- =====================================================================================
-- PHASE 70 — POSISI LIVE BILLER (Monitoring GPS Real-time)
--
-- Tujuan: panel Admin/Supervisor menampilkan POSISI TERKINI setiap biller (bukan hanya
-- kunjungan lapangan terakhir). Satu baris per biller disimpan di
-- `public.biller_live_locations` dan diperbarui aplikasi Biller secara best-effort
-- (hanya saat aplikasi terbuka). Tidak ada penulisan ke tabel bisnis.
--
-- Keamanan:
--   * Biller hanya dapat menulis baris MILIKNYA sendiri (profile_id = auth.uid()).
--   * Biller TIDAK dapat membaca posisi biller lain.
--   * ADMIN membaca semua; SUPERVISOR dibatasi ULP-nya.
--   * RPC baca `admin_live_biller_locations()` memvalidasi role di server.
-- =====================================================================================

create table if not exists public.biller_live_locations (
    profile_id  uuid primary key references public.profiles(id) on delete cascade,
    biller_id   text,
    username    text,
    full_name   text,
    latitude    double precision not null,
    longitude   double precision not null,
    accuracy_m  double precision,
    recorded_at timestamptz not null default now(),
    updated_at  timestamptz not null default now()
);

create index if not exists biller_live_locations_updated_idx
    on public.biller_live_locations (updated_at desc);

comment on table public.biller_live_locations is
    'Posisi live biller (heartbeat aplikasi). Satu baris per profil; hanya untuk monitoring GPS Admin/Supervisor.';

alter table public.biller_live_locations enable row level security;

-- Kebijakan tulis: hanya baris milik sendiri, dan hanya profil yang aktif.
drop policy if exists bl_locations_upsert_self on public.biller_live_locations;
create policy bl_locations_upsert_self on public.biller_live_locations
    for insert to authenticated
    with check (
        profile_id = auth.uid()
        and exists (select 1 from public.profiles p where p.id = auth.uid() and p.active = true)
    );

drop policy if exists bl_locations_update_self on public.biller_live_locations;
create policy bl_locations_update_self on public.biller_live_locations
    for update to authenticated
    using (profile_id = auth.uid())
    with check (profile_id = auth.uid());

-- Kebijakan baca: admin semua, supervisor hanya ULP-nya, biller hanya barisnya sendiri.
drop policy if exists bl_locations_read_scope on public.biller_live_locations;
create policy bl_locations_read_scope on public.biller_live_locations
    for select to authenticated
    using (
        profile_id = auth.uid()
        or exists (
            select 1 from public.profiles me
            where me.id = auth.uid()
              and me.role in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role)
              and (
                  me.role = 'ADMIN'::public.user_role
                  or exists (
                      select 1 from public.profiles t
                      where t.id = biller_live_locations.profile_id
                        and (t.ulp_id is not distinct from me.ulp_id)
                  )
              )
        )
    );

-- Pencatatan posisi oleh aplikasi (idempotent per profil).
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
declare
    v_uid uuid := auth.uid();
    v_profile public.profiles%rowtype;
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

    select * into v_profile from public.profiles where id = v_uid limit 1;
    if v_profile.id is null or v_profile.active is distinct from true then
        raise exception 'User inactive';
    end if;
    -- Hanya BILLER yang mengirim posisi; role lain tidak menulis apa pun.
    if v_profile.role <> 'BILLER'::public.user_role then
        raise exception 'Only biller can publish live location';
    end if;

    insert into public.biller_live_locations as t (
        profile_id, biller_id, username, full_name,
        latitude, longitude, accuracy_m, recorded_at, updated_at
    ) values (
        v_uid, v_profile.biller_id, v_profile.username, v_profile.full_name,
        p_latitude, p_longitude, p_accuracy, now(), now()
    )
    on conflict (profile_id) do update set
        biller_id   = excluded.biller_id,
        username    = excluded.username,
        full_name   = excluded.full_name,
        latitude    = excluded.latitude,
        longitude   = excluded.longitude,
        accuracy_m  = excluded.accuracy_m,
        recorded_at = excluded.recorded_at,
        updated_at  = now();
end;
$$;

revoke all on function public.upsert_biller_live_location(double precision, double precision, double precision) from anon;
grant execute on function public.upsert_biller_live_location(double precision, double precision, double precision) to authenticated;

-- Pembacaan oleh Admin/Supervisor: identitas + wilayah + kesegaran dihitung server.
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
    age_seconds double precision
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
    select * into v_me from public.profiles where id = auth.uid() limit 1;
    if v_me.id is null or v_me.active is distinct from true then
        raise exception 'User inactive';
    end if;
    if v_me.role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'Unauthorized role';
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
        extract(epoch from (now() - l.recorded_at))::double precision
    from public.biller_live_locations l
    join public.profiles p on p.id = l.profile_id
    left join public.regions r on r.id::text = p.region_id
    left join public.ulps u on u.id::text = p.ulp_id
    where p.active = true
      and (
          v_me.role = 'ADMIN'::public.user_role
          or p.ulp_id is not distinct from v_me.ulp_id
      )
    order by l.recorded_at desc
    limit 500;
end;
$$;

revoke all on function public.admin_live_biller_locations() from anon;
grant execute on function public.admin_live_biller_locations() to authenticated;

-- Realtime: panel Admin menerima pembaruan posisi tanpa polling berat (best-effort).
do $$
begin
    if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
        if not exists (
            select 1 from pg_publication_tables
            where pubname = 'supabase_realtime'
              and schemaname = 'public'
              and tablename = 'biller_live_locations'
        ) then
            alter publication supabase_realtime add table public.biller_live_locations;
        end if;
    end if;
exception when others then
    raise notice 'Realtime publication tidak dapat diubah: %', sqlerrm;
end $$;
