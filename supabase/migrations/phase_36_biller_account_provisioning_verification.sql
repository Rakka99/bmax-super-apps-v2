-- Phase 36: Biller account provisioning/readiness verification.
-- This function is intentionally an audit only: it never creates users or changes passwords.
-- Auth users must be provisioned through Supabase Auth/Admin tooling, never from the Android client.

create or replace function public.get_biller_account_readiness()
returns table(
    biller_id text,
    username text,
    full_name text,
    email text,
    profile_active boolean,
    biller_active boolean,
    auth_user_exists boolean,
    email_confirmed boolean,
    password_configured boolean,
    mapping_valid boolean,
    ready boolean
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
    select
        p.biller_id,
        p.username,
        p.full_name,
        p.email,
        p.active as profile_active,
        coalesce(b.active, false) as biller_active,
        (u.id is not null) as auth_user_exists,
        (u.email_confirmed_at is not null) as email_confirmed,
        (coalesce(length(u.encrypted_password), 0) > 0) as password_configured,
        (b.username is not null and b.active = true and p.biller_id = b.username) as mapping_valid,
        (
            p.active = true
            and b.username is not null
            and b.active = true
            and p.biller_id = b.username
            and u.id is not null
            and u.email_confirmed_at is not null
            and coalesce(length(u.encrypted_password), 0) > 0
            and u.deleted_at is null
            and (u.banned_until is null or u.banned_until < now())
        ) as ready
    from public.profiles p
    left join public.billers b on b.username = p.biller_id
    left join auth.users u on u.id = p.id
    where p.role::text = 'BILLER'
    order by p.username;
end;
$$;

revoke all on function public.get_biller_account_readiness() from public;
revoke all on function public.get_biller_account_readiness() from anon;
grant execute on function public.get_biller_account_readiness() to authenticated;

comment on function public.get_biller_account_readiness() is
'Admin/Supervisor-only Biller account readiness audit. Verifies Auth/Profile/Biller mapping and password hash presence without exposing passwords or mutating Auth.';
