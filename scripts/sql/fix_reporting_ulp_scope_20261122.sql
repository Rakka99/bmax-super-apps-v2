-- ============================================================================
-- fix_reporting_ulp_scope_20261122.sql
--
-- Melanjutkan isolasi ULP untuk RPC laporan/monitoring yang dipakai akun
-- ADMIN dan SUPERVISOR:
--   - get_billing_daily_trend
--   - get_billing_monitoring_summary
--   - get_operational_report
--   - get_field_operations_summary
--
-- Semua memakai aturan yang sama:
--   ADMIN ulp_id NULL  -> semua ULP
--   ADMIN ulp_id terisi / SUPERVISOR -> ULP sendiri
--   BILLER -> biller sendiri
-- Baris ber-ulp_id NULL dipetakan ke Sumedang Kota lewat ulp_legacy_id(),
-- konsisten dengan RLS yang sudah ada.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

-- ----------------------------------------------------------------------------
-- 1) Tren harian tagihan
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_billing_daily_trend(
  p_start_date timestamp with time zone,
  p_end_date timestamp with time zone
)
RETURNS TABLE(
  date_val date,
  total_amount numeric,
  customer_count bigint,
  paid_amount numeric,
  unpaid_amount numeric,
  preventive_amount numeric,
  corrective_amount numeric,
  intersection_amount numeric,
  total_rptag numeric,
  paid_rptag numeric,
  unpaid_rptag numeric,
  preventive_rptag numeric,
  corrective_rptag numeric,
  intersection_rptag numeric
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
    WITH me AS (
        SELECT upper(coalesce(p.role::text,'')) role,
               coalesce(nullif(trim(p.biller_id),''),nullif(trim(p.username),'')) biller_id,
               p.ulp_id
        FROM public.profiles p
        WHERE p.id=auth.uid() AND p.active=true
        LIMIT 1
    ),
    scoped AS (
        SELECT b.*, COALESCE(b.synced_at,b.created_at) AS inquiry_at
        FROM public.billings b
        JOIN public.customers c ON c.id=b.customer_id
        CROSS JOIN me
        WHERE COALESCE(b.synced_at,b.created_at) >= p_start_date
          AND COALESCE(b.synced_at,b.created_at) <= p_end_date
          AND b.period = to_char(p_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM')
          AND (
            (me.role IN ('ADMIN','MANAGER') AND (
              me.ulp_id IS NULL
              OR b.ulp_id = me.ulp_id
              OR (b.ulp_id IS NULL AND me.ulp_id = public.ulp_legacy_id())
            ))
            OR (me.role='SUPERVISOR' AND (
              b.ulp_id = me.ulp_id
              OR (b.ulp_id IS NULL AND me.ulp_id = public.ulp_legacy_id())
            ))
            OR (me.role='BILLER' AND lower(trim(c.biller_id))=lower(trim(me.biller_id)) AND NOT public.is_shared_supervisor_rbm(b.rbm_code))
          )
    )
    SELECT DATE(inquiry_at),
           COALESCE(SUM(amount),0),
           COUNT(DISTINCT customer_id),
           COALESCE(SUM(amount) FILTER(WHERE status='PAID'),0),
           COALESCE(SUM(amount) FILTER(WHERE status='UNPAID'),0),
           COALESCE(SUM(amount) FILTER(WHERE category='PREVENTIF'),0),
           COALESCE(SUM(amount) FILTER(WHERE category='KOREKTIF'),0),
           COALESCE(SUM(amount) FILTER(WHERE category='IRISAN'),0),
           COALESCE(SUM(amount),0) AS total_rptag,
           COALESCE(SUM(amount) FILTER(WHERE status='PAID'),0) AS paid_rptag,
           COALESCE(SUM(amount) FILTER(WHERE status='UNPAID'),0) AS unpaid_rptag,
           COALESCE(SUM(amount) FILTER(WHERE category='PREVENTIF'),0) AS preventive_rptag,
           COALESCE(SUM(amount) FILTER(WHERE category='KOREKTIF'),0) AS corrective_rptag,
           COALESCE(SUM(amount) FILTER(WHERE category='IRISAN'),0) AS intersection_rptag
    FROM scoped
    GROUP BY DATE(inquiry_at)
    ORDER BY DATE(inquiry_at) ASC;
$function$;

GRANT EXECUTE ON FUNCTION public.get_billing_daily_trend(timestamp with time zone, timestamp with time zone) TO authenticated, service_role;

-- ----------------------------------------------------------------------------
-- 2) Ringkasan monitoring tagihan
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_billing_monitoring_summary(
  p_start_date timestamp with time zone,
  p_end_date timestamp with time zone,
  p_previous_start_date timestamp with time zone,
  p_previous_end_date timestamp with time zone
)
RETURNS TABLE(
  current_total numeric,
  previous_total numeric,
  difference numeric,
  percentage numeric,
  current_customers bigint,
  previous_customers bigint,
  customer_difference bigint,
  customer_percentage numeric,
  current_paid numeric,
  current_unpaid numeric,
  current_paid_customers bigint,
  current_unpaid_customers bigint,
  current_preventive numeric,
  previous_preventive numeric,
  preventive_difference numeric,
  preventive_percentage numeric,
  current_preventive_customers bigint,
  previous_preventive_customers bigint,
  preventive_customer_difference bigint,
  current_corrective numeric,
  previous_corrective numeric,
  corrective_difference numeric,
  corrective_percentage numeric,
  current_corrective_customers bigint,
  previous_corrective_customers bigint,
  corrective_customer_difference bigint,
  current_intersection numeric,
  previous_intersection numeric,
  intersection_difference numeric,
  intersection_percentage numeric,
  current_intersection_customers bigint,
  previous_intersection_customers bigint,
  intersection_customer_difference bigint
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
DECLARE
  v_role text;
  v_biller_id text;
  v_ulp_id text;
  v_current_period text := to_char(p_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM');
  v_previous_period text := CASE WHEN p_previous_end_date IS NULL THEN NULL ELSE to_char(p_previous_end_date AT TIME ZONE 'Asia/Jakarta','YYYYMM') END;
  v_c_total numeric:=0; v_c_cust bigint:=0; v_c_paid numeric:=0; v_c_unpaid numeric:=0; v_c_paid_cust bigint:=0; v_c_unpaid_cust bigint:=0;
  v_c_prev numeric:=0; v_c_prev_cust bigint:=0; v_c_corr numeric:=0; v_c_corr_cust bigint:=0; v_c_iris numeric:=0; v_c_iris_cust bigint:=0;
  v_p_total numeric:=0; v_p_cust bigint:=0; v_p_prev numeric:=0; v_p_prev_cust bigint:=0; v_p_corr numeric:=0; v_p_corr_cust bigint:=0; v_p_iris numeric:=0; v_p_iris_cust bigint:=0;
BEGIN
  SELECT upper(coalesce(role::text,'')),
         coalesce(nullif(trim(biller_id),''), nullif(trim(username),'')),
         ulp_id
    INTO v_role,v_biller_id,v_ulp_id
  FROM public.profiles
  WHERE id=auth.uid() AND active=true
  LIMIT 1;

  IF v_role NOT IN ('ADMIN','SUPERVISOR','MANAGER','BILLER') THEN
    RAISE EXCEPTION 'FORBIDDEN';
  END IF;

  WITH scoped AS (
    SELECT b.*
    FROM public.billings b
    JOIN public.customers c ON c.id=b.customer_id
    WHERE COALESCE(b.synced_at,b.created_at) >= p_start_date
      AND COALESCE(b.synced_at,b.created_at) <= p_end_date
      AND b.period = v_current_period
      AND (
        (v_role IN ('ADMIN','MANAGER') AND (
          v_ulp_id IS NULL
          OR b.ulp_id = v_ulp_id
          OR (b.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())
        ))
        OR (v_role='SUPERVISOR' AND (
          b.ulp_id = v_ulp_id
          OR (b.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())
        ))
        OR (v_role='BILLER' AND lower(trim(c.biller_id))=lower(trim(v_biller_id)) AND NOT public.is_shared_supervisor_rbm(b.rbm_code))
      )
  )
  SELECT coalesce(sum(amount),0), count(distinct customer_id),
         coalesce(sum(amount) filter(where status='PAID'),0),
         coalesce(sum(amount) filter(where status='UNPAID'),0),
         count(distinct customer_id) filter(where status='PAID'),
         count(distinct customer_id) filter(where status='UNPAID'),
         coalesce(sum(amount) filter(where category='PREVENTIF'),0), count(distinct customer_id) filter(where category='PREVENTIF'),
         coalesce(sum(amount) filter(where category='KOREKTIF'),0), count(distinct customer_id) filter(where category='KOREKTIF'),
         coalesce(sum(amount) filter(where category='IRISAN'),0), count(distinct customer_id) filter(where category='IRISAN')
    INTO v_c_total,v_c_cust,v_c_paid,v_c_unpaid,v_c_paid_cust,v_c_unpaid_cust,
         v_c_prev,v_c_prev_cust,v_c_corr,v_c_corr_cust,v_c_iris,v_c_iris_cust
  FROM scoped;

  WITH scoped AS (
    SELECT b.*
    FROM public.billings b
    JOIN public.customers c ON c.id=b.customer_id
    WHERE COALESCE(b.synced_at,b.created_at) >= p_previous_start_date
      AND COALESCE(b.synced_at,b.created_at) <= p_previous_end_date
      AND b.period = v_previous_period
      AND (
        (v_role IN ('ADMIN','MANAGER') AND (
          v_ulp_id IS NULL
          OR b.ulp_id = v_ulp_id
          OR (b.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())
        ))
        OR (v_role='SUPERVISOR' AND (
          b.ulp_id = v_ulp_id
          OR (b.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())
        ))
        OR (v_role='BILLER' AND lower(trim(c.biller_id))=lower(trim(v_biller_id)) AND NOT public.is_shared_supervisor_rbm(b.rbm_code))
      )
  )
  SELECT coalesce(sum(amount),0), count(distinct customer_id),
         coalesce(sum(amount) filter(where category='PREVENTIF'),0), count(distinct customer_id) filter(where category='PREVENTIF'),
         coalesce(sum(amount) filter(where category='KOREKTIF'),0), count(distinct customer_id) filter(where category='KOREKTIF'),
         coalesce(sum(amount) filter(where category='IRISAN'),0), count(distinct customer_id) filter(where category='IRISAN')
    INTO v_p_total,v_p_cust,v_p_prev,v_p_prev_cust,v_p_corr,v_p_corr_cust,v_p_iris,v_p_iris_cust
  FROM scoped;

  RETURN QUERY SELECT
    v_c_total,v_p_total,v_c_total-v_p_total,CASE WHEN v_p_total>0 THEN ((v_c_total-v_p_total)/v_p_total)*100 ELSE 0 END,
    v_c_cust,v_p_cust,v_c_cust-v_p_cust,CASE WHEN v_p_cust>0 THEN ((v_c_cust-v_p_cust)::numeric/v_p_cust)*100 ELSE 0 END,
    v_c_paid,v_c_unpaid,v_c_paid_cust,v_c_unpaid_cust,
    v_c_prev,v_p_prev,v_c_prev-v_p_prev,CASE WHEN v_p_prev>0 THEN ((v_c_prev-v_p_prev)/v_p_prev)*100 ELSE 0 END,v_c_prev_cust,v_p_prev_cust,v_c_prev_cust-v_p_prev_cust,
    v_c_corr,v_p_corr,v_c_corr-v_p_corr,CASE WHEN v_p_corr>0 THEN ((v_c_corr-v_p_corr)/v_p_corr)*100 ELSE 0 END,v_c_corr_cust,v_p_corr_cust,v_c_corr_cust-v_p_corr_cust,
    v_c_iris,v_p_iris,v_c_iris-v_p_iris,CASE WHEN v_p_iris>0 THEN ((v_c_iris-v_p_iris)/v_p_iris)*100 ELSE 0 END,v_c_iris_cust,v_p_iris_cust,v_c_iris_cust-v_p_iris_cust;
END;
$function$;

GRANT EXECUTE ON FUNCTION public.get_billing_monitoring_summary(timestamp with time zone, timestamp with time zone, timestamp with time zone, timestamp with time zone) TO authenticated, service_role;

-- ----------------------------------------------------------------------------
-- 3) Laporan operasional
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_operational_report(p_period text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
declare
  v_uid uuid := auth.uid(); v_role text; v_biller_id text; v_ulp_id text;
  v_total bigint:=0; v_paid bigint:=0; v_unpaid bigint:=0;
  v_total_amount numeric:=0; v_paid_amount numeric:=0; v_unpaid_amount numeric:=0;
  v_collection numeric:=0; v_visit bigint:=0; v_pdil bigint:=0; v_pending_pdil bigint:=0;
  v_reconciled bigint:=0; v_orphan bigint:=0;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  if p_period is null or p_period !~ '^\d{6}$' then raise exception 'INVALID_PERIOD'; end if;
  select upper(coalesce(role::text,'')), biller_id, ulp_id into v_role, v_biller_id, v_ulp_id
  from public.profiles where id=v_uid and active=true limit 1;
  if v_role not in ('ADMIN','SUPERVISOR','MANAGER','BILLER') then raise exception 'FORBIDDEN'; end if;

  with scoped as (
    select b.* from public.billings b join public.customers c on c.id=b.customer_id
    where b.period=p_period
      and (
        (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
          v_ulp_id is null
          or b.ulp_id = v_ulp_id
          or (b.ulp_id is null and v_ulp_id = public.ulp_legacy_id())
        ))
        or (v_role='BILLER' and b.biller_id=v_biller_id and not public.is_shared_supervisor_rbm(b.rbm_code))
      )
  )
  select count(*), count(*) filter(where upper(coalesce(status,''))='PAID'),
         count(*) filter(where upper(coalesce(status,''))<>'PAID'), coalesce(sum(amount),0),
         coalesce(sum(amount) filter(where upper(coalesce(status,''))='PAID'),0),
         coalesce(sum(amount) filter(where upper(coalesce(status,''))<>'PAID'),0)
  into v_total,v_paid,v_unpaid,v_total_amount,v_paid_amount,v_unpaid_amount from scoped;
  if v_total_amount > 0 then v_collection := round(v_paid_amount/v_total_amount*100,2); end if;

  select count(*) into v_visit from public.field_visits fv
  where to_char(fv.visited_at,'YYYYMM')=p_period
    and (
      (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
        v_ulp_id is null
        or fv.ulp_id = v_ulp_id
        or (fv.ulp_id is null and v_ulp_id = public.ulp_legacy_id())
      ))
      or (v_role='BILLER' and fv.biller_id=v_biller_id)
    );

  select count(*) into v_pdil from public.pdil_records pr
  where to_char(pr.created_at,'YYYYMM')=p_period
    and (
      (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
        v_ulp_id is null
        or exists (
          select 1 from public.customers c
          where (c.ulp_id = v_ulp_id or (c.ulp_id is null and v_ulp_id = public.ulp_legacy_id()))
            and (c.id_pelanggan=pr.id_pelanggan or c.id::text=pr.id_pelanggan)
        )
      ))
      or (v_role='BILLER' and pr.submitted_by=v_uid)
    );

  select count(*) into v_pending_pdil from public.pdil_records pr
  where upper(coalesce(pr.status,'')) in ('SUBMITTED','PENDING','DIAJUKAN')
    and (
      (v_role in ('ADMIN','SUPERVISOR','MANAGER') and (
        v_ulp_id is null
        or exists (
          select 1 from public.customers c
          where (c.ulp_id = v_ulp_id or (c.ulp_id is null and v_ulp_id = public.ulp_legacy_id()))
            and (c.id_pelanggan=pr.id_pelanggan or c.id::text=pr.id_pelanggan)
        )
      ))
      or (v_role='BILLER' and pr.submitted_by=v_uid)
    );

  select count(*) into v_reconciled from public.billing_reconciliation_log br
  where br.period=p_period and upper(coalesce(br.status,''))='APPLIED'
    and (v_role in ('ADMIN','SUPERVISOR','MANAGER') or br.created_by=v_uid);
  select count(*) into v_orphan from public.billings b left join public.customers c on c.id=b.customer_id
  where b.period=p_period and c.id is null and (v_role in ('ADMIN','SUPERVISOR','MANAGER') or b.biller_id=v_biller_id);

  return jsonb_build_object('period',p_period,'role',v_role,'biller_id',coalesce(v_biller_id,''),
    'total_bills',v_total,'paid_bills',v_paid,'unpaid_bills',v_unpaid,'total_amount',v_total_amount,
    'paid_amount',v_paid_amount,'unpaid_amount',v_unpaid_amount,'collection_rate',v_collection,
    'visit_count',v_visit,'pdil_count',v_pdil,'pending_pdil_count',v_pending_pdil,
    'reconciled_rows',v_reconciled,'orphan_billing',v_orphan);
end;
$function$;

GRANT EXECUTE ON FUNCTION public.get_operational_report(text) TO authenticated, service_role;

-- ----------------------------------------------------------------------------
-- 4) Ringkasan operasi lapangan
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_field_operations_summary(
  p_biller_id text DEFAULT NULL::text,
  p_period text DEFAULT NULL::text
)
RETURNS json
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $function$
declare v_role text; v_biller text; v_ulp text; v_total int; v_assigned int; v_progress int; v_completed int; v_cancelled int;
begin
 select role::text,biller_id,ulp_id into v_role,v_biller,v_ulp from public.profiles where id=auth.uid() and active=true;
 if v_role is null then raise exception 'Unauthorized'; end if;
 if v_role='BILLER' then p_biller_id:=v_biller; end if;
 select count(*) filter(where t.assigned_to is not null),count(*) filter(where t.status='ASSIGNED'),count(*) filter(where t.status='IN_PROGRESS'),count(*) filter(where t.status='COMPLETED'),count(*) filter(where t.status='CANCELLED')
 into v_total,v_assigned,v_progress,v_completed,v_cancelled
 from public.field_tasks t
 left join public.profiles ap on ap.id=t.assigned_to
 left join public.customers c on c.id_pelanggan=t.id_pelanggan
 where (p_period is null or to_char(t.created_at,'YYYYMM')=p_period)
   and (
     (v_role='ADMIN' and (
       v_ulp is null
       or coalesce(ap.ulp_id,c.ulp_id,public.ulp_legacy_id()) = v_ulp
     ))
     or (v_role='SUPERVISOR' and coalesce(ap.ulp_id,c.ulp_id,public.ulp_legacy_id()) = v_ulp)
     or (v_role='BILLER' and ap.biller_id=v_biller)
   );
 return json_build_object('total',coalesce(v_total,0),'assigned',coalesce(v_assigned,0),'inProgress',coalesce(v_progress,0),'completed',coalesce(v_completed,0),'cancelled',coalesce(v_cancelled,0),'completionRate',case when coalesce(v_total,0)>0 then round(v_completed*100.0/v_total,2) else 0 end);
end;
$function$;

GRANT EXECUTE ON FUNCTION public.get_field_operations_summary(text, text) TO authenticated, service_role;

-- Verifikasi cepat: tren harian dan ringkasan monitoring per akun.
begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','18552ac2-27da-4cf0-9f4a-d75cb32cec18','role','authenticated')::text, true);
select 'SUMEDANG' who, count(*) days, sum(total_amount) total
from public.get_billing_daily_trend('2026-11-01','2026-11-22 23:59:59+07');
rollback;

begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','b9c2452b-ac1a-4ee2-875b-12e59c3699c0','role','authenticated')::text, true);
select 'TANJUNG' who, count(*) days, sum(total_amount) total
from public.get_billing_daily_trend('2026-11-01','2026-11-22 23:59:59+07');
rollback;
