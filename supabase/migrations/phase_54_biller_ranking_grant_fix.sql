-- =============================================================================
-- phase_54: PERBAIKAN GRANT RANKING BILLER
-- -----------------------------------------------------------------------------
-- Gejala: dashboard "Ranking tidak dapat dimuat". Audit sesi perangkat menunjukkan
-- RPC `app_get_biller_ranking` gagal dengan:
--     permission denied for view biller_ranking
-- Artinya role `authenticated` kehilangan GRANT SELECT pada view `biller_ranking`
-- yang dipakai fungsi tersebut (view dulu pernah di-REVOKE dari PUBLIC).
--
-- File ini TIDAK mengubah schema: tidak CREATE/ALTER/DROP TABLE, tidak menyentuh
-- kolom, tidak mengubah RLS tabel dasar. Hanya memulihkan hak EKSEKUSI/SELECT
-- untuk role aplikasi yang sudah ada. Aman dijalankan berulang (idempotent).
-- Jalankan di Supabase SQL Editor dengan koneksi role admin/owner.
-- =============================================================================

-- 1) Kembalikan hak baca view ranking untuk role aplikasi (bila view-nya ada).
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.views
             WHERE table_schema = 'public' AND table_name = 'biller_ranking') THEN
    EXECUTE 'GRANT SELECT ON public.biller_ranking TO authenticated';
    EXECUTE 'GRANT SELECT ON public.biller_ranking TO anon';
  END IF;
END $$;

-- 2) Pastikan fungsi ranking yang dipakai aplikasi dapat dieksekusi role login.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
             WHERE n.nspname = 'public' AND p.proname = 'app_get_biller_ranking') THEN
    EXECUTE 'GRANT EXECUTE ON FUNCTION public.app_get_biller_ranking(text) TO authenticated';
    EXECUTE 'GRANT EXECUTE ON FUNCTION public.app_get_biller_ranking(text) TO anon';
  END IF;

  IF EXISTS (SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
             WHERE n.nspname = 'public' AND p.proname = 'get_operational_biller_rankings') THEN
    EXECUTE 'GRANT EXECUTE ON FUNCTION public.get_operational_biller_rankings(text) TO authenticated';
  END IF;
END $$;

-- 3) Diagnosis opsional (tanpa perubahan): cek pemilik view & hak saat ini.
--    Jalankan manual bila masih gagal:
--      select grantee, privilege_type from information_schema.role_view_grants
--      where table_schema='public' and table_name='biller_ranking';
