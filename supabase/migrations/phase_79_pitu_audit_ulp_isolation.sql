-- ============================================================================
-- phase_79 — Isolasi realtime `pitu_inquiry_audit` per ULP (lanes 53511/53517)
-- Tanggal  : 2026-11-16
-- Konteks  : UI (SyncScreen) subscribe Realtime `pitu_inquiry_audit`.
--            Policy lama membocorkan baris lintas ULP:
--              policy pitu_inquiry_audit_select_authenticated
--              FOR SELECT TO authenticated USING (true)
--            → user 53517 bisa menerima hasil inquiry pelanggan 53511 (dan
--            sebaliknya) lewat websocket realtime.
-- Solusi   : policy SELECT scoped — ADMIN semua; BILLER hanya baris biller
--            sendiri; SUPERVISOR hanya baris biller dalam ULP-nya.
--            Tanpa perubahan skema; service_role (engine/worker) tetap bypass.
-- Reversibel: lihat bagian ROLLBACK di bawah (kembalikan policy lama).
-- ============================================================================

BEGIN;

-- (backup state lama tertanam pada komentar di atas; definisi persis:
--  CREATE POLICY pitu_inquiry_audit_select_authenticated
--    ON public.pitu_inquiry_audit FOR SELECT TO authenticated USING (true);)

DROP POLICY IF EXISTS pitu_inquiry_audit_select_scoped ON public.pitu_inquiry_audit;
DROP POLICY IF EXISTS pitu_inquiry_audit_select_authenticated ON public.pitu_inquiry_audit;

CREATE POLICY pitu_inquiry_audit_select_scoped
  ON public.pitu_inquiry_audit
  FOR SELECT TO authenticated
  USING (
    (SELECT current_profile_role()) = 'ADMIN'
    OR (
      (SELECT current_profile_role()) = 'BILLER'
      AND lower(trim(biller_id)) = lower(trim((SELECT current_profile_biller_id())))
    )
    OR (
      (SELECT current_profile_role()) = 'SUPERVISOR'
      AND biller_id IN (
        SELECT b.username FROM public.billers b
        WHERE b.ulp_id::text = (SELECT current_profile_ulp_id())
      )
    )
  );

COMMIT;

-- Verifikasi cepat (jalankan terpisah, bukan di dalam transaksi di atas):
--   1) policy terpasang:
--      select policyname, cmd, qual from pg_policies
--      where schemaname='public' and tablename='pitu_inquiry_audit';
--   2) simulasi biller 53517 (ganti <uuid> dengan auth.users id 53517.hilman):
--      BEGIN; SET LOCAL ROLE authenticated;
--      SELECT set_config('request.jwt.claims',
--        json_build_object('sub','<uuid>')::text, true);
--      SELECT count(*) FILTER (WHERE biller_id LIKE '53511.%') AS bocor_53511,
--             count(*) FILTER (WHERE biller_id LIKE '53517.%') AS milik_53517
--      FROM public.pitu_inquiry_audit WHERE period='202611';
--      ROLLBACK;  → harapan: bocor_53511 = 0
--
-- ROLLBACK (kembalikan perilaku lama — LEBAR, tidak disarankan):
--   DROP POLICY IF EXISTS pitu_inquiry_audit_select_scoped ON public.pitu_inquiry_audit;
--   CREATE POLICY pitu_inquiry_audit_select_authenticated
--     ON public.pitu_inquiry_audit FOR SELECT TO authenticated USING (true);
