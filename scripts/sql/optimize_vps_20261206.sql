-- Optimasi VPS BMAX — 2026-12-06
--
-- Tujuan:
--   1. work_mem 4 MB terlalu kecil untuk refresh customer_search_mv dan
--      pencarian global; query menulis temp file besar. Naikkan ke 16 MB.
--   2. maintenance_work_mem 64 MB -> 128 MB agar vacuum/analyze lebih efisien.
--   3. Segarkan statistik dan reclaim dead tuple pada tabel operasional.
--
-- Aman dijalankan saat inquiry berjalan: ALTER SYSTEM + pg_reload_conf tidak
-- memutus koneksi; VACUUM (bukan FULL) tidak mengunci baca/tulis.
-- Rollback:
--   ALTER SYSTEM RESET work_mem;
--   ALTER SYSTEM RESET maintenance_work_mem;
--   SELECT pg_reload_conf();

\set ON_ERROR_STOP on

ALTER SYSTEM SET work_mem = '16MB';
ALTER SYSTEM SET maintenance_work_mem = '128MB';
SELECT pg_reload_conf();

VACUUM (ANALYZE) public.pitu_inquiry_audit;
VACUUM (ANALYZE) public.sync_jobs;
VACUUM (ANALYZE) public.system_health_snapshots;
VACUUM (ANALYZE) public.pitu_sync_retry_queue;
VACUUM (ANALYZE) public.billings;
VACUUM (ANALYZE) public.customers;
VACUUM (ANALYZE) public.customer_search_mv;
VACUUM (ANALYZE) public.biller_ranking_mv;

-- Refresh ranking cukup tiap 2 menit pada menit ganjil. Sebelumnya tiap menit
-- dan bertabrakan dengan refresh customer_search_mv pada menit genap.
DO $do$
DECLARE
  v_jobid bigint;
BEGIN
  SELECT jobid INTO v_jobid
  FROM cron.job
  WHERE jobname = 'refresh-biller-ranking-mv';

  IF v_jobid IS NOT NULL THEN
    PERFORM cron.alter_job(v_jobid, schedule := '1-59/2 * * * *');
  END IF;
END
$do$;

-- Verifikasi nilai efektif untuk sesi baru.
SHOW work_mem;
SHOW maintenance_work_mem;
SELECT jobid, jobname, schedule, active
FROM cron.job
WHERE jobname IN ('refresh-biller-ranking-mv', 'refresh-customer-search-mv')
ORDER BY jobid;
