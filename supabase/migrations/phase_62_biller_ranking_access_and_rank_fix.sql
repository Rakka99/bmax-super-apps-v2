-- =============================================================================
-- phase_62: PERBAIKAN PASTI — AKSES RANKING BILLER (401) & FUNGSI PERINGKAT SAYA (404)
-- =============================================================================
-- TEMUAN DIAGNOSTIK (dibuktikan lewat REST API proyek yang dipakai aplikasi,
-- host: pcvzfthpbytrydsvrhtg.supabase.co, per 24 Sep 2026):
--
--   1) RPC app_get_biller_ranking  -> HTTP 401, SQLSTATE 42501
--        "permission denied for view biller_ranking"
--      Artinya: fungsinya ADA dan TEREKSEKUSI, tetapi role pemanggil tidak punya
--      hak SELECT pada view sumber. Jadi ini murni masalah GRANT, bukan fungsi hilang.
--
--   2) RPC app_get_my_biller_rank  -> HTTP 404, kode PGRST202
--        "Could not find the function public.app_get_my_biller_rank(p_period)
--         in the schema cache"
--      Pembanding di proyek yang SAMA (bukti pembeda):
--        * get_operational_dashboard_stats -> 42501 "permission denied for FUNCTION"
--          (fungsi ADA, hanya grant-nya kurang)
--        * app_get_my_biller_rank          -> PGRST202 "not found"
--      Pola 42501 vs PGRST202 itu yang memisahkan "grant kurang" dari "fungsi tidak ada".
--      Maka: fase_61 BELUM benar-benar terpasang di proyek ini (kemungkinan besar SQL-nya
--      dijalankan di proyek Supabase yang berbeda, atau yang tereksekusi hanya sebagian
--      teks di SQL Editor).
--
--   3) Dependensi phase_61 AMAN: current_profile_biller_id() ada di proyek ini
--      (terbukti 42501 = ada di schema cache, hanya anon tidak boleh memanggil).
--
--   4) Penyebab phase_54 bisa "Success tetapi tidak berefek": penjaga
--        IF EXISTS (SELECT 1 FROM information_schema.views WHERE ...)
--      TIDAK melihat MATERIALIZED VIEW (matview tidak terdaftar di information_schema.views),
--      dan pada PostgreSQL informasi itu juga terfilter oleh hak akses role pemanggil.
--      Bila biller_ranking berupa matview, seluruh blok GRANT dilewati tanpa error apa pun.
--      Script ini memakai pg_class + to_regclass (menjangkau view, matview, dan tabel) dan
--      BERISIK: kalau objeknya tidak ditemukan, ia RAISE EXCEPTION (tidak bisa diam-diam sukses).
--
-- ISI SCRIPT (semua aman & idempotent — tidak ada DDL tabel/kolom, tidak mengubah RLS/data):
--   LANGKAH 1  Audit sidik jari proyek (read-only) — pastikan ini proyek yang BENAR.
--   LANGKAH 2  Perbaikan hak baca view biller_ranking (GRANT SELECT ke authenticated).
--   LANGKAH 3  (Re)buat fungsi public.app_get_my_biller_rank(text) + grant.
--   LANGKAH 4  Verifikasi (harus true/true) + segarkan schema cache PostgREST.
--
-- CARA PAKAI: Supabase -> SQL Editor proyek pcvzfthpbytrydsvrhtg -> New query ->
--            tempel SELURUH isi file ini (jangan menyeleksi sebagian) -> Run.
--
-- CATATAN: definisi view `biller_ranking` tidak ada di repo ini (dibuat di luar repo).
-- Bila view itu suatu saat di-DROP lalu dibuat ulang, GRANT-nya ikut hilang dan error 401
-- bisa muncul lagi. Solusinya cukup jalankan ulang file ini (idempotent), atau tambahkan
-- GRANT SELECT ... TO authenticated pada skrip yang membuat ulang view tersebut.
-- =============================================================================

-- =============================================================================
-- LANGKAH 1 — SIDIK JARI PROYEK (read-only; tidak mengubah apa pun)
-- Aplikasi melihat periode 202609 dengan 1281 baris (1078 lunas / 203 belum).
-- Bila angka di bawah ini BEDA JAUH, berarti SQL Editor Anda terhubung ke PROYEK LAIN.
-- =============================================================================
select
    '1. sidik jari proyek'                          as langkah,
    (select count(*) from public.billings where period = '202609')            as billing_202609,
    (select count(*) from public.billings where period = '202609'
       and upper(coalesce(status, '')) = 'PAID')                              as lunas_202609,
    (select count(*) from public.billings where period = '202609'
       and upper(coalesce(status, '')) <> 'PAID')                             as belum_202609,
    (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where n.nspname = 'public' and p.proname = 'app_get_my_biller_rank')    as fungsi_61_sudah_ada,
    (select coalesce(relkind::text, '-') from pg_class
      where oid = to_regclass('public.biller_ranking'))                       as jenis_objek_ranking,
    (select count(*) from public.billings)                                    as total_billing_semua_periode;

-- =============================================================================
-- LANGKAH 2 — PERBAIKI HAK BACA VIEW RANKING (penyebab 401)
-- Menjangkau view (v), matview (m), dan tabel (r). Gagal BERISIK bila objek tidak ada.
-- =============================================================================
do $$
declare
    target   regclass;
    kind     "char";
    owner    text;
begin
    select c.oid::regclass, c.relkind
      into target, kind
      from pg_class c
      join pg_namespace n on n.oid = c.relnamespace
     where n.nspname = 'public'
       and c.relname = 'biller_ranking'
     limit 1;

    if target is null then
        raise exception using
            message = 'public.biller_ranking TIDAK ADA di database ini.',
            detail  = 'Aplikasi memakai proyek Supabase dengan host pcvzfthpbytrydsvrhtg.supabase.co.',
            hint    = 'Anda hampir pasti menjalankan SQL di PROYEK YANG BERBEDA. Buka SQL Editor pada proyek yang benar, lalu jalankan file ini dari awal.';
    end if;

    select pg_get_userbyid(c.relowner) into owner from pg_class c where c.oid = target;

    -- Role aplikasi yang login (authenticated) + service_role untuk job backend.
    execute format('grant select on %s to authenticated, service_role', target);

    -- Ranking bersifat per-sesi: jangan diekspos ke role anon (tanpa login).
    execute format('revoke all on %s from anon', target);

    raise notice 'LANGKAH 2 OK: % (relkind=%, owner=%) -> GRANT SELECT authenticated, service_role; REVOKE anon',
        target, kind, owner;
end $$;

-- =============================================================================
-- LANGKAH 3 — (RE)BUAT FUNGSI PERINGKAT SAYA (penyebab 404)
-- CREATE OR REPLACE = idempotent. Read-only, SECURITY DEFINER, hanya mengembalikan
-- baris agregat milik akun pemanggil (tidak pernah mengekspos baris biller lain).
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

do $$
begin
    if to_regprocedure('public.app_get_my_biller_rank(text)') is null then
        raise exception 'Gagal membuat public.app_get_my_biller_rank(text) — periksa pesan error di atas.';
    end if;

    grant execute on function public.app_get_my_biller_rank(text) to authenticated, service_role;
    revoke execute on function public.app_get_my_biller_rank(text) from anon, public;

    raise notice 'LANGKAH 3 OK: public.app_get_my_biller_rank(text) tersedia untuk authenticated/service_role.';
end $$;

-- =============================================================================
-- LANGKAH 4 — VERIFIKASI + SEGARKAN CACHE POSTGREST
-- Hasil yang diharapkan: benar_rank = true, boleh_baca_view = true,
--                        boleh_execute_rank = true, jenis_objek = v atau m.
-- =============================================================================
select
    '2. verifikasi'                                                                as langkah,
    to_regprocedure('public.app_get_my_biller_rank(text)') is not null             as benar_rank,
    has_function_privilege('authenticated',
        to_regprocedure('public.app_get_my_biller_rank(text)'), 'EXECUTE')         as boleh_execute_rank,
    has_table_privilege('authenticated',
        to_regclass('public.biller_ranking'), 'SELECT')                            as boleh_baca_view,
    (select relkind::text from pg_class where oid = to_regclass('public.biller_ranking')) as jenis_objek,
    (select string_agg(attname, ', ' order by attnum)
       from pg_attribute
      where attrelid = to_regclass('public.biller_ranking')
        and attnum > 0 and not attisdropped)                                       as kolom_view;

-- PostgREST menyimpan cache skema. Supabase biasanya otomatis menyegarkan lewat event
-- trigger DDL, tetapi perintah ini memastikan RPC baru langsung terlihat.
notify pgrst, 'reload schema';

-- =============================================================================
-- SELESAI. Setelah ini buka aplikasi BMAX -> halaman Sinkronisasi Data ->
-- tombol PERIKSA ULANG: harus muncul "5/5 pemeriksaan OK" dengan
--   * Ranking biller (RPC)  : "<n> biller pada periode 202609"
--   * Peringkat saya        : "Peringkat X dari Y biller"
-- lalu buka menu Laporan: kartu PERINGKAT SAYA menampilkan nomor asli (bukan "—").
-- =============================================================================
