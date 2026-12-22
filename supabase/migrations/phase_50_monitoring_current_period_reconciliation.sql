-- Monitoring-only correction: no tables or columns are added/removed.
-- Valid inquiry time uses synced_at with created_at fallback.
-- Each time-range uses the billing period represented by its end timestamp.

CREATE OR REPLACE FUNCTION public.get_billing_monitoring_summary(
  p_start_date timestamptz, p_end_date timestamptz,
  p_previous_start_date timestamptz, p_previous_end_date timestamptz
)
RETURNS TABLE(current_total numeric, previous_total numeric, difference numeric, percentage numeric, current_customers bigint, previous_customers bigint, customer_difference bigint, customer_percentage numeric, current_paid numeric, current_unpaid numeric, current_paid_customers bigint, current_unpaid_customers bigint, current_preventive numeric, previous_preventive numeric, preventive_difference numeric, preventive_percentage numeric, current_preventive_customers bigint, previous_preventive_customers bigint, preventive_customer_difference bigint, current_corrective numeric, previous_corrective numeric, corrective_difference numeric, corrective_percentage numeric, current_corrective_customers bigint, previous_corrective_customers bigint, corrective_customer_difference bigint, current_intersection numeric, previous_intersection numeric, intersection_difference numeric, intersection_percentage numeric, current_intersection_customers bigint, previous_intersection_customers bigint, intersection_customer_difference bigint)
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
AS $$
DECLARE
  v_role text; v_biller_id text; v_ulp_id uuid;
  v_current_period text := to_char(p_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM');
  v_previous_period text := CASE WHEN p_previous_end_date IS NULL THEN NULL ELSE to_char(p_previous_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM') END;
  v_c_total numeric:=0; v_c_cust bigint:=0; v_c_paid numeric:=0; v_c_unpaid numeric:=0; v_c_paid_cust bigint:=0; v_c_unpaid_cust bigint:=0;
  v_c_prev numeric:=0; v_c_prev_cust bigint:=0; v_c_corr numeric:=0; v_c_corr_cust bigint:=0; v_c_iris numeric:=0; v_c_iris_cust bigint:=0;
  v_p_total numeric:=0; v_p_cust bigint:=0; v_p_prev numeric:=0; v_p_prev_cust bigint:=0; v_p_corr numeric:=0; v_p_corr_cust bigint:=0; v_p_iris numeric:=0; v_p_iris_cust bigint:=0;
BEGIN
  SELECT upper(coalesce(role::text,'')), coalesce(nullif(trim(biller_id),''),nullif(trim(username),'')), ulp_id
  INTO v_role,v_biller_id,v_ulp_id FROM public.profiles
  WHERE id=auth.uid() AND active=true LIMIT 1;
  IF v_role NOT IN ('ADMIN','SUPERVISOR','MANAGER','BILLER') THEN RAISE EXCEPTION 'FORBIDDEN'; END IF;

  WITH scoped AS (
    SELECT b.* FROM public.billings b JOIN public.customers c ON c.id=b.customer_id
    WHERE COALESCE(b.synced_at,b.created_at)>=p_start_date AND COALESCE(b.synced_at,b.created_at)<=p_end_date
      AND b.period=v_current_period
      AND (v_role IN ('ADMIN','MANAGER') OR (v_role='SUPERVISOR' AND c.ulp_id=v_ulp_id) OR (v_role='BILLER' AND lower(trim(c.biller_id))=lower(trim(v_biller_id))))
  )
  SELECT coalesce(sum(total_amount),0),count(distinct customer_id),coalesce(sum(total_amount) filter(where status='PAID'),0),coalesce(sum(total_amount) filter(where status='UNPAID'),0),count(distinct customer_id) filter(where status='PAID'),count(distinct customer_id) filter(where status='UNPAID'),coalesce(sum(total_amount) filter(where category='PREVENTIF'),0),count(distinct customer_id) filter(where category='PREVENTIF'),coalesce(sum(total_amount) filter(where category='KOREKTIF'),0),count(distinct customer_id) filter(where category='KOREKTIF'),coalesce(sum(total_amount) filter(where category='IRISAN'),0),count(distinct customer_id) filter(where category='IRISAN')
  INTO v_c_total,v_c_cust,v_c_paid,v_c_unpaid,v_c_paid_cust,v_c_unpaid_cust,v_c_prev,v_c_prev_cust,v_c_corr,v_c_corr_cust,v_c_iris,v_c_iris_cust FROM scoped;

  WITH scoped AS (
    SELECT b.* FROM public.billings b JOIN public.customers c ON c.id=b.customer_id
    WHERE COALESCE(b.synced_at,b.created_at)>=p_previous_start_date AND COALESCE(b.synced_at,b.created_at)<=p_previous_end_date
      AND b.period=v_previous_period
      AND (v_role IN ('ADMIN','MANAGER') OR (v_role='SUPERVISOR' AND c.ulp_id=v_ulp_id) OR (v_role='BILLER' AND lower(trim(c.biller_id))=lower(trim(v_biller_id))))
  )
  SELECT coalesce(sum(total_amount),0),count(distinct customer_id),coalesce(sum(total_amount) filter(where category='PREVENTIF'),0),count(distinct customer_id) filter(where category='PREVENTIF'),coalesce(sum(total_amount) filter(where category='KOREKTIF'),0),count(distinct customer_id) filter(where category='KOREKTIF'),coalesce(sum(total_amount) filter(where category='IRISAN'),0),count(distinct customer_id) filter(where category='IRISAN')
  INTO v_p_total,v_p_cust,v_p_prev,v_p_prev_cust,v_p_corr,v_p_corr_cust,v_p_iris,v_p_iris_cust FROM scoped;

  RETURN QUERY SELECT v_c_total,v_p_total,v_c_total-v_p_total,CASE WHEN v_p_total>0 THEN ((v_c_total-v_p_total)/v_p_total)*100 ELSE 0 END, v_c_cust,v_p_cust,v_c_cust-v_p_cust,CASE WHEN v_p_cust>0 THEN ((v_c_cust-v_p_cust)::numeric/v_p_cust)*100 ELSE 0 END, v_c_paid,v_c_unpaid,v_c_paid_cust,v_c_unpaid_cust, v_c_prev,v_p_prev,v_c_prev-v_p_prev,CASE WHEN v_p_prev>0 THEN ((v_c_prev-v_p_prev)/v_p_prev)*100 ELSE 0 END,v_c_prev_cust,v_p_prev_cust,v_c_prev_cust-v_p_prev_cust, v_c_corr,v_p_corr,v_c_corr-v_p_corr,CASE WHEN v_p_corr>0 THEN ((v_c_corr-v_p_corr)/v_p_corr)*100 ELSE 0 END,v_c_corr_cust,v_p_corr_cust,v_c_corr_cust-v_p_corr_cust, v_c_iris,v_p_iris,v_c_iris-v_p_iris,CASE WHEN v_p_iris>0 THEN ((v_c_iris-v_p_iris)/v_p_iris)*100 ELSE 0 END,v_c_iris_cust,v_p_iris_cust,v_c_iris_cust-v_p_iris_cust;
END; $$;

CREATE OR REPLACE FUNCTION public.get_billing_daily_trend(p_start_date timestamptz,p_end_date timestamptz)
RETURNS TABLE(date_val date,total_amount numeric,customer_count bigint,paid_amount numeric,unpaid_amount numeric,preventive_amount numeric,corrective_amount numeric,intersection_amount numeric)
LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
AS $$
WITH me AS (
  SELECT upper(coalesce(p.role::text,'')) role,coalesce(nullif(trim(p.biller_id),''),nullif(trim(p.username),'')) biller_id,p.ulp_id
  FROM public.profiles p WHERE p.id=auth.uid() AND p.active=true LIMIT 1
), scoped AS (
  SELECT b.*,COALESCE(b.synced_at,b.created_at) AS inquiry_at FROM public.billings b
  JOIN public.customers c ON c.id=b.customer_id CROSS JOIN me
  WHERE COALESCE(b.synced_at,b.created_at)>=p_start_date AND COALESCE(b.synced_at,b.created_at)<=p_end_date
    AND b.period=to_char(p_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM')
    AND (me.role IN ('ADMIN','MANAGER') OR (me.role='SUPERVISOR' AND c.ulp_id=me.ulp_id) OR (me.role='BILLER' AND lower(trim(c.biller_id))=lower(trim(me.biller_id))))
)
SELECT DATE(inquiry_at),COALESCE(SUM(total_amount),0),COUNT(DISTINCT customer_id),COALESCE(SUM(total_amount) FILTER(WHERE status='PAID'),0),COALESCE(SUM(total_amount) FILTER(WHERE status='UNPAID'),0),COALESCE(SUM(total_amount) FILTER(WHERE category='PREVENTIF'),0),COALESCE(SUM(total_amount) FILTER(WHERE category='KOREKTIF'),0),COALESCE(SUM(total_amount) FILTER(WHERE category='IRISAN'),0)
FROM scoped GROUP BY DATE(inquiry_at) ORDER BY DATE(inquiry_at) ASC;
$$;
