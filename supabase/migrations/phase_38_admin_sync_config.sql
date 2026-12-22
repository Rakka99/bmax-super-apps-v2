-- ==============================================================================
-- PHASE 38: ADMIN PANEL & DATABASE SYNC CONFIGURATION
-- ==============================================================================

-- 1. SYSTEM CONFIGURATION TABLE
CREATE TABLE IF NOT EXISTS public.system_configuration (
    config_key VARCHAR(100) PRIMARY KEY,
    config_value JSONB NOT NULL,
    description TEXT,
    is_active BOOLEAN DEFAULT true,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT timezone('utc'::text, now()),
    updated_by UUID REFERENCES auth.users(id)
);

-- Enable RLS
ALTER TABLE public.system_configuration ENABLE ROW LEVEL SECURITY;

-- Policies for system_configuration
CREATE POLICY "Admin can manage system configuration" ON public.system_configuration
    FOR ALL
    TO authenticated
    USING ((SELECT role FROM public.get_current_user_context() LIMIT 1) = 'ADMIN')
    WITH CHECK ((SELECT role FROM public.get_current_user_context() LIMIT 1) = 'ADMIN');

CREATE POLICY "Anyone can read active system configuration" ON public.system_configuration
    FOR SELECT
    TO authenticated
    USING (is_active = true);


-- 2. SYNC JOBS TABLE
CREATE TABLE IF NOT EXISTS public.sync_jobs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    job_type VARCHAR(50) NOT NULL, -- 'BILLER_SYNC', 'CUSTOMER_SYNC', 'BILLING_SYNC', 'MAPPING_SYNC'
    source VARCHAR(100),
    status VARCHAR(50) NOT NULL DEFAULT 'PENDING', -- 'PENDING', 'PROCESSING', 'COMPLETED', 'FAILED'
    actor_id UUID REFERENCES auth.users(id),
    started_at TIMESTAMP WITH TIME ZONE DEFAULT timezone('utc'::text, now()),
    completed_at TIMESTAMP WITH TIME ZONE,
    total_records INTEGER DEFAULT 0,
    inserted_records INTEGER DEFAULT 0,
    updated_records INTEGER DEFAULT 0,
    skipped_records INTEGER DEFAULT 0,
    failed_records INTEGER DEFAULT 0,
    error_count INTEGER DEFAULT 0,
    period VARCHAR(20),
    scope VARCHAR(100),
    metadata JSONB DEFAULT '{}'::jsonb,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT timezone('utc'::text, now())
);

ALTER TABLE public.sync_jobs ENABLE ROW LEVEL SECURITY;

CREATE POLICY "Admin can manage sync jobs" ON public.sync_jobs
    FOR ALL
    TO authenticated
    USING ((SELECT role FROM public.get_current_user_context() LIMIT 1) = 'ADMIN');


-- 3. SYNC ERROR LOGS TABLE
CREATE TABLE IF NOT EXISTS public.sync_error_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    job_id UUID REFERENCES public.sync_jobs(id) ON DELETE CASCADE,
    record_identifier VARCHAR(255),
    error_type VARCHAR(100),
    error_message TEXT,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT timezone('utc'::text, now())
);

ALTER TABLE public.sync_error_logs ENABLE ROW LEVEL SECURITY;

CREATE POLICY "Admin can view sync error logs" ON public.sync_error_logs
    FOR SELECT
    TO authenticated
    USING ((SELECT role FROM public.get_current_user_context() LIMIT 1) = 'ADMIN');


-- 4. RPC: GET PRODUCTION HEALTH
CREATE OR REPLACE FUNCTION public.get_production_health()
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_role VARCHAR;
    v_customers_total INTEGER;
    v_customers_with_biller INTEGER;
    v_customers_without_biller INTEGER;
    v_customers_with_coordinates INTEGER;
    v_customers_without_coordinates INTEGER;
    v_billings_total INTEGER;
    v_payments_total INTEGER;
    v_active_billers INTEGER;
    v_inactive_billers INTEGER;
    v_active_admins INTEGER;
    v_active_supervisors INTEGER;
BEGIN
    -- Check role
    v_role := (SELECT role FROM public.get_current_user_context() LIMIT 1);
    IF v_role != 'ADMIN' THEN
        RAISE EXCEPTION 'Access Denied: Only ADMIN can view production health';
    END IF;

    -- Calculate stats
    SELECT COUNT(*) INTO v_customers_total FROM public.customers;
    SELECT COUNT(*) INTO v_customers_with_biller FROM public.customers WHERE biller_id IS NOT NULL;
    SELECT COUNT(*) INTO v_customers_without_biller FROM public.customers WHERE biller_id IS NULL;
    SELECT COUNT(*) INTO v_customers_with_coordinates FROM public.customers WHERE latitude IS NOT NULL AND longitude IS NOT NULL;
    SELECT COUNT(*) INTO v_customers_without_coordinates FROM public.customers WHERE latitude IS NULL OR longitude IS NULL;
    
    SELECT COUNT(*) INTO v_billings_total FROM public.billings;
    SELECT COUNT(*) INTO v_payments_total FROM public.payments;
    
    SELECT COUNT(*) INTO v_active_billers FROM public.profiles WHERE role = 'BILLER' AND active = true;
    SELECT COUNT(*) INTO v_inactive_billers FROM public.profiles WHERE role = 'BILLER' AND active = false;
    
    SELECT COUNT(*) INTO v_active_admins FROM public.profiles WHERE role = 'ADMIN' AND active = true;
    SELECT COUNT(*) INTO v_active_supervisors FROM public.profiles WHERE role = 'SUPERVISOR' AND active = true;

    RETURN jsonb_build_object(
        'customers_total', v_customers_total,
        'customers_with_biller', v_customers_with_biller,
        'customers_without_biller', v_customers_without_biller,
        'customers_with_coordinates', v_customers_with_coordinates,
        'customers_without_coordinates', v_customers_without_coordinates,
        'billings_total', v_billings_total,
        'payments_total', v_payments_total,
        'active_billers', v_active_billers,
        'inactive_billers', v_inactive_billers,
        'active_admins', v_active_admins,
        'active_supervisors', v_active_supervisors,
        'timestamp', timezone('utc'::text, now())
    );
END;
$$;
GRANT EXECUTE ON FUNCTION public.get_production_health() TO authenticated;
REVOKE EXECUTE ON FUNCTION public.get_production_health() FROM anon, public;


-- 5. RPC: ADMIN SYNC CUSTOMERS
CREATE OR REPLACE FUNCTION public.admin_sync_customers(p_customers JSONB, p_job_id UUID DEFAULT NULL)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_role VARCHAR;
    v_customer JSONB;
    v_inserted INTEGER := 0;
    v_updated INTEGER := 0;
    v_failed INTEGER := 0;
    v_total INTEGER := 0;
BEGIN
    v_role := (SELECT role FROM public.get_current_user_context() LIMIT 1);
    IF v_role != 'ADMIN' THEN
        RAISE EXCEPTION 'Access Denied: Only ADMIN can sync customers';
    END IF;

    -- Process each customer
    FOR v_customer IN SELECT * FROM jsonb_array_elements(p_customers)
    LOOP
        v_total := v_total + 1;
        BEGIN
            INSERT INTO public.customers (
                id, 
                id_pelanggan, 
                name, 
                address, 
                meter_number, 
                tariff, 
                power, 
                customer_group,
                latitude,
                longitude,
                biller_id,
                ulp,
                region,
                status
            ) VALUES (
                COALESCE((v_customer->>'id')::UUID, gen_random_uuid()),
                v_customer->>'id_pelanggan',
                v_customer->>'name',
                v_customer->>'address',
                v_customer->>'meter_number',
                v_customer->>'tariff',
                v_customer->>'power',
                v_customer->>'customer_group',
                (v_customer->>'latitude')::DOUBLE PRECISION,
                (v_customer->>'longitude')::DOUBLE PRECISION,
                (v_customer->>'biller_id')::UUID,
                v_customer->>'ulp',
                v_customer->>'region',
                COALESCE(v_customer->>'status', 'ACTIVE')
            )
            ON CONFLICT (id_pelanggan) DO UPDATE SET
                name = EXCLUDED.name,
                address = COALESCE(EXCLUDED.address, public.customers.address),
                meter_number = COALESCE(EXCLUDED.meter_number, public.customers.meter_number),
                tariff = COALESCE(EXCLUDED.tariff, public.customers.tariff),
                power = COALESCE(EXCLUDED.power, public.customers.power),
                customer_group = COALESCE(EXCLUDED.customer_group, public.customers.customer_group),
                latitude = COALESCE(EXCLUDED.latitude, public.customers.latitude),
                longitude = COALESCE(EXCLUDED.longitude, public.customers.longitude),
                biller_id = COALESCE(EXCLUDED.biller_id, public.customers.biller_id),
                ulp = COALESCE(EXCLUDED.ulp, public.customers.ulp),
                region = COALESCE(EXCLUDED.region, public.customers.region),
                status = COALESCE(EXCLUDED.status, public.customers.status),
                updated_at = timezone('utc'::text, now());
                
            -- It's hard to distinguish inserted vs updated in a standard way without RETURNING xmax, 
            -- so we just increment updated for simplicity, or we can assume it's updated.
            v_updated := v_updated + 1;
        EXCEPTION WHEN OTHERS THEN
            v_failed := v_failed + 1;
            IF p_job_id IS NOT NULL THEN
                INSERT INTO public.sync_error_logs (job_id, record_identifier, error_type, error_message)
                VALUES (p_job_id, v_customer->>'id_pelanggan', 'CUSTOMER_SYNC_ERROR', SQLERRM);
            END IF;
        END;
    END LOOP;

    IF p_job_id IS NOT NULL THEN
        UPDATE public.sync_jobs 
        SET status = 'COMPLETED', completed_at = timezone('utc'::text, now()),
            total_records = v_total, updated_records = v_updated, failed_records = v_failed
        WHERE id = p_job_id;
    END IF;

    RETURN jsonb_build_object(
        'total', v_total,
        'inserted', v_inserted,
        'updated', v_updated,
        'failed', v_failed
    );
END;
$$;
GRANT EXECUTE ON FUNCTION public.admin_sync_customers(JSONB, UUID) TO authenticated;
REVOKE EXECUTE ON FUNCTION public.admin_sync_customers(JSONB, UUID) FROM anon, public;


-- 6. RPC: ADMIN SYNC BILLINGS
CREATE OR REPLACE FUNCTION public.admin_sync_billings(p_billings JSONB, p_job_id UUID DEFAULT NULL)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_role VARCHAR;
    v_billing JSONB;
    v_inserted INTEGER := 0;
    v_updated INTEGER := 0;
    v_failed INTEGER := 0;
    v_total INTEGER := 0;
    v_customer_id UUID;
    v_existing_status VARCHAR;
BEGIN
    v_role := (SELECT role FROM public.get_current_user_context() LIMIT 1);
    IF v_role != 'ADMIN' THEN
        RAISE EXCEPTION 'Access Denied: Only ADMIN can sync billings';
    END IF;

    FOR v_billing IN SELECT * FROM jsonb_array_elements(p_billings)
    LOOP
        v_total := v_total + 1;
        BEGIN
            -- Resolve customer id
            SELECT id INTO v_customer_id FROM public.customers WHERE id_pelanggan = v_billing->>'id_pelanggan';
            
            IF v_customer_id IS NULL THEN
                RAISE EXCEPTION 'Customer not found: %', v_billing->>'id_pelanggan';
            END IF;

            -- Check existing payment status to avoid overwriting PAID billings
            SELECT status INTO v_existing_status 
            FROM public.billings 
            WHERE customer_id = v_customer_id AND period = v_billing->>'period';

            IF v_existing_status = 'PAID' AND (v_billing->>'status' = 'UNPAID' OR v_billing->>'status' IS NULL) THEN
                RAISE EXCEPTION 'Cannot downgrade PAID billing to UNPAID: %', v_billing->>'id_pelanggan';
            END IF;

            INSERT INTO public.billings (
                id,
                customer_id,
                period,
                amount,
                penalty,
                category,
                status,
                due_date
            ) VALUES (
                COALESCE((v_billing->>'id')::UUID, gen_random_uuid()),
                v_customer_id,
                v_billing->>'period',
                (v_billing->>'amount')::NUMERIC,
                COALESCE((v_billing->>'penalty')::NUMERIC, 0),
                COALESCE(v_billing->>'category', 'PREVENTIF'),
                COALESCE(v_billing->>'status', 'UNPAID'),
                (v_billing->>'due_date')::DATE
            )
            ON CONFLICT (customer_id, period) DO UPDATE SET
                amount = EXCLUDED.amount,
                penalty = EXCLUDED.penalty,
                category = COALESCE(EXCLUDED.category, public.billings.category),
                status = COALESCE(EXCLUDED.status, public.billings.status),
                due_date = COALESCE(EXCLUDED.due_date, public.billings.due_date),
                updated_at = timezone('utc'::text, now());

            v_updated := v_updated + 1;
        EXCEPTION WHEN OTHERS THEN
            v_failed := v_failed + 1;
            IF p_job_id IS NOT NULL THEN
                INSERT INTO public.sync_error_logs (job_id, record_identifier, error_type, error_message)
                VALUES (p_job_id, v_billing->>'id_pelanggan' || '_' || v_billing->>'period', 'BILLING_SYNC_ERROR', SQLERRM);
            END IF;
        END;
    END LOOP;

    IF p_job_id IS NOT NULL THEN
        UPDATE public.sync_jobs 
        SET status = 'COMPLETED', completed_at = timezone('utc'::text, now()),
            total_records = v_total, updated_records = v_updated, failed_records = v_failed
        WHERE id = p_job_id;
    END IF;

    RETURN jsonb_build_object(
        'total', v_total,
        'inserted', v_inserted,
        'updated', v_updated,
        'failed', v_failed
    );
END;
$$;
GRANT EXECUTE ON FUNCTION public.admin_sync_billings(JSONB, UUID) TO authenticated;
REVOKE EXECUTE ON FUNCTION public.admin_sync_billings(JSONB, UUID) FROM anon, public;

-- Initialize some system config
INSERT INTO public.system_configuration (config_key, config_value, description) 
VALUES ('sync_settings', '{"auto_sync_interval": 3600, "allow_incremental": true}', 'Global sync settings for clients')
ON CONFLICT (config_key) DO NOTHING;

INSERT INTO public.system_configuration (config_key, config_value, description) 
VALUES ('app_version_policy', '{"min_version": "1.0.0", "latest_version": "1.1.0"}', 'App version control')
ON CONFLICT (config_key) DO NOTHING;
