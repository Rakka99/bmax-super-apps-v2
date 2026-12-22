-- ============================================================================================
-- LAPORAN STAND METER PER PELANGGAN — PERIODE BERJALAN (READ-ONLY)
-- --------------------------------------------------------------------------------------------
-- Dijalankan SETELAH fase 65 & 66 terpasang. Tidak mengubah data apa pun.
-- Periode = periode berjalan menurut zona waktu operasional (Asia/Jakarta).
--
-- Kolom `sumber` menunjukkan dari mana Stand Meter diambil (prioritas §11):
--   BILLING = tersimpan di billings.stand_meter (hasil inquiry VALID)
--   AUDIT   = fallback audit inquiry VALID terbaru dengan IDPEL + PERIODE SAMA
--   NONE    = belum ada sumber sah -> UI mencetak "Belum tersedia"
-- ============================================================================================

\pset border 2
\echo '=== A. RINGKASAN CAKUPAN PERIODE BERJALAN ==='

WITH p AS (
    SELECT to_char(now() AT TIME ZONE 'Asia/Jakarta', 'YYYYMM') AS period
)
SELECT
    p.period                                            AS periode,
    count(*)                                            AS total_billing,
    count(*) FILTER (WHERE nullif(btrim(coalesce(v.stand_meter, '')), '') IS NOT NULL)
                                                        AS ada_stand_meter,
    count(*) FILTER (WHERE nullif(btrim(coalesce(v.stand_meter, '')), '') IS NULL)
                                                        AS belum_tersedia,
    count(*) FILTER (WHERE nullif(btrim(coalesce(b.stand_meter, '')), '') IS NOT NULL)
                                                        AS sumber_billing,
    count(*) FILTER (WHERE nullif(btrim(coalesce(b.stand_meter, '')), '') IS NULL
                       AND nullif(btrim(coalesce(v.stand_meter, '')), '') IS NOT NULL)
                                                        AS sumber_audit
FROM public.invoice_billing_display v
CROSS JOIN p
LEFT JOIN public.customers c
       ON public.bmax_idpel_key(c.id_pelanggan) = public.bmax_idpel_key(v.idpel)
LEFT JOIN public.billings b
       ON b.customer_id = c.id
      AND btrim(coalesce(b.period, '')) = p.period
WHERE split_part(v.period, ',', -1) = p.period
GROUP BY p.period;

\echo ''
\echo '=== B. RINCIAN PER PELANGGAN (periode berjalan) ==='

WITH p AS (
    SELECT to_char(now() AT TIME ZONE 'Asia/Jakarta', 'YYYYMM') AS period
)
SELECT
    v.idpel                                        AS idpel,
    left(coalesce(v.customer_name, ''), 22)        AS nama,
    coalesce(v.category, '')                       AS kategori,
    coalesce(v.status, '')                         AS status,
    v.period                                       AS periode_tampil,
    v.rptag_pln                                    AS rptag,
    v.admin_pln                                    AS admin,
    v.penalty                                      AS denda,
    v.invoice_total                                AS total,
    coalesce(nullif(btrim(coalesce(v.stand_meter, '')), ''), 'Belum tersedia')
                                                   AS stand_meter,
    CASE
        WHEN nullif(btrim(coalesce(b.stand_meter, '')), '') IS NOT NULL THEN 'BILLING'
        WHEN nullif(btrim(coalesce(v.stand_meter, '')), '') IS NOT NULL THEN 'AUDIT'
        ELSE 'NONE'
    END                                            AS sumber,
    coalesce(a.validation_status, '-')              AS status_audit,
    a.last_queried_at                              AS audit_terakhir
FROM public.invoice_billing_display v
CROSS JOIN p
LEFT JOIN public.customers c
       ON public.bmax_idpel_key(c.id_pelanggan) = public.bmax_idpel_key(v.idpel)
LEFT JOIN public.billings b
       ON b.customer_id = c.id
      AND btrim(coalesce(b.period, '')) = p.period
LEFT JOIN LATERAL (
    SELECT au.validation_status, au.last_queried_at
      FROM public.pitu_inquiry_audit au
     WHERE public.bmax_idpel_key(au.idpel) = public.bmax_idpel_key(v.idpel)
       AND btrim(coalesce(au.period, '')) = p.period
       AND public.bmax_validation_usable(au.validation_status)
       AND nullif(btrim(coalesce(au.stand_meter, '')), '') IS NOT NULL
     ORDER BY au.last_queried_at DESC NULLS LAST
     LIMIT 1
) a ON true
WHERE split_part(v.period, ',', -1) = p.period
ORDER BY (nullif(btrim(coalesce(v.stand_meter, '')), '') IS NULL) DESC, v.idpel;

\echo ''
\echo '=== C. PENJAGA NOMINAL: baris yang totalnya != RPTAG + ADMIN + DENDA (harus 0) ==='

SELECT count(*) AS selisih_nominal
FROM public.invoice_billing_display
WHERE invoice_total <> (rptag_pln + admin_pln + penalty);

\echo ''
\echo '=== D. ANTI CROSS-PERIOD: stand_meter invoice dari audit periode LAIN (harus 0) ==='

SELECT count(*) AS salah_sumber
FROM public.invoice_billing_display v
JOIN public.customers c
  ON public.bmax_idpel_key(c.id_pelanggan) = public.bmax_idpel_key(v.idpel)
JOIN public.pitu_inquiry_audit a
  ON public.bmax_idpel_key(a.idpel) = public.bmax_idpel_key(c.id_pelanggan)
WHERE v.stand_meter IS NOT NULL
  AND nullif(btrim(coalesce(a.stand_meter, '')), '') = v.stand_meter
  AND btrim(coalesce(a.period, '')) <> split_part(v.period, ',', -1);

\echo ''
\echo '=== E. ANTREAN RECONCILIATION NOMINAL (selisih provider vs billings) ==='

SELECT
    coalesce(status, '-')  AS status,
    count(*)               AS jumlah,
    min(target_period)     AS periode_min,
    max(target_period)     AS periode_max
FROM public.pitu_amount_reconciliation
GROUP BY status
ORDER BY status;
