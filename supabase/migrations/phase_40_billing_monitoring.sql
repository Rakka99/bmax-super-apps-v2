-- Migration: Billing Monitoring RPCs

-- 1. get_billing_monitoring_summary
CREATE OR REPLACE FUNCTION public.get_billing_monitoring_summary(
    p_start_date TIMESTAMPTZ,
    p_end_date TIMESTAMPTZ,
    p_previous_start_date TIMESTAMPTZ,
    p_previous_end_date TIMESTAMPTZ
)
RETURNS TABLE (
    current_total NUMERIC,
    previous_total NUMERIC,
    difference NUMERIC,
    percentage NUMERIC,
    current_customers BIGINT,
    previous_customers BIGINT,
    customer_difference BIGINT,
    customer_percentage NUMERIC,
    current_paid NUMERIC,
    current_unpaid NUMERIC,
    current_paid_customers BIGINT,
    current_unpaid_customers BIGINT,
    current_preventive NUMERIC,
    previous_preventive NUMERIC,
    preventive_difference NUMERIC,
    preventive_percentage NUMERIC,
    current_preventive_customers BIGINT,
    previous_preventive_customers BIGINT,
    preventive_customer_difference BIGINT,
    current_corrective NUMERIC,
    previous_corrective NUMERIC,
    corrective_difference NUMERIC,
    corrective_percentage NUMERIC,
    current_corrective_customers BIGINT,
    previous_corrective_customers BIGINT,
    corrective_customer_difference BIGINT,
    current_intersection NUMERIC,
    previous_intersection NUMERIC,
    intersection_difference NUMERIC,
    intersection_percentage NUMERIC,
    current_intersection_customers BIGINT,
    previous_intersection_customers BIGINT,
    intersection_customer_difference BIGINT
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    -- Current values
    v_c_total NUMERIC := 0;
    v_c_cust BIGINT := 0;
    v_c_paid NUMERIC := 0;
    v_c_unpaid NUMERIC := 0;
    v_c_paid_cust BIGINT := 0;
    v_c_unpaid_cust BIGINT := 0;
    
    v_c_prev NUMERIC := 0;
    v_c_prev_cust BIGINT := 0;
    
    v_c_corr NUMERIC := 0;
    v_c_corr_cust BIGINT := 0;
    
    v_c_iris NUMERIC := 0;
    v_c_iris_cust BIGINT := 0;

    -- Previous values
    v_p_total NUMERIC := 0;
    v_p_cust BIGINT := 0;
    
    v_p_prev NUMERIC := 0;
    v_p_prev_cust BIGINT := 0;
    
    v_p_corr NUMERIC := 0;
    v_p_corr_cust BIGINT := 0;
    
    v_p_iris NUMERIC := 0;
    v_p_iris_cust BIGINT := 0;
BEGIN
    -- Query for Current Period
    SELECT 
        COALESCE(SUM(total_amount), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)),
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'PAID'), 0),
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'UNPAID'), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE status = 'PAID'),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE status = 'UNPAID'),
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'PREVENTIF'), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE category = 'PREVENTIF'),
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'KOREKTIF'), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE category = 'KOREKTIF'),
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'IRISAN'), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE category = 'IRISAN')
    INTO 
        v_c_total, v_c_cust, v_c_paid, v_c_unpaid, v_c_paid_cust, v_c_unpaid_cust,
        v_c_prev, v_c_prev_cust, v_c_corr, v_c_corr_cust, v_c_iris, v_c_iris_cust
    FROM public.billings
    WHERE created_at >= p_start_date AND created_at <= p_end_date;

    -- Query for Previous Period
    SELECT 
        COALESCE(SUM(total_amount), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)),
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'PREVENTIF'), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE category = 'PREVENTIF'),
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'KOREKTIF'), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE category = 'KOREKTIF'),
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'IRISAN'), 0),
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) FILTER (WHERE category = 'IRISAN')
    INTO 
        v_p_total, v_p_cust, v_p_prev, v_p_prev_cust, v_p_corr, v_p_corr_cust, v_p_iris, v_p_iris_cust
    FROM public.billings
    WHERE created_at >= p_previous_start_date AND created_at <= p_previous_end_date;

    RETURN QUERY SELECT
        v_c_total,
        v_p_total,
        v_c_total - v_p_total,
        CASE WHEN v_p_total > 0 THEN ((v_c_total - v_p_total) / v_p_total) * 100 ELSE 0 END,
        v_c_cust,
        v_p_cust,
        v_c_cust - v_p_cust,
        CASE WHEN v_p_cust > 0 THEN ((v_c_cust - v_p_cust)::NUMERIC / v_p_cust) * 100 ELSE 0 END,
        v_c_paid,
        v_c_unpaid,
        v_c_paid_cust,
        v_c_unpaid_cust,
        
        v_c_prev,
        v_p_prev,
        v_c_prev - v_p_prev,
        CASE WHEN v_p_prev > 0 THEN ((v_c_prev - v_p_prev) / v_p_prev) * 100 ELSE 0 END,
        v_c_prev_cust,
        v_p_prev_cust,
        v_c_prev_cust - v_p_prev_cust,
        
        v_c_corr,
        v_p_corr,
        v_c_corr - v_p_corr,
        CASE WHEN v_p_corr > 0 THEN ((v_c_corr - v_p_corr) / v_p_corr) * 100 ELSE 0 END,
        v_c_corr_cust,
        v_p_corr_cust,
        v_c_corr_cust - v_p_corr_cust,
        
        v_c_iris,
        v_p_iris,
        v_c_iris - v_p_iris,
        CASE WHEN v_p_iris > 0 THEN ((v_c_iris - v_p_iris) / v_p_iris) * 100 ELSE 0 END,
        v_c_iris_cust,
        v_p_iris_cust,
        v_c_iris_cust - v_p_iris_cust;
END;
$$;


-- 2. get_billing_daily_trend
CREATE OR REPLACE FUNCTION public.get_billing_daily_trend(
    p_start_date TIMESTAMPTZ,
    p_end_date TIMESTAMPTZ
)
RETURNS TABLE (
    date_val DATE,
    total_amount NUMERIC,
    customer_count BIGINT,
    paid_amount NUMERIC,
    unpaid_amount NUMERIC,
    preventive_amount NUMERIC,
    corrective_amount NUMERIC,
    intersection_amount NUMERIC
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT 
        DATE(created_at) AS date_val,
        COALESCE(SUM(total_amount), 0) AS total_amount,
        COUNT(DISTINCT COALESCE(customer_id::TEXT, id::TEXT)) AS customer_count,
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'PAID'), 0) AS paid_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'UNPAID'), 0) AS unpaid_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'PREVENTIF'), 0) AS preventive_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'KOREKTIF'), 0) AS corrective_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE category = 'IRISAN'), 0) AS intersection_amount
    FROM public.billings
    WHERE created_at >= p_start_date AND created_at <= p_end_date
    GROUP BY DATE(created_at)
    ORDER BY DATE(created_at) ASC;
$$;

-- Setup publication (just to be safe)
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_publication_tables WHERE pubname='supabase_realtime' AND schemaname='public' AND tablename='billings') THEN
    ALTER PUBLICATION supabase_realtime ADD TABLE public.billings;
  END IF;
END $$;
