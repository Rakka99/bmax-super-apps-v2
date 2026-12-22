-- ============================================================================================
-- PHASE 66 — STAND METER PITUCODE PADA INVOICE (TAMPILAN & CETAK)
-- --------------------------------------------------------------------------------------------
-- Alur data yang dilayani migrasi ini:
--
--   PituCode response (data.stand_meter)
--        ↓
--   pitu_inquiry_audit.stand_meter        (fase 65 — sudah ada)
--        ↓
--   billings.stand_meter                  (fase 65 — sudah ada)
--        ↓
--   invoice_billing_display.stand_meter   (migrasi ini, §4 spec Stand Meter)
--        ↓
--   Android CustomerEntity/PaymentEntity.standMeter → InvoiceScreen → Cetak
--
-- BATASAN YANG DIPATUHI:
--   * Stand Meter = INFORMASI METER. Tidak pernah masuk rumus RPTAG/ADMIN/DENDA/TOTAL dan
--     tidak boleh mengubah `amount`, `admin_bank`, `penalty`, `status`, `category`
--     (dijaga trigger `trg_bmax_guard_pitu_billing_write` dari fase 65).
--   * Hanya CREATE OR REPLACE VIEW/FUNCTION + DROP VIEW sementara: tidak ada penghapusan
--     baris data mana pun.
--   * Semua view tetap `security_invoker = true` supaya RLS `billings`/`customers` berlaku
--     (pelanggan di luar scope tidak pernah terlihat).
--   * Bandingkan IDPEL dengan normalisasi EXACT (§3): trim + hapus whitespace, tanpa LIKE.
-- ============================================================================================

-- ============================================================================================
-- 1. VIEW AUDIT: perbaiki opsi keamanan (security_invoker) — dibuat di fase 65 tanpa opsi itu.
-- ============================================================================================

DROP VIEW IF EXISTS public.bmax_latest_valid_audit;

CREATE VIEW public.bmax_latest_valid_audit
WITH (security_invoker = true)
AS
SELECT DISTINCT ON (public.bmax_idpel_key(a.idpel), btrim(coalesce(a.period, '')))
       a.id,
       public.bmax_idpel_key(a.idpel) AS idpel_key,
       btrim(coalesce(a.period, ''))  AS period,
       a.validation_status,
       a.stand_meter,
       a.provider_amount,
       a.provider_rescode,
       a.last_queried_at
  FROM public.pitu_inquiry_audit a
 WHERE public.bmax_validation_usable(a.validation_status)
 ORDER BY public.bmax_idpel_key(a.idpel), btrim(coalesce(a.period, '')),
          a.last_queried_at DESC NULLS LAST;

COMMENT ON VIEW public.bmax_latest_valid_audit IS
    'Audit inquiry terbaru yang lolos validasi, per (IDPEL, periode) — sumber fallback Stand Meter (§11).';

REVOKE ALL ON public.bmax_latest_valid_audit FROM PUBLIC, anon;
GRANT SELECT ON public.bmax_latest_valid_audit TO authenticated;

-- ============================================================================================
-- 2. VIEW INVOICE KANONIK + KOLOM stand_meter (§4)
--    Struktur & rumus nominal SAMA PERSIS dengan fase 63 (tidak ada perubahan rumus);
--    satu kolom baru ditambahkan di akhir: stand_meter.
-- ============================================================================================

DROP VIEW IF EXISTS public.invoice_billing_display_new;

CREATE VIEW public.invoice_billing_display_new
WITH (security_invoker = true)
AS
WITH enriched AS (
    SELECT
        cur.id,
        cur.customer_id       AS customer_id,
        cur.period            AS cur_period,
        cur.status            AS cur_status,
        cur.category          AS cur_category,
        cur.amount            AS cur_amount,
        cur.penalty           AS cur_penalty,
        cur.admin_bank        AS cur_admin_bank,
        cur.total_amount      AS cur_total_amount,
        cur.stand_meter       AS cur_stand_meter,
        cur.rbm_code          AS rbm_code,
        cur.biller_id         AS biller_id,
        prev.period           AS prev_period,
        prev.status           AS prev_status,
        prev.penalty          AS prev_penalty
    FROM public.billings cur
    LEFT JOIN public.billings prev
           ON prev.customer_id = cur.customer_id
          AND prev.period = to_char((to_date(cur.period, 'YYYYMM') - interval '1 month'), 'YYYYMM')
)
SELECT
    e.id,
    c.id_pelanggan                                                        AS idpel,
    coalesce(c.nama, '')                                                  AS customer_name,
    -- Periode tampilan: IRISAN aktif menampilkan dua periode (mis. 202608,202609).
    CASE WHEN (upper(coalesce(e.cur_category, '')) = 'IRISAN'
               AND upper(coalesce(e.cur_status, '')) = 'UNPAID'
               AND upper(coalesce(e.prev_status, '')) = 'UNPAID')
         THEN e.prev_period || ',' || e.cur_period
         ELSE e.cur_period END                                            AS period,
    e.cur_status                                                          AS status,
    e.cur_category                                                        AS category,
    CASE WHEN (upper(coalesce(e.cur_category, '')) = 'IRISAN'
               AND upper(coalesce(e.cur_status, '')) = 'UNPAID'
               AND upper(coalesce(e.prev_status, '')) = 'UNPAID')
         THEN e.cur_total_amount
         ELSE e.cur_amount END                                            AS rptag_pln,
    coalesce(e.cur_admin_bank, 0)                                         AS admin_pln,
    CASE WHEN (upper(coalesce(e.cur_category, '')) = 'IRISAN'
               AND upper(coalesce(e.cur_status, '')) = 'UNPAID'
               AND upper(coalesce(e.prev_status, '')) = 'UNPAID')
         THEN coalesce(e.prev_penalty, 0)
         ELSE coalesce(e.cur_penalty, 0) END                              AS penalty,
    e.cur_total_amount
      + CASE WHEN (upper(coalesce(e.cur_category, '')) = 'IRISAN'
                   AND upper(coalesce(e.cur_status, '')) = 'UNPAID'
                   AND upper(coalesce(e.prev_status, '')) = 'UNPAID')
             THEN coalesce(e.prev_penalty, 0)
             ELSE 0 END                                                   AS invoice_total,
    e.rbm_code,
    e.biller_id,
    -- STAND METER (§4/§11): billings dulu, lalu audit inquiry VALID terbaru dengan
    -- IDPEL + PERIODE SAMA. Periode/IDPEL lain TIDAK pernah dipakai; tidak ada tebakan.
    coalesce(
        nullif(btrim(coalesce(e.cur_stand_meter, '')), ''),
        ia.stand_meter
    )                                                                     AS stand_meter
FROM enriched e
LEFT JOIN public.customers c ON c.id = e.customer_id
LEFT JOIN LATERAL (
    SELECT nullif(btrim(coalesce(a.stand_meter, '')), '') AS stand_meter
      FROM public.pitu_inquiry_audit a
     WHERE public.bmax_idpel_key(a.idpel) = public.bmax_idpel_key(c.id_pelanggan)
       AND btrim(coalesce(a.period, '')) = btrim(coalesce(e.cur_period, ''))
       AND public.bmax_validation_usable(a.validation_status)
       AND nullif(btrim(coalesce(a.stand_meter, '')), '') IS NOT NULL
     ORDER BY a.last_queried_at DESC NULLS LAST
     LIMIT 1
) ia ON true;

DROP VIEW IF EXISTS public.invoice_billing_display;
ALTER VIEW public.invoice_billing_display_new RENAME TO invoice_billing_display;

COMMENT ON VIEW public.invoice_billing_display IS
    'Invoice kanonik (fase 63) + stand_meter (fase 66). Nominal TIDAK berubah oleh Stand Meter.';

-- GRANT (penyebab 42501 di fase 63): authenticated = sesi aplikasi, service_role = job/worker.
REVOKE ALL ON public.invoice_billing_display FROM anon;
GRANT SELECT ON public.invoice_billing_display TO authenticated;
GRANT SELECT ON public.invoice_billing_display TO service_role;

-- ============================================================================================
-- 3. RPC RESOLUSI STAND METER (§11) — satu panggilan untuk satu IDPEL + periode
--    Prioritas: billings.stand_meter → audit VALID terbaru (IDPEL + periode sama) → NONE.
--    Scope peran dijaga eksplisit (biller: biller_id; supervisor: ulp_id; admin: semua).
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
GRANT EXECUTE ON FUNCTION public.bmax_resolve_stand_meter(text, text) TO authenticated;

-- ============================================================================================
-- 4. VERIFIKASI (§13) — dijalankan otomatis saat migrasi; tidak mengubah data.
-- ============================================================================================

-- 4a. Cakupan Stand Meter pada billings periode ini (informasi, bukan gerbang wajib).
DO $$
DECLARE
    v_period text := to_char(now(), 'YYYYMM');
    v_total  bigint;
    v_filled bigint;
BEGIN
    SELECT count(*), count(*) FILTER (WHERE nullif(btrim(coalesce(stand_meter, '')), '') IS NOT NULL)
      INTO v_total, v_filled
      FROM public.billings
     WHERE period = v_period;
    RAISE NOTICE 'phase_66: billings periode % — stand_meter terisi % dari % baris',
        v_period, v_filled, v_total;
END
$$;

-- 4b. Audit inquiry yang punya Stand Meter (menandai sumber yang tersedia).
DO $$
DECLARE
    v_rows bigint;
BEGIN
    SELECT count(*) INTO v_rows
      FROM public.pitu_inquiry_audit
     WHERE nullif(btrim(coalesce(stand_meter, '')), '') IS NOT NULL;
    RAISE NOTICE 'phase_66: baris pitu_inquiry_audit dengan stand_meter = %', v_rows;
END
$$;
