-- ============================================================================
-- phase_88 — Perbaikan pg_cron job 6 `pln-corrective-priority-daily`
-- Tanggal  : 2026-11-21
-- Konteks  : Job 6 gagal sejak 21 Nov 2026 karena:
--              1) hanya memproses 13 biller (whitelist) — ULP lain tidak pernah
--                 berubah dari PREVENTIF ke KOREKTIF;
--              2) mensyaratkan `due_date IS NOT NULL` — baris tanpa due_date
--                 tidak pernah tersentuh;
--              3) menulis penalty untuk IRISAN_CARRY sehingga trigger
--                 `enforce_irisan_carry_transition` menolak seluruh UPDATE.
--              4) statement kedua menimpa penalty provider-confirmed dengan
--                 formula lokal 3% (contoh 53.000 VA dan 197.000 VA).
-- Solusi   : Ganti command job dengan cutoff tanggal 20 periode (WIB),
--            tanpa whitelist biller; transisi PREVENTIF -> KOREKTIF hanya
--            untuk irisan_kind NORMAL (carry/MURNI/REVIEW tidak disentuh);
--            statement kedua hanya menjadi fallback untuk baris tanpa sumber
--            provider, sehingga RPTAG provider tetap otoritatif.
-- Catatan  : Job dimiliki `supabase_admin`. Migration harus dijalankan sebagai
--            `supabase_admin` (bukan postgres) agar `cron.alter_job` diizinkan.
--            Bila role tidak berhak, blok hanya memberi NOTICE dan tidak
--            menggagalkan deployment — jalankan scripts/sql/fix_cron_job_6_20261121.sql
--            secara manual sebagai supabase_admin.
-- ============================================================================

\set ON_ERROR_STOP on

DO $mig$
DECLARE
  v_command text := $job$
      UPDATE public.billings b
      SET
        category='KOREKTIF',
        penalty=CASE
          WHEN upper(btrim(b.irisan_kind))='IRISAN_CARRY' THEN b.penalty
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
        AND upper(btrim(b.irisan_kind))='NORMAL'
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
          AND upper(btrim(b.irisan_kind))='NORMAL'
          AND b.period >= to_char((now() AT TIME ZONE 'Asia/Jakarta') - interval '1 month','YYYYMM')
          AND b.nominal_source IS DISTINCT FROM 'PITU_PROVIDER'
          AND NOT EXISTS (
            SELECT 1
            FROM public.pitu_inquiry_audit a
            WHERE a.idpel=c.id_pelanggan
              AND a.period=b.period
              AND a.provider_amount IS NOT NULL
          )
      )
      UPDATE public.billings b
      SET penalty=t.new_penalty,
          updated_at=now()
      FROM target t
      WHERE b.id=t.id
        AND b.penalty IS DISTINCT FROM t.new_penalty;
  $job$;
  v_exists boolean;
BEGIN
  SELECT EXISTS (SELECT 1 FROM cron.job WHERE jobname='pln-corrective-priority-daily')
    INTO v_exists;

  IF v_exists THEN
    PERFORM cron.alter_job(
      job_id  := (SELECT jobid FROM cron.job WHERE jobname='pln-corrective-priority-daily'),
      command := v_command
    );
    RAISE NOTICE 'phase_88: cron job 6 command replaced';
  ELSE
    PERFORM cron.schedule(
      'pln-corrective-priority-daily',
      '20 18 * * *',
      v_command
    );
    RAISE NOTICE 'phase_88: cron job 6 scheduled';
  END IF;
EXCEPTION
  WHEN insufficient_privilege THEN
    RAISE NOTICE 'phase_88: SKIPPED — run as supabase_admin to alter cron job 6';
END
$mig$;

SELECT jobid, jobname, schedule, active, username
FROM cron.job
WHERE jobname='pln-corrective-priority-daily';
