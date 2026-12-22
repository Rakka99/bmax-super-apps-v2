-- Phase 37 — Biller Account Provisioning & Login Verification Gate
-- Aggregate readiness audit for all active Biller accounts.
-- Passwords are never exposed, exported, logged, or modified.

create or replace function public.get_biller_login_verification_summary()
returns table(
    active_billers bigint,
    active_biller_profiles bigint,
    auth_linked bigint,
    email_confirmed bigint,
    password_configured bigint,
    valid_mapping bigint,
    ready_accounts bigint,
    failed_accounts bigint,
    fully_ready boolean,
    verified_at timestamptz
)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
    v_role text;
begin
    if v_uid is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    select p.role::text into v_role
    from public.profiles p
    where p.id = v_uid and p.active = true;

    if coalesce(v_role, '') not in ('ADMIN','SUPERVISOR') then
        raise exception 'FORBIDDEN';
    end if;

    return query
    with active_b as (
        select b.username
        from public.billers b
        where b.active = true
    ),
    active_p as (
        select p.id, p.biller_id
        from public.profiles p
        where p.role::text = 'BILLER' and p.active = true
    ),
    checks as (
        select
            p.id,
            (u.id is not null) as auth_linked,
            (u.email_confirmed_at is not null) as email_confirmed,
            (coalesce(length(u.encrypted_password), 0) > 0) as password_configured,
            (b.username is not null and b.active = true and p.biller_id = b.username) as valid_mapping,
            (
                u.id is not null
                and u.email_confirmed_at is not null
                and coalesce(length(u.encrypted_password), 0) > 0
                and u.deleted_at is null
                and (u.banned_until is null or u.banned_until < now())
                and b.username is not null
                and b.active = true
                and p.biller_id = b.username
            ) as ready
        from active_p p
        left join auth.users u on u.id = p.id
        left join public.billers b on b.username = p.biller_id
    )
    select
        (select count(*) from active_b),
        (select count(*) from active_p),
        count(*) filter (where c.auth_linked),
        count(*) filter (where c.email_confirmed),
        count(*) filter (where c.password_configured),
        count(*) filter (where c.valid_mapping),
        count(*) filter (where c.ready),
        count(*) filter (where not c.ready),
        (
            (select count(*) from active_b) = (select count(*) from active_p)
            and (select count(*) from active_p) = count(*) filter (where c.ready)
        ),
        now()
    from checks c;
end;
$$;

revoke all on function public.get_biller_login_verification_summary() from public;
revoke all on function public.get_biller_login_verification_summary() from anon;
grant execute on function public.get_biller_login_verification_summary() to authenticated;
