-- ============================================================================================
-- VERIFIKASI STAND METER (spec Stand Meter §13) — jalankan di Supabase SQL Editor
-- setelah fase 65 & 66 diterapkan. READ-ONLY: tidak mengubah data apa pun.
--
-- Ganti :period dan :idpel bila ingin memeriksa pelanggan/periode lain.
-- ============================================================================================

-- --------------------------------------------------------------------------------------------
-- 1. Cakupan Stand Meter pada billings periode yang diperiksa.
-- --------------------------------------------------------------------------------------------
SELECT
    count(*) AS total,
    count(*) FILTER (
        WHERE stand_meter IS NOT NULL
        AND btrim(stand_meter) <> ''
    ) AS with_stand_meter
FROM public.billings
WHERE period = '202610';

-- --------------------------------------------------------------------------------------------
-- 2. Contoh satu invoice: nilai finansial HARUS sama seperti sebelumnya, Stand Meter terisi.
--    Yang boleh berubah hanya kolom stand_meter.
-- --------------------------------------------------------------------------------------------
SELECT
    idpel,
    category,
    status,
    stand_meter,
    rptag_pln,
    admin_pln,
    penalty,
    invoice_total
FROM public.invoice_billing_display
WHERE idpel = '535110562204'
LIMIT 1;

-- --------------------------------------------------------------------------------------------
-- 3. Sumber Stand Meter per pelanggan: BILLING (tersimpan) vs AUDIT (fallback valid).
-- --------------------------------------------------------------------------------------------
SELECT
    idpel,
    period,
    validation_status,
    stand_meter,
    provider_rescode,
    last_queried_at
FROM public.bmax_latest_valid_audit
WHERE stand_meter IS NOT NULL
ORDER BY last_queried_at DESC
LIMIT 20;

-- --------------------------------------------------------------------------------------------
-- 4. Anti cross-period: audit yang periodenya BUKAN periode target tidak boleh muncul
--    sebagai stand_meter invoice (harus 0 baris).
-- --------------------------------------------------------------------------------------------
SELECT count(*) AS salah_sumber
FROM public.invoice_billing_display v
JOIN public.customers c ON c.id_pelanggan = v.idpel
JOIN public.pitu_inquiry_audit a ON public.bmax_idpel_key(a.idpel) = public.bmax_idpel_key(c.id_pelanggan)
WHERE v.stand_meter IS NOT NULL
  AND nullif(btrim(coalesce(a.stand_meter, '')), '') = v.stand_meter
  AND btrim(coalesce(a.period, '')) <> split_part(v.period, ',', -1);

-- --------------------------------------------------------------------------------------------
-- 5. Nominal tidak tersentuh oleh Stand Meter: bandingkan total customer-facing dengan
--    rumus yang disepakati (RPTAG + ADMIN + DENDA). Harus 0 baris selisih.
-- --------------------------------------------------------------------------------------------
SELECT count(*) AS selisih_nominal
FROM public.invoice_billing_display
WHERE invoice_total <> (rptag_pln + admin_pln + penalty);
