-- ============================================================================
-- PHASE 113 — OPTIMALISASI LANE INQUIRY 53511 / 53517 (2026-12-13)
-- ----------------------------------------------------------------------------
-- Tujuan:
--   1. Menaikkan throughput lane dari 40 menjadi 48 record/menit sehingga
--      siklus penuh 53517 (52.422 pelanggan) selesai < 24 jam.
--   2. Menjaga job tidak menggantung sampai stale 75 detik:
--      - engine: deadline guard pada acquireRequestSlot + error bisnis HTTP 2xx
--        tidak lagi membuka circuit breaker;
--      - environment: PLN_MAX_JOB_RUNTIME_MS=50000,
--        PLN_JOB_DEADLINE_RESERVE_MS=10000, PLN_BATCH_LIMIT=48.
--
-- Catatan tuning:
--   Batch 56 sempat diuji. Saat kedua lane mulai bersamaan, dua job menjadi
--   stale; batch diturunkan ke 48 dan stabil (0 job stale dalam pengamatan
--   setelah perubahan). 48 record/menit masih memberi siklus penuh 53517
--   sekitar 18,2 jam pada 100% throughput, cukup di bawah 24 jam.
--
-- Catatan:
--   * File ini hanya mengubah BODY cron (max_records) pada database.
--     Perubahan kode edge function dan environment diterapkan di host:
--       /opt/supabase-project/volumes/functions/pln-status-engine/index.ts
--       /opt/supabase-project/volumes/functions/_shared/iak-provider-bridge.ts
--       /opt/supabase-project/.env
--   * Tidak ada perubahan pada data billing, audit, pelanggan, atau queue.
--   * Idempotent: menangani body lama 40 maupun percobaan 56.
--   * Jalankan sebagai role owner cron (di produksi: supabase_admin). Role
--     postgres biasa dapat menerima "permission denied for table job".
-- ============================================================================

BEGIN;

DO $$
DECLARE
  v_updated integer;
BEGIN
  UPDATE cron.job
  SET command = replace(
                  replace(command, '''max_records'',40', '''max_records'',48'),
                  '''max_records'',56', '''max_records'',48')
  WHERE jobname IN ('pln-status-engine-every-1m', 'pln-status-engine-53517-every-1m')
    AND (
      position('''max_records'',40' IN command) > 0
      OR position('''max_records'',56' IN command) > 0
    );

  GET DIAGNOSTICS v_updated = ROW_COUNT;
  RAISE NOTICE 'phase113: cron body max_records -> 48 diperbarui pada % job', v_updated;
END $$;

-- Verifikasi: harus ada pola max_records 48 dan tidak ada 40/56.
SELECT jobid, jobname, schedule, active,
       position('''max_records'',48' IN command) AS pos48,
       position('''max_records'',40' IN command) AS pos40,
       position('''max_records'',56' IN command) AS pos56
FROM cron.job
WHERE jobname IN ('pln-status-engine-every-1m', 'pln-status-engine-53517-every-1m')
ORDER BY jobid;

COMMIT;
