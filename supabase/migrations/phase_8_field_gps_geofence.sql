-- Phase 8: Field GPS / geofence validation
-- Keeps existing UI and RPC signature. Server validates authenticated operator scope and target radius.

create or replace function public.record_field_visit(
    p_visit_id uuid,
    p_customer_id text,
    p_status text,
    p_latitude double precision,
    p_longitude double precision,
    p_notes text,
    p_visited_at timestamptz,
    p_client_operation_id text
)
returns void
language plpgsql
security definer
set search_path = public, extensions
as $$
declare
    v_role public.user_role;
    v_active boolean;
    v_customer_uuid uuid;
    v_biller_id text;
    v_ulp_id text;
    v_target extensions.geography;
    v_distance double precision;
begin
    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;

    select role, active into v_role, v_active
    from public.profiles where id = auth.uid() limit 1;
    if v_active is distinct from true then
        raise exception 'User inactive';
    end if;

    select id, biller_id, ulp_id into v_customer_uuid, v_biller_id, v_ulp_id
    from public.customers where id_pelanggan = p_customer_id limit 1;
    if v_customer_uuid is null then
        raise exception 'Customer not found';
    end if;

    if v_role = 'BILLER'::public.user_role then
        if v_biller_id is null or v_biller_id <> coalesce((select biller_id from public.profiles where id = auth.uid()), '') then
            raise exception 'Customer is outside biller scope';
        end if;
    elsif v_role = 'SUPERVISOR'::public.user_role then
        if v_ulp_id is not null and coalesce((select ulp_id from public.profiles where id = auth.uid()), '') <> v_ulp_id then
            raise exception 'Customer is outside ULP scope';
        end if;
    elsif v_role <> 'ADMIN'::public.user_role then
        raise exception 'Unauthorized role';
    end if;

    select koordinat into v_target from public.customers where id = v_customer_uuid;

    if v_target is not null and p_latitude between -90 and 90 and p_longitude between -180 and 180 then
        v_distance := ST_Distance(v_target, ST_SetSRID(ST_MakePoint(p_longitude, p_latitude), 4326)::extensions.geography);
        if v_distance > 250 then
            raise exception 'Outside geofence: % meters', round(v_distance);
        end if;
    end if;

    insert into public.field_visits (
        id, customer_id, biller_id, ulp_id, status, notes, latitude, longitude, visited_at, client_operation_id
    ) values (
        p_visit_id, v_customer_uuid,
        (select biller_id from public.profiles where id = auth.uid()),
        (select ulp_id from public.profiles where id = auth.uid()),
        p_status, p_notes, p_latitude, p_longitude, p_visited_at, p_client_operation_id
    )
    on conflict (client_operation_id) do nothing;
end;
$$;

revoke execute on function public.record_field_visit(uuid,text,text,double precision,double precision,text,timestamptz,text) from anon;
grant execute on function public.record_field_visit(uuid,text,text,double precision,double precision,text,timestamptz,text) to authenticated;
