-- Optimasi RPC dashboard: app_get_biller_ranking
-- Masalah: view biller_ranking memakai security_invoker=true, sehingga RLS
-- billings/billers dievaluasi untuk 85k baris pada setiap panggilan.
-- Terukur sebagai role ADMIN: 32.045 ms (838.543 buffer) sebelum perbaikan.
--
-- Perbaikan:
--   1) RPC dijadikan SECURITY DEFINER (tetap memfilter role di dalam body).
--   2) Snapshot agregat current-month disimpan di materialized view
--      biller_ranking_mv dan di-refresh tiap menit oleh pg_cron.
--   3) View lama biller_ranking TIDAK diubah (kompatibilitas akses langsung).
--
-- Target: panggilan RPC < 5 ms; refresh MV ~400 ms/menit.

begin;

alter function public.app_get_biller_ranking(text) security definer;

create materialized view if not exists public.biller_ranking_mv as
select * from public.biller_ranking
with data;

create unique index if not exists biller_ranking_mv_id_key
    on public.biller_ranking_mv (id);

revoke all on public.biller_ranking_mv from anon, authenticated;
grant select on public.biller_ranking_mv to service_role;

create or replace function public.app_get_biller_ranking(p_period text default null)
returns table(
    rank integer,
    id uuid,
    username text,
    name text,
    code text,
    active boolean,
    period text,
    billing_count bigint,
    paid_count bigint,
    unpaid_count bigint,
    payment_rate_pct numeric,
    preventive_count bigint,
    corrective_count bigint,
    intersection_count bigint,
    total_amount numeric,
    paid_amount numeric,
    unpaid_amount numeric,
    total_rptag numeric,
    paid_rptag numeric,
    unpaid_rptag numeric
)
language sql
stable
security definer
set search_path to ''
as $function$
    select
        v.rank,
        v.id,
        v.username,
        v.name,
        v.code,
        v.active,
        v.period,
        v.billing_count,
        v.paid_count,
        v.unpaid_count,
        v.payment_rate_pct,
        v.preventive_count,
        v.corrective_count,
        v.intersection_count,
        v.total_amount,
        v.paid_amount,
        v.unpaid_amount,
        v.total_amount AS total_rptag,
        v.paid_amount  AS paid_rptag,
        v.unpaid_amount AS unpaid_rptag
    from public.biller_ranking_mv v
    where (p_period is null or v.period = p_period)
        and (
            public.current_profile_role() in ('ADMIN','SUPERVISOR')
            or lower(trim(v.username)) = lower(trim(public.current_profile_biller_id()))
        )
    order by v.rank;
$function$;

commit;

-- Jadwal refresh: setiap menit. Aman dijalankan berulang.
do $$
begin
    if exists (select 1 from cron.job where jobname = 'refresh-biller-ranking-mv') then
        perform cron.unschedule('refresh-biller-ranking-mv');
    end if;
    perform cron.schedule(
        'refresh-biller-ranking-mv',
        '* * * * *',
        'refresh materialized view concurrently public.biller_ranking_mv'
    );
end $$;

-- Verifikasi awal.
select now() as checked_at,
       (select count(*) from public.biller_ranking_mv) as mv_rows,
       (select count(*) from cron.job where jobname = 'refresh-biller-ranking-mv') as cron_rows,
       (select prosecdef from pg_proc p join pg_namespace n on n.oid=p.pronamespace
         where n.nspname='public' and p.proname='app_get_biller_ranking') as security_definer;
