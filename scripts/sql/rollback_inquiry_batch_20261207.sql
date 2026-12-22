-- Rollback batch inquiry 2026-12-07: max_records 48 -> 40.
-- Jalankan setelah cron 21/22 dinonaktifkan sementara.

\set ON_ERROR_STOP on

DO $do$
DECLARE
  v_job bigint;
  v_cmd text;
  v_new text;
BEGIN
  FOR v_job IN
    SELECT jobid FROM cron.job WHERE jobid IN (21, 22) ORDER BY jobid
  LOOP
    SELECT command INTO v_cmd FROM cron.job WHERE jobid = v_job;

    v_new := replace(
      v_cmd,
      $old$'max_records',48$old$,
      $new$'max_records',40$new$
    );

    IF v_new <> v_cmd THEN
      PERFORM cron.alter_job(v_job, command := v_new);
    END IF;
  END LOOP;
END
$do$;

SELECT jobid, active,
       regexp_count(command, 'max_records.{0,3}40') > 0 AS max_records_40
FROM cron.job
WHERE jobid IN (21, 22)
ORDER BY jobid;
