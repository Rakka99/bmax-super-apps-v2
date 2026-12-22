-- =============================================================================
-- phase_64: PERBAIKAN FINAL RANKING BILLER DI SERVER (phase_54/61/62 tidak efektif)
-- =============================================================================
-- BUKTI REST (25 Sep 2026, proyek pcvzfthpbytrydsvrhtg):
--   1) rpc app_get_biller_ranking -> 42501 "permission denied for view biller_ranking"
--      => fungsi ADA (kalau tidak ada, jadi 42P01/PGRST202). Masalah: hak SELECT pada
--         view `biller_ranking` untuk role yang memanggil (SECURITY INVOKER path).
--   2) rpc app_get_my_biller_rank -> PGRST202 "Could not find the function
--      public.app_get_my_biller_rank(p_period) in the schema cache"
--      => fungsi BELUM ADA (phase_61/62 tidak pernah dieksekusi efektif).
--   3) GET view biller_ranking -> 42501 (objek ADA; objek hilang jadi 42P01).
--
-- YANG DILAKUKAN (semua idempotent, aman dijalankan berulang):
--   LANGKAH 1  Audit state read-only (jenis objek, hak, keberadaan fungsi).
--   LANGKAH 2  GRANT SELECT view/matview biller_ranking -> authenticated + service_role.
--   LANGKAH 3  CREATE OR REPLACE FUNCTION app_get_my_biller_rank(text) — read-only,
--              SECURITY DEFINER, hanya baris agregat milik pemanggil + GRANT EXECUTE.
--   LANGKAH 4  Verifikasi uji panggil kedua RPC + NOTIFY pgrst 'reload schema'
--              (wajib: tanpa ini PostgREST masih menyimpan cache lama -> tetap 404).
--
-- TIDAK DIUBAH: tabel billings/customers/profiles (tanpa UPDATE/DDL), RLS, formula
-- tagihan, saldo dashboard, IRISAN (phase_63), autentikasi.
-- =============================================================================

-- ---------------------------------------------------------------------------
-- LANGKAH 1 — AUDIT STATE (read-only)
-- ---------------------------------------------------------------------------
select
    '1a. state objek ranking' as langkah,
    to_regclass('public.biller_ranking')                                    as objek_ranking,
    -- relkind: 'v' = view, 'm' = materialized view, 'r' = tabel
    (select relkind::text from pg_class where oid = to_regclass('public.biller_ranking')) as jenis_objek,
    to_regprocedure('public.app_get_biller_ranking(text)')                  as rpc_ranking_ada,
    to_regprocedure('public.app_get_my_biller_rank(text)')                  as rpc_peringkat_saya_ada,
    to_regprocedure('public.current_profile_biller_id()')                   as helper_biller_id_ada;

select
    '1b. hak baca view biller_ranking' as langkah,
    has_table_privilege('authenticated'::regrole, 'public.biller_ranking', 'SELECT') as authenticated_boleh_baca,
    has_table_privilege('service_role'::regrole,  'public.biller_ranking', 'SELECT') as service_boleh_baca,
    has_table_privilege('anon'::regrole,          'public.biller_ranking', 'SELECT') as anon_boleh_baca_harusnya_false;

-- ---------------------------------------------------------------------------
-- LANGKAH 2 — GRANT SELECT view biller_ranking (penyebab 42501/401)
-- Bekerja untuk view maupun matview. anon TETAP dilarang (tanpa login).
-- ---------------------------------------------------------------------------
do $$
declare
    target text;
    kind   text;
begin
    if to_regclass('public.biller_ranking') is null then
        raise exception 'public.biller_ranking TIDAK ADA — kirim hasil LANGKAH 1a ke developer.';
    end if;

    select c.relkind::text into kind from pg_class c where c.oid = to_regclass('public.biller_ranking');
    target := case when kind = 'm' then 'public.biller_ranking (MATERIALIZED VIEW)' else 'public.biller_ranking (VIEW)' end;

    revoke all on public.biller_ranking from anon;
    grant select on public.biller_ranking to authenticated, service_role;

    raise notice 'LANGKAH 2 OK: % -> GRANT SELECT ke authenticated + service_role', target;
end $$;

-- ---------------------------------------------------------------------------
-- LANGKAH 3 — (RE)BUAT FUNGSI PERINGKAT SAYA (penyebab PGRST202/404)
-- Read-only, SECURITY DEFINER, mengembalikan HANYA baris agregat milik pemanggil.
-- Bentuk return = kontrak aplikasi (MyBillerRankDto phase_61/62).
-- ---------------------------------------------------------------------------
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
            lower(trim(coalesce(b.biller_id, '')))                                  as biller_id,
            count(*)::bigint                                                        as billing_count,
            count(*) filter (where upper(coalesce(b.status, '')) = 'PAID')::bigint  as paid_count,
            count(*) filter (where upper(coalesce(b.status, '')) <> 'PAID')::bigint as unpaid_count,
            coalesce(sum(coalesce(b.amount, 0)), 0)::numeric                        as total_rptag,
            coalesce(sum(case when upper(coalesce(b.status, '')) = 'PAID'
                              then coalesce(b.amount, 0) else 0 end), 0)::numeric   as paid_rptag,
            coalesce(sum(case when upper(coalesce(b.status, '')) <> 'PAID'
                              then coalesce(b.amount, 0) else 0 end), 0)::numeric   as unpaid_rptag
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
        (select count(*)::bigint from ranked)                                        as total_billers,
        r.billing_count,
        r.paid_count,
        r.unpaid_count,
        round(case when r.billing_count > 0
                   then r.paid_count::numeric * 100.0 / r.billing_count else 0 end, 2) as payment_rate_pct,
        r.total_rptag,
        r.paid_rptag,
        r.unpaid_rptag,
        p_period                                                                     as period
    from ranked r, me
    where r.biller_id = me.biller_id;
$$;

do $$
begin
    if to_regprocedure('public.app_get_my_biller_rank(text)') is null then
        raise exception 'Gagal membuat public.app_get_my_biller_rank(text) — periksa pesan error di atas.';
    end if;

    grant execute on function public.app_get_my_biller_rank(text) to authenticated, service_role;
    revoke execute on function public.app_get_my_biller_rank(text) from anon, public;

    raise notice 'LANGKAH 3 OK: public.app_get_my_biller_rank(text) tersedia untuk authenticated/service_role.';
end $$;

-- ---------------------------------------------------------------------------
-- LANGKAH 4 — VERIFIKASI UJI PANGGIL + RELOAD SCHEMA CACHE POSTGREST
-- ---------------------------------------------------------------------------
-- Uji 1: RPC ranking (sebelumnya 42501). Harus mengembalikan baris biller periode 202609.
select * from public.app_get_biller_ranking('202609') limit 5;

-- Uji 2: RPC peringkat saya (sebelumnya PGRST202). Jalankan sebagai sesi authenticated;
-- bila dijalankan dari SQL Editor dashboard (bukan sesi user), auth.uid() kosong sehingga
-- hasil bisa 0 baris — itu NORMAL dan BUKAN error. Uji sesungguhnya lewat aplikasi.
select * from public.app_get_my_biller_rank('202609');

-- Matriks hak akhir:
select
    '4c. matriks hak akhir' as langkah,
    has_table_privilege('authenticated'::regrole, 'public.biller_ranking', 'SELECT')                       as authenticated_baca_view,
    has_function_privilege('authenticated'::regrole, to_regprocedure('public.app_get_my_biller_rank(text)'), 'EXECUTE') as authenticated_execute_rank,
    to_regprocedure('public.app_get_my_biller_rank(text)') is not null                                     as fungsi_rank_ada;

-- WAJIB di akhir: segarkan schema cache PostgREST supaya RPC baru langsung terlihat
-- (tanpa ini, aplikasi masih menerima PGRST202 beberapa saat ke depan).
notify pgrst, 'reload schema';

-- =============================================================================
-- SELESAI. Verifikasi dari aplikasi: Sinkronisasi -> PERIKSA ULANG.
--   Panel diagnostik harus penuh 5/5:
--     1) KPI periode          (sudah baik)
--     2) Ranking biller (RPC) -> "N biller pada periode ..."   (sebelumnya gagal 42501)
--     3) Peringkat saya       -> "Peringkat X dari Y biller"    (sebelumnya PGRST202)
--     4,5) probe lainnya      (sudah baik)
--   Dashboard -> PERINGKAT SAYA terisi; Ranking Biller terisi leaderboard.
-- =============================================================================
