-- PHASE 39: Fix Admin Panel / Database Sync against the canonical production schema.
-- No table drops. No transaction hard deletes.

-- Shared result object for JSONB-returning admin RPCs.
CREATE OR REPLACE FUNCTION public.admin_refresh_master_customers()
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_role TEXT;
    r RECORD;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    SELECT p.role::text INTO v_role
    FROM public.profiles p
    WHERE p.id = auth.uid() AND p.active = true
    LIMIT 1;

    IF v_role IS DISTINCT FROM 'ADMIN' THEN
        RAISE EXCEPTION 'FORBIDDEN_ADMIN_ONLY';
    END IF;

    SELECT * INTO r FROM public.refresh_master_customers();

    RETURN jsonb_build_object(
        'total', COALESCE(r.source_rows, 0),
        'inserted', 0,
        'updated', COALESCE(r.upserted_rows, 0),
        'skipped', 0,
        'failed', COALESCE(r.unmatched_billers, 0),
        'unmatched_billers', COALESCE(r.unmatched_billers, 0)
    );
END;
$$;
REVOKE ALL ON FUNCTION public.admin_refresh_master_customers() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.admin_refresh_master_customers() TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_sync_customers(
    p_customers JSONB,
    p_job_id UUID DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_role TEXT;
    v_customer JSONB;
    v_idpel TEXT;
    v_biller_id TEXT;
    v_ulp_id TEXT;
    v_rbm_code TEXT;
    v_name TEXT;
    v_address TEXT;
    v_tariff TEXT;
    v_phone TEXT;
    v_status TEXT;
    v_power INTEGER;
    v_lat DOUBLE PRECISION;
    v_lon DOUBLE PRECISION;
    v_coordinate extensions.geography;
    v_exists BOOLEAN;
    v_total INTEGER := 0;
    v_inserted INTEGER := 0;
    v_updated INTEGER := 0;
    v_failed INTEGER := 0;
    v_skipped INTEGER := 0;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    SELECT p.role::text INTO v_role
    FROM public.profiles p
    WHERE p.id = auth.uid() AND p.active = true
    LIMIT 1;

    IF v_role IS DISTINCT FROM 'ADMIN' THEN
        RAISE EXCEPTION 'FORBIDDEN_ADMIN_ONLY';
    END IF;

    IF p_customers IS NULL OR jsonb_typeof(p_customers) <> 'array' THEN
        RAISE EXCEPTION 'INVALID_CUSTOMER_PAYLOAD_ARRAY';
    END IF;

    FOR v_customer IN SELECT value FROM jsonb_array_elements(p_customers)
    LOOP
        v_total := v_total + 1;
        BEGIN
            v_idpel := NULLIF(BTRIM(COALESCE(v_customer->>'id_pelanggan', v_customer->>'idpel')), '');
            IF v_idpel IS NULL THEN
                RAISE EXCEPTION 'IDPEL_REQUIRED';
            END IF;

            v_name := NULLIF(BTRIM(COALESCE(v_customer->>'name', v_customer->>'nama')), '');
            v_address := COALESCE(v_customer->>'address', v_customer->>'alamat', '');
            v_tariff := COALESCE(NULLIF(BTRIM(COALESCE(v_customer->>'tariff', v_customer->>'tarif')), ''), '');
            v_phone := COALESCE(v_customer->>'phone', v_customer->>'no_hp', '');
            v_status := UPPER(COALESCE(NULLIF(BTRIM(v_customer->>'status'), ''), 'ACTIVE'));

            v_power := NULLIF(REGEXP_REPLACE(
                COALESCE(v_customer->>'power', v_customer->>'daya', ''),
                '[^0-9-]', '', 'g'
            ), '')::INTEGER;

            v_biller_id := NULLIF(BTRIM(v_customer->>'biller_id'), '');
            v_ulp_id := NULLIF(BTRIM(COALESCE(v_customer->>'ulp_id', v_customer->>'ulp')), '');
            v_rbm_code := NULLIF(BTRIM(COALESCE(v_customer->>'rbm_code', v_customer->>'rbm')), '');

            v_lat := NULLIF(BTRIM(v_customer->>'latitude'), '')::DOUBLE PRECISION;
            v_lon := NULLIF(BTRIM(v_customer->>'longitude'), '')::DOUBLE PRECISION;

            IF v_lat IS NOT NULL AND v_lon IS NOT NULL
               AND v_lat BETWEEN -90 AND 90
               AND v_lon BETWEEN -180 AND 180 THEN
                v_coordinate := extensions.st_setsrid(extensions.st_makepoint(v_lon, v_lat), 4326)::extensions.geography;
            ELSE
                v_coordinate := NULL;
            END IF;

            SELECT EXISTS (
                SELECT 1 FROM public.customers c WHERE c.id_pelanggan = v_idpel
            ) INTO v_exists;

            INSERT INTO public.customers (
                id, id_pelanggan, nama, alamat, tarif, daya, koordinat, no_hp,
                status, biller_id, ulp_id, rbm_code, updated_at
            ) VALUES (
                gen_random_uuid(), v_idpel, COALESCE(v_name, ''), v_address, v_tariff,
                COALESCE(v_power, 0), v_coordinate, v_phone, v_status,
                v_biller_id, v_ulp_id, v_rbm_code, timezone('utc', now())
            )
            ON CONFLICT (id_pelanggan) DO UPDATE SET
                nama = COALESCE(NULLIF(EXCLUDED.nama, ''), public.customers.nama),
                alamat = CASE WHEN EXCLUDED.alamat <> '' THEN EXCLUDED.alamat ELSE public.customers.alamat END,
                tarif = CASE WHEN EXCLUDED.tarif <> '' THEN EXCLUDED.tarif ELSE public.customers.tarif END,
                daya = CASE WHEN EXCLUDED.daya IS NOT NULL AND EXCLUDED.daya > 0 THEN EXCLUDED.daya ELSE public.customers.daya END,
                koordinat = COALESCE(EXCLUDED.koordinat, public.customers.koordinat),
                no_hp = CASE WHEN EXCLUDED.no_hp <> '' THEN EXCLUDED.no_hp ELSE public.customers.no_hp END,
                status = CASE WHEN EXCLUDED.status <> '' THEN EXCLUDED.status ELSE public.customers.status END,
                biller_id = COALESCE(EXCLUDED.biller_id, public.customers.biller_id),
                ulp_id = COALESCE(EXCLUDED.ulp_id, public.customers.ulp_id),
                rbm_code = COALESCE(EXCLUDED.rbm_code, public.customers.rbm_code),
                updated_at = timezone('utc', now());

            IF v_exists THEN
                v_updated := v_updated + 1;
            ELSE
                v_inserted := v_inserted + 1;
            END IF;
        EXCEPTION WHEN OTHERS THEN
            v_failed := v_failed + 1;
            IF p_job_id IS NOT NULL THEN
                INSERT INTO public.sync_error_logs(job_id, record_identifier, error_type, error_message)
                VALUES (p_job_id, COALESCE(v_idpel, '<unknown>'), 'CUSTOMER_SYNC_ERROR', SQLERRM);
            END IF;
        END;
    END LOOP;

    IF p_job_id IS NOT NULL THEN
        UPDATE public.sync_jobs
        SET status = CASE WHEN v_failed > 0 THEN 'FAILED' ELSE 'COMPLETED' END,
            completed_at = timezone('utc', now()),
            total_records = v_total,
            inserted_records = v_inserted,
            updated_records = v_updated,
            skipped_records = v_skipped,
            failed_records = v_failed,
            error_count = v_failed
        WHERE id = p_job_id;
    END IF;

    RETURN jsonb_build_object(
        'total', v_total,
        'inserted', v_inserted,
        'updated', v_updated,
        'skipped', v_skipped,
        'failed', v_failed
    );
END;
$$;
REVOKE ALL ON FUNCTION public.admin_sync_customers(JSONB, UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.admin_sync_customers(JSONB, UUID) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_sync_billings(
    p_billings JSONB,
    p_job_id UUID DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_role TEXT;
    v_billing JSONB;
    v_idpel TEXT;
    v_period TEXT;
    v_status TEXT;
    v_category TEXT;
    v_source TEXT;
    v_external_reference TEXT;
    v_biller_id TEXT;
    v_ulp_id TEXT;
    v_rbm_code TEXT;
    v_customer_id UUID;
    v_existing_status TEXT;
    v_amount NUMERIC;
    v_admin_bank NUMERIC;
    v_penalty NUMERIC;
    v_due_date DATE;
    v_exists BOOLEAN;
    v_total INTEGER := 0;
    v_inserted INTEGER := 0;
    v_updated INTEGER := 0;
    v_failed INTEGER := 0;
    v_skipped INTEGER := 0;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    SELECT p.role::text INTO v_role
    FROM public.profiles p
    WHERE p.id = auth.uid() AND p.active = true
    LIMIT 1;

    IF v_role IS DISTINCT FROM 'ADMIN' THEN
        RAISE EXCEPTION 'FORBIDDEN_ADMIN_ONLY';
    END IF;

    IF p_billings IS NULL OR jsonb_typeof(p_billings) <> 'array' THEN
        RAISE EXCEPTION 'INVALID_BILLING_PAYLOAD_ARRAY';
    END IF;

    FOR v_billing IN SELECT value FROM jsonb_array_elements(p_billings)
    LOOP
        v_total := v_total + 1;
        BEGIN
            v_idpel := NULLIF(BTRIM(COALESCE(v_billing->>'id_pelanggan', v_billing->>'idpel')), '');
            v_period := NULLIF(BTRIM(v_billing->>'period'), '');
            IF v_idpel IS NULL OR v_period IS NULL THEN
                RAISE EXCEPTION 'IDPEL_AND_PERIOD_REQUIRED';
            END IF;

            SELECT c.id, c.biller_id, c.ulp_id, c.rbm_code
            INTO v_customer_id, v_biller_id, v_ulp_id, v_rbm_code
            FROM public.customers c
            WHERE c.id_pelanggan = v_idpel
            LIMIT 1;

            IF v_customer_id IS NULL THEN
                RAISE EXCEPTION 'CUSTOMER_NOT_FOUND:%', v_idpel;
            END IF;

            v_amount := NULLIF(BTRIM(COALESCE(v_billing->>'amount', v_billing->>'total_amount')), '')::NUMERIC;
            IF v_amount IS NULL OR v_amount < 0 THEN
                RAISE EXCEPTION 'INVALID_AMOUNT:%', v_idpel;
            END IF;

            v_admin_bank := COALESCE(NULLIF(BTRIM(v_billing->>'admin_bank'), '')::NUMERIC, 0);
            v_penalty := COALESCE(NULLIF(BTRIM(v_billing->>'penalty'), '')::NUMERIC, 0);
            v_due_date := NULLIF(BTRIM(v_billing->>'due_date'), '')::DATE;
            v_category := UPPER(COALESCE(NULLIF(BTRIM(v_billing->>'category'), ''), 'PREVENTIF'));
            IF v_category NOT IN ('PREVENTIF','KOREKTIF','IRISAN') THEN
                RAISE EXCEPTION 'INVALID_CATEGORY:%', v_category;
            END IF;

            v_status := UPPER(COALESCE(NULLIF(BTRIM(v_billing->>'status'), ''), 'UNPAID'));
            IF v_status IN ('LUNAS','SETTLED','SUCCESS') THEN v_status := 'PAID'; END IF;
            IF v_status IN ('BELUM_BAYAR','OUTSTANDING') THEN v_status := 'UNPAID'; END IF;
            IF v_status NOT IN ('PAID','UNPAID') THEN
                RAISE EXCEPTION 'INVALID_STATUS:%', v_status;
            END IF;

            v_source := COALESCE(NULLIF(BTRIM(v_billing->>'source'), ''), 'ADMIN_SYNC');
            v_external_reference := NULLIF(BTRIM(v_billing->>'external_reference'), '');

            SELECT b.status INTO v_existing_status
            FROM public.billings b
            WHERE b.customer_id = v_customer_id AND b.period = v_period
            LIMIT 1;

            IF v_existing_status = 'PAID' AND v_status <> 'PAID' THEN
                v_skipped := v_skipped + 1;
                CONTINUE;
            END IF;

            v_exists := v_existing_status IS NOT NULL;

            INSERT INTO public.billings (
                id, customer_id, period, amount, admin_bank, penalty, category,
                status, due_date, biller_id, ulp_id, rbm_code, source,
                external_reference, synced_at, updated_at
            ) VALUES (
                gen_random_uuid(), v_customer_id, v_period, v_amount, v_admin_bank, v_penalty,
                v_category, v_status, v_due_date, v_biller_id, v_ulp_id, v_rbm_code,
                v_source, v_external_reference, timezone('utc', now()), timezone('utc', now())
            )
            ON CONFLICT (customer_id, period) DO UPDATE SET
                amount = EXCLUDED.amount,
                admin_bank = EXCLUDED.admin_bank,
                penalty = EXCLUDED.penalty,
                category = EXCLUDED.category,
                status = CASE WHEN public.billings.status = 'PAID' AND EXCLUDED.status <> 'PAID'
                              THEN public.billings.status ELSE EXCLUDED.status END,
                due_date = COALESCE(EXCLUDED.due_date, public.billings.due_date),
                biller_id = COALESCE(EXCLUDED.biller_id, public.billings.biller_id),
                ulp_id = COALESCE(EXCLUDED.ulp_id, public.billings.ulp_id),
                rbm_code = COALESCE(EXCLUDED.rbm_code, public.billings.rbm_code),
                source = EXCLUDED.source,
                external_reference = COALESCE(EXCLUDED.external_reference, public.billings.external_reference),
                synced_at = timezone('utc', now()),
                updated_at = timezone('utc', now());

            IF v_exists THEN
                v_updated := v_updated + 1;
            ELSE
                v_inserted := v_inserted + 1;
            END IF;
        EXCEPTION WHEN OTHERS THEN
            v_failed := v_failed + 1;
            IF p_job_id IS NOT NULL THEN
                INSERT INTO public.sync_error_logs(job_id, record_identifier, error_type, error_message)
                VALUES (p_job_id, COALESCE(v_idpel, '<unknown>') || '_' || COALESCE(v_period, '<unknown>'), 'BILLING_SYNC_ERROR', SQLERRM);
            END IF;
        END;
    END LOOP;

    IF p_job_id IS NOT NULL THEN
        UPDATE public.sync_jobs
        SET status = CASE WHEN v_failed > 0 THEN 'FAILED' ELSE 'COMPLETED' END,
            completed_at = timezone('utc', now()),
            total_records = v_total,
            inserted_records = v_inserted,
            updated_records = v_updated,
            skipped_records = v_skipped,
            failed_records = v_failed,
            error_count = v_failed
        WHERE id = p_job_id;
    END IF;

    RETURN jsonb_build_object(
        'total', v_total,
        'inserted', v_inserted,
        'updated', v_updated,
        'skipped', v_skipped,
        'failed', v_failed
    );
END;
$$;
REVOKE ALL ON FUNCTION public.admin_sync_billings(JSONB, UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.admin_sync_billings(JSONB, UUID) TO authenticated;

-- Keep the existing DTO contract used by Android.
CREATE OR REPLACE FUNCTION public.get_production_health()
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_role TEXT;
    v_customer_count BIGINT;
    v_billing_count BIGINT;
    v_payment_count BIGINT;
    v_orphan_billing BIGINT;
    v_orphan_payment BIGINT;
    v_unassigned_task BIGINT;
    v_pending_sync BIGINT := 0;
    v_current_period TEXT;
    v_failed_pipeline BIGINT;
    v_failed_scheduler BIGINT;
BEGIN
    IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
    SELECT p.role::text INTO v_role FROM public.profiles p
      WHERE p.id = auth.uid() AND p.active = true LIMIT 1;
    IF v_role IS DISTINCT FROM 'ADMIN' THEN RAISE EXCEPTION 'FORBIDDEN_ADMIN_ONLY'; END IF;

    SELECT count(*) INTO v_customer_count FROM public.customers;
    SELECT count(*) INTO v_billing_count FROM public.billings;
    SELECT count(*) INTO v_payment_count FROM public.payments;
    SELECT count(*) INTO v_orphan_billing FROM public.billings b
      LEFT JOIN public.customers c ON c.id = b.customer_id WHERE c.id IS NULL;
    SELECT count(*) INTO v_orphan_payment FROM public.payments p
      LEFT JOIN public.customers c ON c.id = p.customer_id WHERE c.id IS NULL;
    SELECT count(*) INTO v_unassigned_task FROM public.field_tasks
      WHERE status IN ('PENDING','OPEN','ASSIGNED') AND assigned_to IS NULL;
    SELECT count(*) INTO v_failed_pipeline FROM public.billing_pipeline_runs WHERE status = 'FAILED';
    SELECT count(*) INTO v_failed_scheduler FROM public.billing_scheduler_runs WHERE status = 'FAILED';
    SELECT max(period) INTO v_current_period FROM public.billings;

    RETURN jsonb_build_object(
      'customer_count', v_customer_count,
      'billing_count', v_billing_count,
      'payment_count', v_payment_count,
      'orphan_billing', v_orphan_billing,
      'orphan_payment', v_orphan_payment,
      'unassigned_active_task', v_unassigned_task,
      'pending_sync', v_pending_sync,
      'current_period', COALESCE(v_current_period, ''),
      'failed_pipeline_runs', v_failed_pipeline,
      'failed_scheduler_runs', v_failed_scheduler,
      'healthy', (v_orphan_billing = 0 AND v_orphan_payment = 0 AND v_unassigned_task = 0 AND v_failed_pipeline = 0 AND v_failed_scheduler = 0),
      'checked_at', timezone('utc', now())
    );
END;
$$;
REVOKE ALL ON FUNCTION public.get_production_health() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_production_health() TO authenticated;
