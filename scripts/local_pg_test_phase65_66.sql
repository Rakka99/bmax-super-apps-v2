-- ============================================================================================
-- SKENARIO UJI FASE 65 & 66 (dijalankan SETELAH migrasi) — sekali pakai, bukan produksi
-- --------------------------------------------------------------------------------------------
-- Membuktikan:
--   S1  VALID        : audit ditulis, Stand Meter + status masuk, nominal TIDAK tersentuh
--   S2  INVALID_IDPEL: audit saja, billing apa pun tidak disentuh
--   S3  INVALID_PERIOD: ditto (periode beda tidak menular ke periode target)
--   S4  AMOUNT_MISMATCH: masuk antrean reconciliation, billing tidak diubah
--   S5  TRIGGER TANPA AUDIT: update ber-source PITUCODE ditolak
--   S6  TRIGGER NOMINAL: perubahan amount dari jalur provider ditolak
--   S7  resolve Stand Meter: prioritas BILLING
--   S8  resolve Stand Meter: prioritas AUDIT (valid terbaru, IDPEL+periode sama)
--   S9  resolve Stand Meter: periode lain -> NONE
--   S10 scope biller: IDPEL milik biller lain -> NONE
--   S11 view invoice_billing_display: stand_meter fallback audit + nominal tetap
--   S12 view bmax_latest_valid_audit: security_invoker aktif
--   S13 nominal akhir semua baris billings identik dengan nilai awal (AC-AMOUNT-01)
--   S14 peran anon tidak boleh mengeksekusi RPC gerbang
-- ============================================================================================

CREATE TEMPORARY TABLE IF NOT EXISTS pg_test_results (
    no      text,
    skenario text,
    harapan text,
    hasil   text,
    status  text
);
TRUNCATE pg_test_results;

-- Nilai awal untuk pembanding akhir (S13).
CREATE TEMPORARY TABLE IF NOT EXISTS pg_initial_billings AS
SELECT id, amount, admin_bank, penalty, category, status FROM public.billings;


DO $$
DECLARE
    v_audit jsonb;
    v_result jsonb;
    v_bill record;
    v_audit_row record;
    v_recon record;
    v_res jsonb;
    v_err text;
    v_ok boolean;
    v_changed integer;
BEGIN
    -- =========================================================================================
    -- S1 — VALID: IDPEL + periode cocok, provider SUCCESS/00, stand meter tersedia.
    -- =========================================================================================
    PERFORM set_config('request.jwt.claim.sub', '11111111-1111-4111-8111-111111111111', true);

    v_audit := jsonb_build_object(
        'idpel', '535110562204',
        'period', '202610',
        'provider_status', 'SUCCESS',
        'provider_http_status', 200,
        'provider_rescode', '00',
        'provider_amount', 17848,
        'provider_admin', 8900,
        'provider_penalty', 0,
        'provider_total', 26748,
        'validation_status', 'VALID',
        'stand_meter', '00004055-00004097',
        'provider_period_text', 'SEP 2026 - OKT 2026 (2 Bulan)',
        'provider_paid', false,
        'last_queried_at', '2026-10-08T10:00:00.000Z'
    );

    v_result := public.bmax_record_pitu_inquiry('535110562204', '202610', v_audit, ARRAY['202609', '202610']);

    SELECT * INTO v_bill FROM public.billings WHERE id = 'b0000000-0000-4000-8000-000000000001';
    SELECT * INTO v_audit_row FROM public.pitu_inquiry_audit
     WHERE public.bmax_idpel_key(idpel) = '535110562204' AND period = '202610';

    v_ok := v_bill.stand_meter = '00004055-00004097'
        AND v_bill.status = 'UNPAID'
        AND v_bill.source = 'PITUCODE'
        AND v_bill.amount = 17848
        AND v_bill.admin_bank = 8900
        AND v_bill.penalty = 0
        AND v_bill.category = 'IRISAN'
        AND v_audit_row.validation_status = 'VALID'
        AND v_audit_row.stand_meter = '00004055-00004097'
        AND (v_result->'billing_update') <> '{}'::jsonb;

    INSERT INTO pg_test_results VALUES ('S1', 'VALID (IDPEL+periode cocok)',
        'stand_meter terisi, status UNPAID, nominal tetap 17848/8900/0, audit VALID',
        format('stand_meter=%s status=%s source=%s amount=%s admin=%s denda=%s kategori=%s audit=%s',
               v_bill.stand_meter, v_bill.status, v_bill.source, v_bill.amount, v_bill.admin_bank,
               v_bill.penalty, v_bill.category, v_audit_row.validation_status),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S2 — INVALID_IDPEL: audit tetap dicatat, billing TIDAK disentuh.
    -- =========================================================================================
    v_audit := jsonb_build_object(
        'idpel', '535110562299',
        'period', '202610',
        'provider_status', 'SUCCESS',
        'provider_rescode', '00',
        'provider_amount', 99999,
        'validation_status', 'INVALID_IDPEL',
        'stand_meter', '00009999-00009999',
        'last_queried_at', '2026-10-08T10:05:00.000Z'
    );
    v_result := public.bmax_record_pitu_inquiry('535110562299', '202610', v_audit, ARRAY['202610']);

    SELECT * INTO v_bill FROM public.billings WHERE id = 'b0000000-0000-4000-8000-000000000002';
    SELECT * INTO v_audit_row FROM public.pitu_inquiry_audit
     WHERE public.bmax_idpel_key(idpel) = '535110562299' AND period = '202610';

    v_ok := v_bill.stand_meter IS NULL
        AND v_bill.status = 'UNPAID'
        AND v_bill.source = 'PIPELINE'
        AND v_bill.amount = 55555
        AND v_audit_row.validation_status = 'INVALID_IDPEL'
        AND (v_result->'billing_update') = '{}'::jsonb;

    INSERT INTO pg_test_results VALUES ('S2', 'INVALID_IDPEL',
        'audit INVALID_IDPEL tercatat; billing stand_meter NULL, status UNPAID, source PIPELINE',
        format('stand_meter=%s status=%s source=%s amount=%s audit=%s update=%s',
               coalesce(v_bill.stand_meter, 'NULL'), v_bill.status, v_bill.source, v_bill.amount,
               v_audit_row.validation_status, v_result->'billing_update'),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S3 — INVALID_PERIOD: audit periode 202609 tidak menular ke billing 202610.
    -- =========================================================================================
    v_audit := jsonb_build_object(
        'idpel', '535110562205',
        'period', '202609',
        'provider_status', 'SUCCESS',
        'provider_rescode', '00',
        'provider_amount', 55555,
        'validation_status', 'INVALID_PERIOD',
        'stand_meter', '00003500-00003599',
        'last_queried_at', '2026-10-08T10:10:00.000Z'
    );
    v_result := public.bmax_record_pitu_inquiry('535110562205', '202609', v_audit, ARRAY['202609']);

    SELECT * INTO v_bill FROM public.billings WHERE id = 'b0000000-0000-4000-8000-000000000002';

    v_ok := v_bill.stand_meter IS NULL AND v_bill.status = 'UNPAID' AND v_bill.source = 'PIPELINE'
        AND (v_result->'billing_update') = '{}'::jsonb;

    INSERT INTO pg_test_results VALUES ('S3', 'INVALID_PERIOD (periode lain)',
        'billing periode 202610 tidak berubah (stand_meter NULL, source PIPELINE)',
        format('stand_meter=%s status=%s source=%s', coalesce(v_bill.stand_meter, 'NULL'),
               v_bill.status, v_bill.source),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S4 — AMOUNT_MISMATCH: masuk reconciliation, billing tidak diubah.
    -- =========================================================================================
    v_audit := jsonb_build_object(
        'idpel', '535110562205',
        'period', '202610',
        'provider_status', 'SUCCESS',
        'provider_rescode', '00',
        'provider_amount', 55556,
        'validation_status', 'AMOUNT_MISMATCH',
        'stand_meter', '00005700-00005799',
        'last_queried_at', '2026-10-08T10:15:00.000Z'
    );
    v_result := public.bmax_record_pitu_inquiry('535110562205', '202610', v_audit, ARRAY['202610']);

    SELECT * INTO v_bill FROM public.billings WHERE id = 'b0000000-0000-4000-8000-000000000002';
    SELECT * INTO v_recon FROM public.pitu_amount_reconciliation
     WHERE public.bmax_idpel_key(idpel) = '535110562205' AND target_period = '202610'
     ORDER BY created_at DESC LIMIT 1;

    v_ok := v_recon.id IS NOT NULL
        AND v_recon.bmax_amount = 55555
        AND v_recon.provider_amount = 55556
        AND v_recon.difference = 1
        AND v_recon.status = 'PENDING'
        AND v_bill.amount = 55555
        AND v_bill.status = 'UNPAID'
        AND v_bill.source = 'PIPELINE'
        AND v_bill.stand_meter IS NULL
        AND (v_result->>'reconciliation') = 'QUEUED';

    INSERT INTO pg_test_results VALUES ('S4', 'AMOUNT_MISMATCH',
        'reconciliation QUEUED (selisih 1), billings.amount tetap 55555, status UNPAID',
        format('recon_bmax=%s recon_provider=%s selisih=%s status_recon=%s bill_amount=%s bill_status=%s',
               v_recon.bmax_amount, v_recon.provider_amount, v_recon.difference, v_recon.status,
               v_bill.amount, v_bill.status),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S5 — TRIGGER: update PITUCODE tanpa audit usable harus DITOLAK.
    --      (customer 2 hanya punya audit INVALID_PERIOD + AMOUNT_MISMATCH untuk 202610)
    -- =========================================================================================
    v_err := NULL;
    BEGIN
        UPDATE public.billings SET source = 'PITUCODE', status = 'PAID'
         WHERE id = 'b0000000-0000-4000-8000-000000000002';
    EXCEPTION WHEN others THEN
        v_err := SQLERRM;
    END;

    v_ok := v_err IS NOT NULL AND v_err LIKE 'PITU_UNVALIDATED_BILLING_UPDATE%';
    SELECT * INTO v_bill FROM public.billings WHERE id = 'b0000000-0000-4000-8000-000000000002';

    INSERT INTO pg_test_results VALUES ('S5', 'TRIGGER tanpa audit VALID',
        'UPDATE ditolak PITU_UNVALIDATED_BILLING_UPDATE, status tetap UNPAID',
        format('error=%s status_sekarang=%s', coalesce(v_err, 'TIDAK ADA ERROR'), v_bill.status),
        CASE WHEN v_ok AND v_bill.status = 'UNPAID' THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S6 — TRIGGER: perubahan nominal dari jalur provider harus DITOLAK (AC-AMOUNT-01).
    --      Baris 1 SUDAH punya audit VALID untuk 202610 -> kalau nominal ikut berubah, trigger
    --      harus tetap menolak karena amount tidak boleh ditulis dari jalur PituCode.
    -- =========================================================================================
    v_err := NULL;
    BEGIN
        UPDATE public.billings SET source = 'PITUCODE', amount = amount + 1
         WHERE id = 'b0000000-0000-4000-8000-000000000001';
    EXCEPTION WHEN others THEN
        v_err := SQLERRM;
    END;

    SELECT * INTO v_bill FROM public.billings WHERE id = 'b0000000-0000-4000-8000-000000000001';
    v_ok := v_err IS NOT NULL AND v_err LIKE 'PITU_NOMINAL_WRITE_FORBIDDEN%' AND v_bill.amount = 17848;

    INSERT INTO pg_test_results VALUES ('S6', 'TRIGGER ubah nominal',
        'UPDATE ditolak PITU_NOMINAL_WRITE_FORBIDDEN, amount tetap 17848',
        format('error=%s amount=%s', coalesce(v_err, 'TIDAK ADA ERROR'), v_bill.amount),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S7 — resolve Stand Meter: prioritas BILLING (nilai tersimpan pada billing).
    -- =========================================================================================
    v_res := public.bmax_resolve_stand_meter('535110562204', '202610');
    v_ok := (v_res->>'stand_meter') = '00004055-00004097' AND (v_res->>'source') = 'BILLING';

    INSERT INTO pg_test_results VALUES ('S7', 'resolve prioritas BILLING',
        'stand_meter=00004055-00004097 source=BILLING',
        format('stand_meter=%s source=%s', v_res->>'stand_meter', v_res->>'source'),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S8 — resolve Stand Meter: prioritas AUDIT (billing kosong, audit VALID periode sama).
    -- =========================================================================================
    UPDATE public.billings SET stand_meter = NULL
     WHERE id = 'b0000000-0000-4000-8000-000000000001';  -- izin: owner, bukan jalur provider

    v_res := public.bmax_resolve_stand_meter('535110562204', '202610');
    v_ok := (v_res->>'stand_meter') = '00004055-00004097' AND (v_res->>'source') = 'AUDIT';

    INSERT INTO pg_test_results VALUES ('S8', 'resolve prioritas AUDIT',
        'billing kosong -> audit VALID dipakai (source=AUDIT)',
        format('stand_meter=%s source=%s', v_res->>'stand_meter', v_res->>'source'),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S9 — resolve Stand Meter: periode lain -> NONE (anti cross-period).
    -- =========================================================================================
    v_res := public.bmax_resolve_stand_meter('535110562204', '202609');
    v_ok := (v_res->>'stand_meter') IS NULL AND (v_res->>'source') = 'NONE';

    INSERT INTO pg_test_results VALUES ('S9', 'resolve periode 202609',
        'stand_meter NULL source=NONE (periode lain tidak dipakai)',
        format('stand_meter=%s source=%s', coalesce(v_res->>'stand_meter', 'NULL'), v_res->>'source'),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S10 — scope: biller B tidak boleh melihat Stand Meter pelanggan biller A.
    -- =========================================================================================
    PERFORM set_config('request.jwt.claim.sub', '33333333-3333-4333-8333-333333333333', true);
    v_res := public.bmax_resolve_stand_meter('535110562204', '202610');
    v_ok := (v_res->>'stand_meter') IS NULL AND (v_res->>'source') = 'NONE';

    INSERT INTO pg_test_results VALUES ('S10', 'scope biller lain',
        'biller B -> stand_meter NULL source=NONE',
        format('stand_meter=%s source=%s', coalesce(v_res->>'stand_meter', 'NULL'), v_res->>'source'),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S11 — view invoice kanonik: stand_meter fallback dari audit + nominal tidak berubah.
    --       (billing 1 sudah dikosongkan pada S8, jadi nilainya harus datang dari audit)
    -- =========================================================================================
    PERFORM set_config('request.jwt.claim.sub', '11111111-1111-4111-8111-111111111111', true);

    SELECT v.stand_meter, v.rptag_pln, v.admin_pln, v.penalty, v.invoice_total, v.category, v.status
      INTO v_bill
      FROM public.invoice_billing_display v
     WHERE v.idpel = '535110562204' AND split_part(v.period, ',', -1) = '202610'
     LIMIT 1;

    v_ok := v_bill.stand_meter = '00004055-00004097'
        AND v_bill.rptag_pln = 17848
        AND v_bill.admin_pln = 8900
        AND v_bill.penalty = 0
        AND v_bill.invoice_total = 26748
        AND v_bill.category = 'IRISAN'
        AND v_bill.status = 'UNPAID';

    INSERT INTO pg_test_results VALUES ('S11', 'view invoice_billing_display',
        'stand_meter dari audit; rptag 17848, admin 8900, denda 0, total 26748, kategori/status tetap',
        format('stand_meter=%s rptag=%s admin=%s denda=%s total=%s kategori=%s status=%s',
               v_bill.stand_meter, v_bill.rptag_pln, v_bill.admin_pln, v_bill.penalty,
               v_bill.invoice_total, v_bill.category, v_bill.status),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S12 — view audit: opsi security_invoker aktif.
    -- =========================================================================================
    SELECT EXISTS (
        SELECT 1 FROM pg_class c
        WHERE c.relname = 'bmax_latest_valid_audit'
          AND c.reloptions IS NOT NULL
          AND EXISTS (SELECT 1 FROM unnest(c.reloptions) o WHERE o = 'security_invoker=true')
    ) INTO v_ok;

    SELECT coalesce(array_to_string(c.reloptions, ','), '(tidak ada opsi)') INTO v_err
      FROM pg_class c WHERE c.relname = 'bmax_latest_valid_audit';

    INSERT INTO pg_test_results VALUES ('S12', 'view audit security_invoker',
        'reloptions memuat security_invoker=true',
        format('reloptions=%s', v_err),
        CASE WHEN v_ok THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S13 — AC-AMOUNT-01: nominal seluruh billings identik dengan nilai awal.
    -- =========================================================================================
    SELECT count(*) INTO v_changed FROM (
        SELECT i.id FROM pg_initial_billings i
        JOIN public.billings b ON b.id = i.id
        WHERE b.amount IS DISTINCT FROM i.amount
           OR b.admin_bank IS DISTINCT FROM i.admin_bank
           OR b.penalty IS DISTINCT FROM i.penalty
           OR b.category IS DISTINCT FROM i.category
           OR b.status IS DISTINCT FROM i.status
    ) d;

    INSERT INTO pg_test_results VALUES ('S13', 'nominal & status awal utuh (AC-AMOUNT-01)',
        '0 baris berubah pada amount/admin_bank/penalty/category/status',
        format('%s baris berubah dari %s', v_changed, (SELECT count(*) FROM pg_initial_billings)),
        CASE WHEN v_changed = 0 THEN 'PASS' ELSE 'FAIL' END);

    -- =========================================================================================
    -- S14 — peran anon tidak boleh mengeksekusi RPC gerbang.
    -- =========================================================================================
    v_err := NULL;
    BEGIN
        SET LOCAL ROLE anon;
        PERFORM public.bmax_record_pitu_inquiry('535110562204', '202610', v_audit, ARRAY['202610']);
    EXCEPTION WHEN insufficient_privilege THEN
        v_err := 'PERMISSION DENIED';
    WHEN others THEN
        v_err := SQLERRM;
    END;
    RESET ROLE;

    INSERT INTO pg_test_results VALUES ('S14', 'anon dilarang memanggil RPC gerbang',
        'PERMISSION DENIED',
        coalesce(v_err, 'DIIZINKAN (BAHAYA)'),
        CASE WHEN v_err = 'PERMISSION DENIED' THEN 'PASS' ELSE 'FAIL' END);
END
$$;

SELECT no, skenario, harapan, hasil, status FROM pg_test_results ORDER BY no;
