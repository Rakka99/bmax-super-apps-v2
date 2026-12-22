-- ============================================================================================
-- PHASE 87 — PERBAIKAN STAND METER (RESTORE RPC + BACKFILL DATA PROVIDER)
-- --------------------------------------------------------------------------------------------
-- Konteks temuan 2026-11-19:
--   1) RPC `bmax_resolve_stand_meter` (phase 66) BESERTA helper `bmax_idpel_key` /
--      `bmax_validation_usable` (phase 65) TIDAK ADA di database produksi. Akibatnya app
--      selalu gagal melakukan fallback audit → layar menampilkan "Belum tersedia" walau
--      audit VALID menyimpan nilai meter.
--   2) 10.914 baris audit VALID periode 202611 menyimpan nilai meter di
--      `metadata->>'stand_meter'` (hasil klasifikasi provider) tetapi kolom
--      `pitu_inquiry_audit.stand_meter` NULL. Nilai yang sama disalin ke kolom kanonik.
--   3) 346 tagihan IRISAN UNPAID 53517 tidak punya `billings.stand_meter` karena lane edge
--      menolak label periode konsolidasi "OKT26,NOV26" (PROVIDER_CONSOLIDATED_PERIOD),
--      padahal IDPEL sama, nominal provider = nominal billing, dan payload memuat meter.
--      Hanya kolom INFORMASI METER yang diisi; nominal/status/kategori TIDAK disentuh.
--
-- BATASAN:
--   * Tidak ada perubahan pada `amount`, `admin_bank`, `penalty`, `total_amount`, `status`,
--     `category`, maupun scope biller/ULP.
--   * Nilai meter diambil APA ADANYA dari payload provider yang sudah tercatat di audit.
--   * Idempotent: aman dijalankan ulang (hanya mengisi nilai yang masih kosong).
-- ============================================================================================

BEGIN;

-- ============================================================================================
-- 1. HELPER WAJIB (phase 65) — dipulihkan karena RPC phase 66 memanggil keduanya.
-- ============================================================================================

CREATE OR REPLACE FUNCTION public.bmax_idpel_key(p_value text)
RETURNS text
LANGUAGE sql
IMMUTABLE
SET search_path = public
AS $$
    SELECT regexp_replace(btrim(coalesce(p_value, '')), '\s+', '', 'g');
$$;

COMMENT ON FUNCTION public.bmax_idpel_key(text) IS
    'Normalisasi IDPEL (trim + hapus whitespace) untuk pencocokan EXACT — §2/§3.';

CREATE OR REPLACE FUNCTION public.bmax_validation_usable(p_status text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path = public
AS $$
    SELECT upper(coalesce(p_status, '')) IN ('VALID', 'PAID', 'PAID_NO_AMOUNT');
$$;

COMMENT ON FUNCTION public.bmax_validation_usable(text) IS
    'Allowlist status audit yang lolos validasi IDPEL+periode (VALID/PAID/PAID_NO_AMOUNT).';

REVOKE ALL ON FUNCTION public.bmax_idpel_key(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.bmax_validation_usable(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.bmax_idpel_key(text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.bmax_validation_usable(text) TO authenticated, service_role;

-- ============================================================================================
-- 2. RPC RESOLUSI STAND METER (phase 66) — dipulihkan.
--    Prioritas: billings.stand_meter → audit VALID terbaru (IDPEL + periode sama) → NONE.
-- ============================================================================================

CREATE OR REPLACE FUNCTION public.bmax_resolve_stand_meter(p_idpel text, p_period text)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid           uuid := auth.uid();
    v_role          text;
    v_biller_id     text;
    v_ulp_id        text;
    v_key           text := public.bmax_idpel_key(p_idpel);
    v_period        text := nullif(btrim(coalesce(p_period, '')), '');
    v_customer      jsonb;
    v_billing_stand text;
    v_audit_stand   text;
BEGIN
    -- Nilai tidak lengkap = "Belum tersedia" (bukan error yang memblokir cetak invoice).
    IF v_key = '' OR v_period IS NULL OR v_period !~ '^\d{6}$' THEN
        RETURN jsonb_build_object('stand_meter', NULL, 'source', 'NONE');
    END IF;

    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    SELECT upper(coalesce(p.role::text, '')), p.biller_id::text, p.ulp_id::text
      INTO v_role, v_biller_id, v_ulp_id
      FROM public.profiles p
     WHERE p.id = v_uid
       AND coalesce(p.active, true) = true
     LIMIT 1;

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'SUPERVISOR', 'BILLER', 'SUPER_ADMIN') THEN
        RAISE EXCEPTION 'FORBIDDEN';
    END IF;

    SELECT to_jsonb(c) INTO v_customer
      FROM public.customers c
     WHERE public.bmax_idpel_key(c.id_pelanggan) = v_key
       AND (
            v_role IN ('ADMIN', 'SUPER_ADMIN')
         OR (v_role = 'SUPERVISOR' AND c.ulp_id::text = v_ulp_id)
         OR (v_role = 'BILLER' AND c.biller_id::text = v_biller_id)
       )
     ORDER BY c.id
     LIMIT 1;

    IF v_customer IS NULL THEN
        RETURN jsonb_build_object('stand_meter', NULL, 'source', 'NONE');
    END IF;

    -- 1) Nilai tersimpan pada billing periode target.
    SELECT nullif(btrim(coalesce(b.stand_meter, '')), '') INTO v_billing_stand
      FROM public.billings b
     WHERE b.customer_id::text = (v_customer->>'id')
       AND btrim(coalesce(b.period, '')) = v_period
     ORDER BY b.id
     LIMIT 1;

    IF v_billing_stand IS NOT NULL THEN
        RETURN jsonb_build_object('stand_meter', v_billing_stand, 'source', 'BILLING');
    END IF;

    -- 2) Audit inquiry VALID terbaru dengan IDPEL + PERIODE SAMA (§14/§15/§22).
    SELECT nullif(btrim(coalesce(a.stand_meter, '')), '') INTO v_audit_stand
      FROM public.pitu_inquiry_audit a
     WHERE public.bmax_idpel_key(a.idpel) = v_key
       AND btrim(coalesce(a.period, '')) = v_period
       AND public.bmax_validation_usable(a.validation_status)
       AND nullif(btrim(coalesce(a.stand_meter, '')), '') IS NOT NULL
     ORDER BY a.last_queried_at DESC NULLS LAST
     LIMIT 1;

    IF v_audit_stand IS NOT NULL THEN
        RETURN jsonb_build_object('stand_meter', v_audit_stand, 'source', 'AUDIT');
    END IF;

    -- 3) Tidak ada sumber yang sah -> UI menampilkan "Belum tersedia"; jangan menebak.
    RETURN jsonb_build_object('stand_meter', NULL, 'source', 'NONE');
END;
$$;

COMMENT ON FUNCTION public.bmax_resolve_stand_meter(text, text) IS
    'Stand Meter untuk (IDPEL, periode) dengan prioritas §11: billings → audit VALID terbaru '
    '→ NONE. Read-only; tidak pernah menyentuh nominal/status/kategori.';

REVOKE ALL ON FUNCTION public.bmax_resolve_stand_meter(text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.bmax_resolve_stand_meter(text, text) TO authenticated, service_role;

-- ============================================================================================
-- 3. BACKFILL AUDIT — salin nilai meter dari metadata klasifikasi provider ke kolom kanonik.
--    Hanya status VALID (sumber fallback yang sah). Nilai identik, bukan tebakan.
-- ============================================================================================

WITH src AS (
    SELECT id, nullif(btrim(metadata->>'stand_meter'), '') AS meter
      FROM public.pitu_inquiry_audit
     WHERE validation_status = 'VALID'
       AND (stand_meter IS NULL OR btrim(stand_meter) = '')
       AND metadata ? 'stand_meter'
       AND nullif(btrim(metadata->>'stand_meter'), '') IS NOT NULL
)
UPDATE public.pitu_inquiry_audit a
   SET stand_meter = src.meter
  FROM src
 WHERE a.id = src.id;

-- ============================================================================================
-- 4a. BACKFILL BILLINGS dari audit VALID/PAID/PAID_NO_AMOUNT (IDPEL + periode sama).
--     Setelah langkah 3, ini mengisi baris yang masih kosong tanpa menebak periode lain.
-- ============================================================================================

WITH src AS (
    SELECT DISTINCT ON (a.customer_id, btrim(a.period))
           a.customer_id,
           btrim(a.period) AS period,
           nullif(btrim(a.stand_meter), '') AS meter
      FROM public.pitu_inquiry_audit a
     WHERE a.customer_id IS NOT NULL
       AND a.period ~ '^\d{6}$'
       AND public.bmax_validation_usable(a.validation_status)
       AND nullif(btrim(coalesce(a.stand_meter, '')), '') IS NOT NULL
     ORDER BY a.customer_id, btrim(a.period), a.last_queried_at DESC NULLS LAST
)
UPDATE public.billings b
   SET stand_meter = src.meter
  FROM src
 WHERE b.customer_id = src.customer_id
   AND b.period = src.period
   AND nullif(btrim(coalesce(b.stand_meter, '')), '') IS NULL;

-- ============================================================================================
-- 4b. BACKFILL KHUSUS IRISAN KONSOLIDASI 202611 (346 baris).
--     Lane edge menolak label "OKT26,NOV26" sebagai consolidated, sehingga audit berstatus
--     REJECTED walau IDPEL sama, nominal provider PERSIS sama dengan billing, dan payload
--     memuat meter. Meter adalah INFORMASI — aman diisi tanpa menyentuh nominal/status.
--     Syarat ketat: kategori IRISAN, nominal sama, alasan hanya PROVIDER_CONSOLIDATED_PERIOD.
-- ============================================================================================

WITH src AS (
    SELECT DISTINCT ON (a.customer_id, btrim(a.period))
           a.customer_id,
           btrim(a.period) AS period,
           nullif(btrim(a.metadata->>'stand_meter'), '') AS meter
      FROM public.pitu_inquiry_audit a
      JOIN public.billings b0
        ON b0.customer_id = a.customer_id
       AND b0.period = btrim(a.period)
       AND b0.category = 'IRISAN'
       AND b0.amount = a.provider_amount
     WHERE a.period = '202611'
       AND a.validation_status = 'REJECTED'
       AND a.provider_reason = 'PROVIDER_CONSOLIDATED_PERIOD'
       AND a.metadata->>'stand_meter_detected' = 'true'
       AND nullif(btrim(coalesce(a.metadata->>'stand_meter', '')), '') IS NOT NULL
     ORDER BY a.customer_id, btrim(a.period), a.last_queried_at DESC NULLS LAST
)
UPDATE public.billings b
   SET stand_meter = src.meter
  FROM src
 WHERE b.customer_id = src.customer_id
   AND b.period = src.period
   AND nullif(btrim(coalesce(b.stand_meter, '')), '') IS NULL;

-- ============================================================================================
-- 5. VERIFIKASI (NOTICE saja; tidak mengubah data).
-- ============================================================================================

DO $$
DECLARE
    v_total   bigint;
    v_filled  bigint;
    v_audit   bigint;
    v_irisan  bigint;
BEGIN
    SELECT count(*),
           count(*) FILTER (WHERE nullif(btrim(coalesce(stand_meter, '')), '') IS NOT NULL)
      INTO v_total, v_filled
      FROM public.billings
     WHERE period = '202611';

    SELECT count(*) INTO v_audit
      FROM public.pitu_inquiry_audit
     WHERE validation_status = 'VALID'
       AND nullif(btrim(coalesce(stand_meter, '')), '') IS NOT NULL;

    SELECT count(*) INTO v_irisan
      FROM public.billings
     WHERE period = '202611'
       AND category = 'IRISAN'
       AND left(biller_id, 5) = '53517'
       AND status = 'UNPAID'
       AND nullif(btrim(coalesce(stand_meter, '')), '') IS NOT NULL;

    RAISE NOTICE 'phase_87: billings 202611 stand_meter % dari % baris', v_filled, v_total;
    RAISE NOTICE 'phase_87: audit VALID dengan stand_meter = % baris', v_audit;
    RAISE NOTICE 'phase_87: IRISAN UNPAID 53517 dengan stand_meter = % baris', v_irisan;
END
$$;

COMMIT;
