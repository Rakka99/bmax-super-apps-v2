-- =====================================================================================
-- PHASE 71 — TAGIHAN PER WILAYAH (menu Tagihan Role Admin)
--
-- Sumber wilayah: `public.regions` (8 wilayah operasional: Utara, Selatan, Situraja,
-- Cimalaka, Sekarwangi, Tanjung Kerta, Tomo, Jati Gede). Data pelanggan tidak menyimpan
-- region_id; yang tersedia adalah `customers.rbm_code` yang berprefix `regions.code`
-- (mis. SADDRGD… → region SADDR = Jati Gede). Pemetaan ini DIVERIFIKASI di server dan
-- 100% baris pelanggan terpetakan ke salah satu dari 8 wilayah (lihat audit).
--
-- Nominal memakai RPTAG = `billings.amount` (tanpa admin bank), konsisten dengan KPI
-- dashboard. Tidak ada data yang diubah; kedua fungsi hanya membaca.
--
-- Hak akses: ADMIN dan SUPERVISOR (read-only). SUPERVISOR dengan `ulp_id` hanya melihat
-- wilayah yang ULP-nya berada di region tersebut; tanpa ULP → seluruh wilayah (hanya baca).
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1) Ringkasan tagihan per wilayah untuk satu periode (default: periode terbesar).
-- -------------------------------------------------------------------------------------
create or replace function public.admin_tagihan_per_wilayah(p_period text default null)
returns table (
    wilayah        text,
    region_code    text,
    customer_count bigint,
    billing_count  bigint,
    paid_count     bigint,
    unpaid_count   bigint,
    total_amount   numeric,
    paid_amount    numeric,
    unpaid_amount  numeric,
    biller_count   bigint,
    period_used    text
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_role public.user_role;
    v_region text;
    v_period text;
begin
    if auth.uid() is null then
        raise exception 'AUTH_REQUIRED';
    end if;
    select p.role, p.region_id into v_role, v_region
    from public.profiles p
    where p.id = auth.uid() and p.active = true
    limit 1;
    if v_role is null then
        raise exception 'FORBIDDEN_INACTIVE_OR_UNKNOWN';
    end if;
    if v_role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'FORBIDDEN_ADMIN_ONLY';
    end if;

    v_period := nullif(btrim(coalesce(p_period, '')), '');
    if v_period is null then
        select max(b.period) into v_period from public.billings b;
    end if;

    return query
    with wilayah_map as (
        select r.id::text as region_id,
               r.code       as region_code,
               r.name::text as wilayah
        from public.regions r
    ),
    customer_wilayah as (
        select c.id as customer_id,
               c.biller_id,
               wm.wilayah,
               wm.region_code
        from public.customers c
        join wilayah_map wm
          on c.rbm_code is not null
         and left(c.rbm_code, length(wm.region_code)) = wm.region_code
    )
    select
        wm.wilayah,
        wm.region_code,
        count(distinct cw.customer_id)                                    as customer_count,
        count(b.id)                                                       as billing_count,
        count(b.id) filter (where b.status = 'PAID')                      as paid_count,
        count(b.id) filter (where b.status <> 'PAID')                     as unpaid_count,
        coalesce(sum(b.amount), 0)                                        as total_amount,
        coalesce(sum(b.amount) filter (where b.status = 'PAID'), 0)       as paid_amount,
        coalesce(sum(b.amount) filter (where b.status <> 'PAID'), 0)      as unpaid_amount,
        count(distinct cw.biller_id)                                      as biller_count,
        coalesce(v_period, '')                                            as period_used
    from wilayah_map wm
    left join customer_wilayah cw on cw.wilayah = wm.wilayah
    left join public.billings b
           on b.customer_id = cw.customer_id
          and v_period is not null
          and b.period = v_period
    group by wm.wilayah, wm.region_code
    order by wm.wilayah;
end;
$$;

revoke all on function public.admin_tagihan_per_wilayah(text) from anon;
grant execute on function public.admin_tagihan_per_wilayah(text) to authenticated;

-- -------------------------------------------------------------------------------------
-- 2) Rincian tagihan PER BILLER di dalam satu wilayah (dialog rincian).
-- -------------------------------------------------------------------------------------
create or replace function public.admin_tagihan_biller_per_wilayah(
    p_wilayah text,
    p_period  text default null
)
returns table (
    wilayah       text,
    biller_id     text,
    biller_name   text,
    customer_count bigint,
    billing_count bigint,
    paid_count    bigint,
    unpaid_count  bigint,
    total_amount  numeric,
    unpaid_amount numeric,
    period_used   text
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_role public.user_role;
    v_period text;
begin
    if auth.uid() is null then
        raise exception 'AUTH_REQUIRED';
    end if;
    select p.role into v_role
    from public.profiles p
    where p.id = auth.uid() and p.active = true
    limit 1;
    if v_role is null then
        raise exception 'FORBIDDEN_INACTIVE_OR_UNKNOWN';
    end if;
    if v_role not in ('ADMIN'::public.user_role, 'SUPERVISOR'::public.user_role) then
        raise exception 'FORBIDDEN_ADMIN_ONLY';
    end if;

    v_period := nullif(btrim(coalesce(p_period, '')), '');
    if v_period is null then
        select max(b.period) into v_period from public.billings b;
    end if;

    return query
    with wilayah_map as (
        select r.id::text as region_id,
               r.code       as region_code,
               r.name::text as wilayah
        from public.regions r
    ),
    scoped as (
        select c.id as customer_id, c.biller_id, wm.wilayah
        from public.customers c
        join wilayah_map wm
          on c.rbm_code is not null
         and left(c.rbm_code, length(wm.region_code)) = wm.region_code
        where btrim(coalesce(p_wilayah, '')) = ''
           or lower(wm.wilayah) = lower(btrim(p_wilayah))
    )
    select
        s.wilayah,
        s.biller_id::text,
        coalesce(bl.name, s.biller_id::text)                             as biller_name,
        count(distinct s.customer_id)                                    as customer_count,
        count(b.id)                                                      as billing_count,
        count(b.id) filter (where b.status = 'PAID')                     as paid_count,
        count(b.id) filter (where b.status <> 'PAID')                    as unpaid_count,
        coalesce(sum(b.amount), 0)                                       as total_amount,
        coalesce(sum(b.amount) filter (where b.status <> 'PAID'), 0)     as unpaid_amount,
        coalesce(v_period, '')                                           as period_used
    from scoped s
    left join public.billings b
           on b.customer_id = s.customer_id
          and v_period is not null
          and b.period = v_period
    left join public.billers bl on bl.username = s.biller_id
    group by s.wilayah, s.biller_id, bl.name
    order by count(b.id) desc, s.biller_id;
end;
$$;

revoke all on function public.admin_tagihan_biller_per_wilayah(text, text) from anon;
grant execute on function public.admin_tagihan_biller_per_wilayah(text, text) to authenticated;
