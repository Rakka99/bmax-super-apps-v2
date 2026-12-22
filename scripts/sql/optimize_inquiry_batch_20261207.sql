-- Optimasi inquiry 2026-12-07
-- 1. max_records cron 21/22: 40 -> 48 (masih dalam PLN_BATCH_LIMIT=48).
-- 2. Job tetap nonaktif saat skrip ini dijalankan; aktifkan terpisah setelah
--    edge functions sehat dan terverifikasi.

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
      $old$'max_records',40$old$,
      $new$'max_records',48$new$
    );

    IF v_new <> v_cmd THEN
      PERFORM cron.alter_job(v_job, command := v_new);
    END IF;
  END LOOP;
END
$do$;

SELECT jobid,
       active,
       strpos(command, $str$'max_records',48$str$) > 0 AS max_records_48
FROM cron.job
WHERE jobid IN (21, 22)
ORDER BY jobid;
