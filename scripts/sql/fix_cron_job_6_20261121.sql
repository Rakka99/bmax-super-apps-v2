-- Perbaikan pg_cron job 6 — 2026-11-21
-- Perubahan:
--   1. Tanpa whitelist biller.
--   2. Cutoff memakai tanggal 20 periode (bukan due_date).
--   3. IRISAN_CARRY tidak pernah diubah penalty-nya.
--   4. Statement kedua mengoreksi denda KOREKTIF NORMAL yang masih salah
--      untuk periode bulan berjalan + bulan sebelumnya.
\set ON_ERROR_STOP on

-- Jalankan sebagai role pemilik job: psql -U supabase_admin
SELECT cron.alter_job(
  job_id := 6,
  command := $job$
      UPDATE public.billings b
      SET
        category='KOREKTIF',
        penalty=CASE
          WHEN b.irisan_kind='IRISAN_CARRY' THEN b.penalty
          WHEN c.daya IN (450,900) THEN 3000
          WHEN c.daya=1300 THEN 5000
          WHEN c.daya=2200 THEN 10000
          WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
          WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(round(b.amount*0.03,0),75000)
          WHEN c.daya > 14000 THEN GREATEST(round(b.amount*0.03,0),100000)
          ELSE b.penalty
        END,
        updated_at=now()
      FROM public.customers c
      WHERE c.id=b.customer_id
        AND b.status='UNPAID'
        AND b.category='PREVENTIF'
        AND make_date(
              substring(b.period from 1 for 4)::int,
              substring(b.period from 5 for 2)::int,
              20
            ) < (now() AT TIME ZONE 'Asia/Jakarta')::date;

      WITH target AS (
        SELECT b.id,
               CASE
                 WHEN c.daya IN (450,900) THEN 3000
                 WHEN c.daya=1300 THEN 5000
                 WHEN c.daya=2200 THEN 10000
                 WHEN c.daya BETWEEN 3500 AND 5500 THEN 50000
                 WHEN c.daya BETWEEN 6600 AND 14000 THEN GREATEST(round(b.amount*0.03,0),75000)
                 WHEN c.daya > 14000 THEN GREATEST(round(b.amount*0.03,0),100000)
                 ELSE b.penalty
               END AS new_penalty
        FROM public.billings b
        JOIN public.customers c ON c.id=b.customer_id
        WHERE b.status='UNPAID'
          AND b.category='KOREKTIF'
          AND b.irisan_kind='NORMAL'
          AND b.period >= to_char((now() AT TIME ZONE 'Asia/Jakarta') - interval '1 month','YYYYMM')
      )
      UPDATE public.billings b
      SET penalty=t.new_penalty,
          updated_at=now()
      FROM target t
      WHERE b.id=t.id
        AND b.penalty IS DISTINCT FROM t.new_penalty;
  $job$
);

SELECT jobid, schedule, active, left(command, 60) AS cmd_head
FROM cron.job
WHERE jobid=6;
