-- =============================================================================
-- PHASE 115 - STATUS RIWAYAT CETAK MENGIKUTI BILLING TERKINI
-- =============================================================================
-- Masalah: invoice_print_logs.payment_status adalah snapshot saat invoice dicetak.
-- Jika billing berubah menjadi PAID setelah cetak, backoffice masih menampilkan
-- BELUM DIBAYAR. RPC baca di bawah menghitung status dari public.billings terkini:
--   * semua periode pada log PAID -> LUNAS
--   * ada periode UNPAID / billing hilang -> BELUM DIBAYAR
--   * periode kosong -> fallback snapshot lama
-- Tidak ada perubahan pada tabel log; histori cetak tetap utuh.
-- =============================================================================

begin;

create or replace function public.admin_invoice_print_logs(
    p_from timestamptz default null,
    p_to timestamptz default null,
    p_biller text default null,
    p_search text default null,
    p_limit integer default 50,
    p_offset integer default 0
)
returns table (
    id uuid,
    biller_id text,
    username text,
    full_name text,
    ulp_name text,
    transaction_id text,
    customer_id text,
    customer_name text,
    period text,
    category text,
    amount bigint,
    admin_bank bigint,
    penalty bigint,
    total_amount bigint,
    payment_method text,
    payment_status text,
    stand_meter text,
    tarif_daya text,
    meter_no text,
    printed_at timestamptz,
    recorded_at timestamptz,
    app_version text,
    paper_width integer,
    total_count bigint
)
language plpgsql
security definer
set search_path = public
as $$
declare
    v_me public.profiles%rowtype;
    v_from timestamptz := coalesce(p_from, now() - interval '7 days');
    v_to timestamptz := coalesce(p_to, now() + interval '1 day');
    v_biller text := btrim(coalesce(p_biller, ''));
    v_q text := btrim(coalesce(p_search, ''));
    v_lim integer := least(greatest(coalesce(p_limit, 50), 1), 200);
    v_off integer := greatest(coalesce(p_offset, 0), 0);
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
    if v_from >= v_to then
        return;
    end if;

    return query
    select
        l.id,
        coalesce(l.biller_id, p.biller_id),
        coalesce(l.username, p.username),
        coalesce(l.full_name, p.full_name),
        coalesce(u.name, p.ulp_id),
        l.transaction_id,
        l.customer_id,
        l.customer_name,
        l.period,
        l.category,
        l.amount,
        l.admin_bank,
        l.penalty,
        l.total_amount,
        l.payment_method,
        case
            when live.period_count > 0 and live.all_paid then 'LUNAS'
            when live.period_count > 0 then 'BELUM DIBAYAR'
            else l.payment_status
        end as payment_status,
        l.stand_meter,
        l.tarif_daya,
        l.meter_no,
        l.printed_at,
        l.recorded_at,
        l.app_version,
        l.paper_width,
        count(*) over () as total_count
    from public.invoice_print_logs l
    join public.profiles p on p.id = l.profile_id
    left join public.ulps u on u.id::text = p.ulp_id
    left join public.customers c on c.id_pelanggan = l.customer_id
    left join lateral (
        select
            count(*)::int as period_count,
            bool_and(coalesce(b.status = 'PAID', false)) as all_paid
        from regexp_split_to_table(coalesce(l.period, ''), ',') part
        left join public.billings b
            on b.customer_id = c.id
           and b.period = btrim(part)
        where btrim(part) <> ''
    ) live on true
    where p.role = 'BILLER'::public.user_role
      and l.printed_at >= v_from
      and l.printed_at < v_to
      and (
          (v_me.role = 'ADMIN'::public.user_role and v_me.ulp_id is null)
          or coalesce(p.ulp_id, public.ulp_legacy_id()) = v_me.ulp_id
      )
      and (
          v_biller = ''
          or l.biller_id = v_biller
          or l.username = v_biller
          or l.profile_id::text = v_biller
      )
      and (
          v_q = ''
          or l.customer_id ilike '%' || v_q || '%'
          or coalesce(l.customer_name, '') ilike '%' || v_q || '%'
          or l.transaction_id ilike '%' || v_q || '%'
      )
    order by l.printed_at desc, l.id desc
    limit v_lim offset v_off;
end;
$$;

revoke all on function public.admin_invoice_print_logs(
    timestamptz, timestamptz, text, text, integer, integer
) from public, anon;
grant execute on function public.admin_invoice_print_logs(
    timestamptz, timestamptz, text, text, integer, integer
) to authenticated;

commit;
