-- Maintenance shared_buffers BMAX — 2026-12-07
--
-- Nilai lama: 128MB (postgresql.conf). Nilai baru: 1GB.
-- shared_buffers adalah parameter postmaster: perubahan baru aktif setelah
-- restart container supabase-db.
--
-- Prosedur yang dipakai:
--   1. Nonaktifkan cron inquiry 21/22 sementara.
--   2. ALTER SYSTEM SET shared_buffers = '1GB'; SELECT pg_reload_conf();
--   3. docker restart supabase-db
--   4. Verifikasi SHOW shared_buffers, health container, lalu aktifkan cron.
--
-- Rollback:
--   ALTER SYSTEM RESET shared_buffers; SELECT pg_reload_conf();
--   docker restart supabase-db

\set ON_ERROR_STOP on

ALTER SYSTEM SET shared_buffers = '1GB';
SELECT pg_reload_conf();

SELECT name, setting, unit, pending_restart
FROM pg_settings
WHERE name = 'shared_buffers';
