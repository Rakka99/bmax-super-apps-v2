-- Phase 21: Final Production Verification & Release Hardening
-- Applied live on project pcvzfthpbytrydsvrhtg.
-- This migration documents the canonical production definitions used for verification.

CREATE OR REPLACE FUNCTION public.apply_billing_reconciliation(p_period text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_role text;
  v_candidates bigint := 0;
  v_relinked bigint := 0;
  v_skipped bigint := 0;
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
  SELECT upper(coalesce(role::text,'')) INTO v_role
  FROM public.profiles WHERE id=v_uid AND active=true LIMIT 1;
  IF v_role NOT IN ('ADMIN','SUPERVISOR') THEN RAISE EXCEPTION 'FORBIDDEN'; END IF;
  IF p_period IS NULL OR p_period !~ '^\d{6}$' THEN RAISE EXCEPTION 'INVALID_PERIOD'; END IF;

  WITH candidate_rows AS (
    SELECT b.id AS billing_id, b.customer_id AS old_customer_id,
           b.biller_id AS old_biller_id, c.id AS new_customer_id,
           c.biller_id AS new_biller_id,
           split_part(coalesce(b.external_reference,''),'-',1) AS idpel
    FROM public.billings b
    JOIN public.customers c ON c.id_pelanggan=split_part(coalesce(b.external_reference,''),'-',1)
    LEFT JOIN public.customers current_c ON current_c.id=b.customer_id
    WHERE b.period=p_period AND (b.customer_id IS NULL OR current_c.id IS NULL)
  ), updated AS (
    UPDATE public.billings b
       SET customer_id=u.new_customer_id, biller_id=u.new_biller_id, updated_at=now()
      FROM candidate_rows u WHERE b.id=u.billing_id
    RETURNING b.id, u.old_customer_id, u.new_customer_id, u.old_biller_id, u.new_biller_id, u.idpel
  ), logged AS (
    INSERT INTO public.billing_reconciliation_log
      (billing_id,period,source,external_reference,old_customer_id,new_customer_id,
       match_key,match_type,action,status,created_by,created_at,notes)
    SELECT u.id,p_period,'MANUAL_AUTHENTICATED',b.external_reference,u.old_customer_id,u.new_customer_id,
           u.idpel,'EXACT_IDPEL','RELINK','APPLIED',v_uid,now(),'Phase 21 authenticated reconciliation'
    FROM updated u JOIN public.billings b ON b.id=u.id
    RETURNING billing_id
  )
  SELECT (SELECT count(*) FROM candidate_rows),(SELECT count(*) FROM logged)
  INTO v_candidates,v_relinked;

  SELECT count(*) INTO v_skipped
  FROM public.billings b LEFT JOIN public.customers c ON c.id=b.customer_id
  WHERE b.period=p_period AND c.id IS NULL;

  RETURN jsonb_build_object('success',true,'period',p_period,'candidates',v_candidates,
    'relinked',v_relinked,'skipped',v_skipped);
END;
$$;

CREATE OR REPLACE FUNCTION public.get_operational_report(p_period text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid uuid:=auth.uid(); v_role text; v_biller_id text;
  v_total bigint:=0; v_paid bigint:=0; v_unpaid bigint:=0;
  v_total_amount numeric:=0; v_paid_amount numeric:=0; v_unpaid_amount numeric:=0;
  v_collection numeric:=0; v_visit bigint:=0; v_pdil bigint:=0;
  v_pending_pdil bigint:=0; v_reconciled bigint:=0; v_orphan bigint:=0;
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
  IF p_period IS NULL OR p_period !~ '^\d{6}$' THEN RAISE EXCEPTION 'INVALID_PERIOD'; END IF;
  SELECT upper(coalesce(role::text,'')),biller_id INTO v_role,v_biller_id
  FROM public.profiles WHERE id=v_uid AND active=true LIMIT 1;
  IF v_role NOT IN ('ADMIN','SUPERVISOR','MANAGER','BILLER') THEN RAISE EXCEPTION 'FORBIDDEN'; END IF;

  WITH scoped AS (
    SELECT b.* FROM public.billings b JOIN public.customers c ON c.id=b.customer_id
    WHERE b.period=p_period AND (v_role IN ('ADMIN','SUPERVISOR','MANAGER') OR b.biller_id=v_biller_id)
  )
  SELECT count(*),count(*) filter(where upper(coalesce(status,''))='PAID'),
         count(*) filter(where upper(coalesce(status,''))<>'PAID'),coalesce(sum(total_amount),0),
         coalesce(sum(total_amount) filter(where upper(coalesce(status,''))='PAID'),0),
         coalesce(sum(total_amount) filter(where upper(coalesce(status,''))<>'PAID'),0)
  INTO v_total,v_paid,v_unpaid,v_total_amount,v_paid_amount,v_unpaid_amount FROM scoped;
  IF v_total_amount>0 THEN v_collection:=round(v_paid_amount/v_total_amount*100,2); END IF;

  SELECT count(*) INTO v_visit FROM public.field_visits fv
  WHERE to_char(fv.visited_at,'YYYYMM')=p_period AND (v_role IN ('ADMIN','SUPERVISOR','MANAGER') OR fv.biller_id=v_biller_id);
  SELECT count(*) INTO v_pdil FROM public.pdil_records pr
  WHERE to_char(pr.created_at,'YYYYMM')=p_period AND (v_role IN ('ADMIN','SUPERVISOR','MANAGER') OR pr.submitted_by=v_uid);
  SELECT count(*) INTO v_pending_pdil FROM public.pdil_records pr
  WHERE upper(coalesce(pr.status,'')) IN ('SUBMITTED','PENDING','DIAJUKAN')
    AND (v_role IN ('ADMIN','SUPERVISOR','MANAGER') OR pr.submitted_by=v_uid);
  SELECT count(*) INTO v_reconciled FROM public.billing_reconciliation_log br
  WHERE br.period=p_period AND upper(coalesce(br.status,''))='APPLIED'
    AND (v_role IN ('ADMIN','SUPERVISOR','MANAGER') OR br.created_by=v_uid);
  SELECT count(*) INTO v_orphan FROM public.billings b LEFT JOIN public.customers c ON c.id=b.customer_id
  WHERE b.period=p_period AND c.id IS NULL AND (v_role IN ('ADMIN','SUPERVISOR','MANAGER') OR b.biller_id=v_biller_id);

  RETURN jsonb_build_object('period',p_period,'role',v_role,'biller_id',coalesce(v_biller_id,''),
    'total_bills',v_total,'paid_bills',v_paid,'unpaid_bills',v_unpaid,'total_amount',v_total_amount,
    'paid_amount',v_paid_amount,'unpaid_amount',v_unpaid_amount,'collection_rate',v_collection,
    'visit_count',v_visit,'pdil_count',v_pdil,'pending_pdil_count',v_pending_pdil,
    'reconciled_rows',v_reconciled,'orphan_billing',v_orphan);
END;
$$;

CREATE OR REPLACE FUNCTION public.run_operational_integrity_check()
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,pg_temp AS $$
DECLARE
  v_uid uuid:=auth.uid(); v_role text; v_orphan_billing bigint; v_duplicate_customer bigint;
  v_bad_payment bigint; v_unassigned_task bigint;
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
  SELECT upper(coalesce(role::text,'')) INTO v_role FROM public.profiles WHERE id=v_uid AND active=true LIMIT 1;
  IF v_role NOT IN ('ADMIN','SUPERVISOR') THEN RAISE EXCEPTION 'FORBIDDEN'; END IF;
  SELECT count(*) INTO v_orphan_billing FROM public.billings b LEFT JOIN public.customers c ON c.id=b.customer_id WHERE c.id IS NULL;
  SELECT count(*) INTO v_duplicate_customer FROM (SELECT id_pelanggan FROM public.customers GROUP BY id_pelanggan HAVING count(*)>1)x;
  SELECT count(*) INTO v_bad_payment FROM public.payments p LEFT JOIN public.billings b ON b.id=p.billing_id WHERE b.id IS NULL;
  SELECT count(*) INTO v_unassigned_task FROM public.field_tasks WHERE status IN ('ASSIGNED','IN_PROGRESS') AND assigned_to IS NULL;
  RETURN jsonb_build_object('checked_at',now(),'orphan_billing',v_orphan_billing,
    'duplicate_customer',v_duplicate_customer,'orphan_payment',v_bad_payment,
    'unassigned_active_task',v_unassigned_task,
    'healthy',v_orphan_billing=0 AND v_duplicate_customer=0 AND v_bad_payment=0 AND v_unassigned_task=0);
END; $$;

REVOKE ALL ON FUNCTION public.apply_billing_reconciliation(text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.apply_billing_reconciliation(text) TO authenticated;
REVOKE ALL ON FUNCTION public.get_operational_report(text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.get_operational_report(text) TO authenticated;
REVOKE ALL ON FUNCTION public.run_operational_integrity_check() FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.run_operational_integrity_check() TO authenticated;
