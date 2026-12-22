-- Phase 71 — Pusat Operasional: snapshot kesehatan VPS/Docker/PostgreSQL/worker/Redis.
-- Read-only untuk aplikasi. Penulisan hanya oleh collector VPS memakai service role.
-- Tidak menyentuh tabel bisnis (customers/billings/payments) dan tidak mengubah Role Biller.

create table if not exists public.system_health_snapshots (
    id bigint generated always as identity primary key,
    captured_at timestamptz not null default now(),
    collector_version text not null default '1.0.0',
    payload jsonb not null
);

comment on table public.system_health_snapshots is
    'Snapshot metrik operasional dari collector VPS. Hanya dibaca via RPC admin_get_system_health.';

create index if not exists system_health_snapshots_captured_at_idx
    on public.system_health_snapshots (captured_at desc);

alter table public.system_health_snapshots enable row level security;

-- Tidak ada policy untuk anon/authenticated: klien tidak boleh membaca tabel mentah.
revoke all on public.system_health_snapshots from anon, authenticated;
grant all on public.system_health_snapshots to service_role;
grant usage, select on sequence public.system_health_snapshots_id_seq to service_role;

create or replace function public.admin_get_system_health(p_limit integer default 48)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_role text;
    v_latest jsonb;
    v_history jsonb;
begin
    select p.role::text into v_role
    from public.profiles p
    where p.id = auth.uid() and p.active = true;

    if v_role is null or v_role not in ('ADMIN', 'SUPER_ADMIN') then
        raise exception 'FORBIDDEN_NOT_ADMIN' using errcode = '42501';
    end if;

    select s.payload || jsonb_build_object(
        'captured_at', s.captured_at,
        'collector_version', s.collector_version
    )
    into v_latest
    from public.system_health_snapshots s
    order by s.captured_at desc
    limit 1;

    select coalesce(jsonb_agg(x order by x->>'captured_at' desc), '[]'::jsonb)
    into v_history
    from (
        select s.payload || jsonb_build_object(
            'captured_at', s.captured_at,
            'collector_version', s.collector_version
        ) as x
        from public.system_health_snapshots s
        order by s.captured_at desc
        limit least(greatest(coalesce(p_limit, 48), 1), 120)
    ) q;

    return jsonb_build_object(
        'latest', v_latest,
        'history', v_history,
        'generated_at', now()
    );
end;
$$;

revoke all on function public.admin_get_system_health(integer) from public;
grant execute on function public.admin_get_system_health(integer) to authenticated;

notify pgrst, 'reload schema';
