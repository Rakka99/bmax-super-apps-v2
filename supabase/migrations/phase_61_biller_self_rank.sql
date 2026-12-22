-- =============================================================================
-- phase_61: PERINGKAT SAYA (RANKING BILLER) — KHUSUS BACA, TANPA PERUBAHAN SCHEMA
-- -----------------------------------------------------------------------------
-- Gejala: di menu "Laporan" (Ranking & Kinerja Biller), biller tidak dapat melihat
-- nomor peringkatnya. RPC `app_get_biller_ranking` untuk sesi biller hanya
-- mengembalikan SATU baris (baris miliknya sendiri), sehingga nomor `rank` dihitung
-- di dalam himpunan satu baris itu (selalu 1) dan bukan peringkat sebenarnya.
--
-- Solusi: satu fungsi baca yang menghitung POSISI akun pemanggil terhadap SELURUH
-- biller pada periode berjalan, lalu hanya mengembalikan baris agregat miliknya
-- (tidak ada baris biller lain yang diekspos ke aplikasi).
--
-- Isi file ini TIDAK mengubah data maupun struktur:
--   * tidak ada CREATE/ALTER/DROP TABLE, tidak ada kolom baru, tidak ada RLS diubah;
--   * hanya CREATE OR REPLACE FUNCTION (read-only, STABLE, SECURITY DEFINER) + GRANT.
-- Aman dijalankan berulang (idempotent). Jalankan di Supabase SQL Editor.
-- =============================================================================

create or replace function public.app_get_my_biller_rank(p_period text)
returns table (
    rank            bigint,
    total_billers   bigint,
    billing_count   bigint,
    paid_count      bigint,
    unpaid_count    bigint,
    payment_rate_pct numeric,
    total_rptag     numeric,
    paid_rptag      numeric,
    unpaid_rptag    numeric,
    period          text
)
language sql
stable
security definer
set search_path = public
as $$
    with me as (
        select lower(trim(coalesce(
                   public.current_profile_biller_id(),
                   (select p.biller_id from public.profiles p where p.id = auth.uid())
               ))) as biller_id
    ),
    agg as (
        select
            lower(trim(coalesce(b.biller_id, '')))                                              as biller_id,
            count(*)::bigint                                                                    as billing_count,
            count(*) filter (where upper(coalesce(b.status, '')) = 'PAID')::bigint              as paid_count,
            count(*) filter (where upper(coalesce(b.status, '')) <> 'PAID')::bigint             as unpaid_count,
            coalesce(sum(coalesce(b.amount, 0)), 0)::numeric                                    as total_rptag,
            coalesce(sum(case when upper(coalesce(b.status, '')) = 'PAID'
                              then coalesce(b.amount, 0) else 0 end), 0)::numeric               as paid_rptag,
            coalesce(sum(case when upper(coalesce(b.status, '')) <> 'PAID'
                              then coalesce(b.amount, 0) else 0 end), 0)::numeric               as unpaid_rptag
        from public.billings b
        where b.period = p_period
        group by 1
    ),
    ranked as (
        select
            a.*,
            row_number() over (
                order by
                    case when a.billing_count > 0
                         then a.paid_count::numeric / a.billing_count else 0 end desc,
                    a.paid_count desc,
                    a.biller_id asc
            )::bigint as rank
        from agg a
        where a.biller_id <> ''
    )
    select
        r.rank,
        (select count(*)::bigint from ranked)                                                   as total_billers,
        r.billing_count,
        r.paid_count,
        r.unpaid_count,
        round(case when r.billing_count > 0
                   then r.paid_count::numeric * 100.0 / r.billing_count else 0 end, 2)          as payment_rate_pct,
        r.total_rptag,
        r.paid_rptag,
        r.unpaid_rptag,
        p_period                                                                                as period
    from ranked r, me
    where r.biller_id = me.biller_id;
$$;

-- Hanya role login aplikasi yang boleh memanggil; pemanggil tidak pernah menerima
-- baris biller lain (hanya posisi agregat akunnya sendiri).
grant execute on function public.app_get_my_biller_rank(text) to authenticated;
revoke execute on function public.app_get_my_biller_rank(text) from anon;
