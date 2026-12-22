-- ============================================================================
-- PHASE 59 — SELARASKAN GET_OPERATIONAL_REPORT KE KONTRAK NOMINAL FINAL
-- ============================================================================
-- KONTRAK FINAL (periode 202609 dan seterusnya, selaras PLN Mobile):
--   RPTAG          = billings.amount              (hasil inquiry PituCode utuh)
--   ADMIN PLN      = flat 5.000 (bukan billings.admin_bank — itu data internal inquiry)
--   TOTAL CUSTOMER = amount + 5.000 + penalty     (= kolom generated total_amount)
--   BILLER TOTAL   = amount + penalty             (= biller_total_amount; tanpa admin)
--
-- HANYA CREATE OR REPLACE FUNCTION (signature asli dipertahankan: p_period text,
-- RETURNS jsonb) — tanpa CREATE/ALTER/DROP TABLE, tanpa perubahan RLS/cron/RBM.
-- ============================================================================

CREATE OR REPLACE FUNCTION public.get_operational_report(p_period text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid uuid:=auth.uid(); v_role text; v_biller_id text;
  v_total bigint:=0; v_paid bigint:=0; v_unpaid bigint:=0;
  v_rptag_total numeric:=0; v_rptag_unpaid numeric:=0;
  v_total_amount numeric:=0; v_total_amount_unpaid numeric:=0;
  v_paid_amount numeric:=0; v_unpaid_amount numeric:=0;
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
  SELECT count(*),
         count(*) filter(where upper(coalesce(status,''))='PAID'),
         count(*) filter(where upper(coalesce(status,''))<>'PAID'),
         coalesce(sum(amount),0),
         coalesce(sum(amount) filter(where upper(coalesce(status,''))='UNPAID'),0),
         coalesce(sum(total_amount),0),
         coalesce(sum(total_amount) filter(where upper(coalesce(status,''))='PAID'),0),
         coalesce(sum(total_amount) filter(where upper(coalesce(status,''))='UNPAID'),0)
  INTO v_total,v_paid,v_unpaid,v_rptag_total,v_rptag_unpaid,
       v_total_amount,v_paid_amount,v_unpaid_amount FROM scoped;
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
    'total_bills',v_total,'paid_bills',v_paid,'unpaid_bills',v_unpaid,
    -- Kontrak final: RPTAG dari kolom amount (basis saldo), total customer dari total_amount.
    'rptag_total',v_rptag_total,'rptag_unpaid',v_rptag_unpaid,
    'total_tagihan_unpaid',v_total_amount_unpaid,
    'total_amount',v_total_amount,
    'paid_amount',v_paid_amount,'unpaid_amount',v_unpaid_amount,'collection_rate',v_collection,
    'visit_count',v_visit,'pdil_count',v_pdil,'pending_pdil_count',v_pending_pdil,
    'reconciled_rows',v_reconciled,'orphan_billing',v_orphan);
END;
$$;

REVOKE ALL ON FUNCTION public.get_operational_report(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_operational_report(text) TO authenticated;
