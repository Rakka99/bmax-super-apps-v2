-- ============================================================================
-- FIX CRON JOB 6 — pln-corrective-priority-daily
-- ============================================================================
-- Masalah 1:
--   Job 6 gagal 2026-11-20 dengan "IRISAN_CARRY penalty is immutable".
--   Statement pertama menyentuh semua PREVENTIF yang lewat jatuh tempo,
--   termasuk IRISAN_CARRY dan IRISAN_MURNI/REVIEW. Padahal:
--     - IRISAN_CARRY tidak boleh diubah amount/penalty-nya.
--     - IRISAN_MURNI/REVIEW wajib tetap category='IRISAN'.
--   Perbaikan: transisi PREVENTIF -> KOREKTIF hanya untuk irisan_kind NORMAL.
--
-- Masalah 2:
--   Statement kedua menimpa penalty baris KOREKTIF NORMAL yang sudah
--   provider-confirmed dengan formula lokal. Contoh 202611:
--     535170242584 (53.000 VA) provider_amount 9.817.270 = amount 9.522.752
--       + penalty 294.518; formula 3% lokal hanya 285.683.
--     535172341492 (197.000 VA) provider_amount 8.105.944 = amount 7.862.766
--       + penalty 243.178; formula 3% lokal hanya 235.883.
--   Perbaikan: fallback formula hanya untuk baris tanpa sumber provider
--   (nominal_source bukan PITU_PROVIDER dan tidak ada audit provider_amount).
--   Baris provider-confirmed tidak boleh ditimpa; provider_amount adalah RPTAG
--   resmi yang sudah memuat denda.
-- ============================================================================

select cron.alter_job(
  6,
  command => $cmd$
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
  $cmd$
);

select jobid, jobname, schedule, active, username, database,
       position('IRISAN_CARRY' in command) as has_carry_guard,
       position('upper(btrim(b.irisan_kind))=''NORMAL''' in command) as has_normal_filter,
       position('PITU_PROVIDER' in command) as has_provider_guard
from cron.job where jobid=6;
