-- ============================================================================
-- fix_dashboard_ulp_scope_20261122.sql
--
-- Membatasi RPC dashboard/operasional ADMIN dan SUPERVISOR ke ULP masing-masing.
-- Sebelumnya cabang ADMIN memakai `true` (semua ULP), sehingga Admin Sumedang
-- Kota melihat total seluruh 199.001 pelanggan dan data Tanjung Sari.
--
-- Aturan:
--   - ADMIN dengan ulp_id NULL  : super admin, tetap melihat semua ULP.
--   - ADMIN dengan ulp_id terisi: hanya ULP tersebut.
--   - SUPERVISOR                : hanya ULP tersebut.
--   - BILLER                    : hanya biller sendiri (tidak berubah).
--
-- Baris dengan ulp_id NULL tetap dipetakan ke Sumedang Kota lewat
-- `public.ulp_legacy_id()` agar konsisten dengan RLS `billings`/`customers`
-- yang sudah berlaku. Tanjung Sari tidak pernah menerima baris NULL tersebut.
--
-- Definisi lama dibackup ke `public.function_backup_20261122`.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

CREATE TABLE IF NOT EXISTS public.function_backup_20261122 (
  proname text NOT NULL,
  args text NOT NULL,
  def text NOT NULL,
  backed_up_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (proname, args)
);

INSERT INTO public.function_backup_20261122 (proname, args, def)
SELECT p.proname,
       pg_get_function_identity_arguments(p.oid),
       pg_get_functiondef(p.oid)
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public'
  AND p.proname IN (
    'get_operational_dashboard_stats',
    'get_billing_daily_trend',
    'get_billing_monitoring_summary',
    'get_operational_report',
    'get_field_operations_summary'
  )
ON CONFLICT (proname, args) DO NOTHING;

-- ----------------------------------------------------------------------------
-- 1) Dashboard KPI
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.get_operational_dashboard_stats()
RETURNS TABLE(
  total_customers bigint,
  paid_customers bigint,
  unpaid_customers bigint,
  total_amount numeric,
  paid_amount numeric,
  unpaid_amount numeric,
  collection_rate numeric,
  preventif_count bigint,
  preventif_amount numeric,
  preventif_paid numeric,
  korektif_count bigint,
  korektif_amount numeric,
  korektif_paid numeric,
  irisan_count bigint,
  irisan_amount numeric,
  irisan_paid numeric,
  visit_count bigint,
  pdil_count bigint,
  pending_pdil_count bigint
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
DECLARE
  v_role text;
  v_biller_id text;
  v_ulp_id text;
  v_period text := to_char(current_date,'YYYYMM');
BEGIN
  IF (select auth.uid()) IS NULL THEN
    RAISE EXCEPTION 'Authentication required';
  END IF;

  SELECT upper(p.role::text),
         coalesce(nullif(trim(p.biller_id),''), nullif(trim(p.username),'')),
         p.ulp_id
    INTO v_role, v_biller_id, v_ulp_id
  FROM public.profiles p
  WHERE p.id=(select auth.uid()) AND p.active=true
  LIMIT 1;

  IF v_role IS NULL THEN
    RAISE EXCEPTION 'Profile not found';
  END IF;

  IF v_role='ADMIN' THEN
    RETURN QUERY
    WITH bill AS (
      SELECT
        count(*) FILTER (WHERE b.status='PAID') AS paid_customers,
        count(*) FILTER (WHERE b.status='UNPAID') AS unpaid_customers,
        coalesce(sum(b.amount),0) AS total_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.status='PAID'),0) AS paid_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.status='UNPAID'),0) AS unpaid_amount,
        count(*) FILTER (WHERE b.category='PREVENTIF' AND b.status='UNPAID') AS preventif_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='PREVENTIF' AND b.status='UNPAID'),0) AS preventif_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='PREVENTIF' AND b.status='PAID'),0) AS preventif_paid,
        count(*) FILTER (WHERE b.category='KOREKTIF' AND b.status='UNPAID') AS korektif_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='KOREKTIF' AND b.status='UNPAID'),0) AS korektif_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='KOREKTIF' AND b.status='PAID'),0) AS korektif_paid,
        count(*) FILTER (WHERE b.category='IRISAN' AND b.status='UNPAID') AS irisan_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='IRISAN' AND b.status='UNPAID'),0) AS irisan_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='IRISAN' AND b.status='PAID'),0) AS irisan_paid
      FROM public.billings b
      WHERE b.period=v_period
        AND (
          v_ulp_id IS NULL
          OR b.ulp_id = v_ulp_id
          OR (b.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())
        )
    )
    SELECT
      (SELECT count(*) FROM public.customers c
        WHERE v_ulp_id IS NULL
           OR c.ulp_id = v_ulp_id
           OR (c.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())),
      bill.paid_customers,
      bill.unpaid_customers,
      bill.total_amount,
      bill.paid_amount,
      bill.unpaid_amount,
      CASE WHEN bill.total_amount>0 THEN round((bill.paid_amount/bill.total_amount*100)::numeric,2) ELSE 0 END,
      bill.preventif_count, bill.preventif_amount, bill.preventif_paid,
      bill.korektif_count, bill.korektif_amount, bill.korektif_paid,
      bill.irisan_count, bill.irisan_amount, bill.irisan_paid,
      (SELECT count(*) FROM public.field_visits fv
        WHERE v_ulp_id IS NULL
           OR fv.ulp_id = v_ulp_id
           OR (fv.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())),
      (SELECT count(*) FROM public.pdil_records pr
        WHERE v_ulp_id IS NULL
           OR EXISTS (
             SELECT 1 FROM public.customers c
             WHERE (c.ulp_id = v_ulp_id
                    OR (c.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id()))
               AND (c.id_pelanggan=pr.id_pelanggan OR c.id::text=pr.id_pelanggan)
           )),
      (SELECT count(*) FROM public.pdil_records pr
        WHERE pr.status='PENDING'
          AND (
            v_ulp_id IS NULL
            OR EXISTS (
              SELECT 1 FROM public.customers c
              WHERE (c.ulp_id = v_ulp_id
                     OR (c.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id()))
                AND (c.id_pelanggan=pr.id_pelanggan OR c.id::text=pr.id_pelanggan)
            )
          ))
    FROM bill;

  ELSIF v_role='SUPERVISOR' THEN
    RETURN QUERY
    WITH bill AS (
      SELECT
        count(*) FILTER (WHERE b.status='PAID') AS paid_customers,
        count(*) FILTER (WHERE b.status='UNPAID') AS unpaid_customers,
        coalesce(sum(b.amount),0) AS total_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.status='PAID'),0) AS paid_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.status='UNPAID'),0) AS unpaid_amount,
        count(*) FILTER (WHERE b.category='PREVENTIF' AND b.status='UNPAID') AS preventif_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='PREVENTIF' AND b.status='UNPAID'),0) AS preventif_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='PREVENTIF' AND b.status='PAID'),0) AS preventif_paid,
        count(*) FILTER (WHERE b.category='KOREKTIF' AND b.status='UNPAID') AS korektif_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='KOREKTIF' AND b.status='UNPAID'),0) AS korektif_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='KOREKTIF' AND b.status='PAID'),0) AS korektif_paid,
        count(*) FILTER (WHERE b.category='IRISAN' AND b.status='UNPAID') AS irisan_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='IRISAN' AND b.status='UNPAID'),0) AS irisan_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='IRISAN' AND b.status='PAID'),0) AS irisan_paid
      FROM public.billings b
      WHERE b.period=v_period
        AND (b.ulp_id = v_ulp_id
             OR (b.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id()))
    )
    SELECT
      (SELECT count(*) FROM public.customers c
        WHERE c.ulp_id = v_ulp_id
           OR (c.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())),
      bill.paid_customers,
      bill.unpaid_customers,
      bill.total_amount,
      bill.paid_amount,
      bill.unpaid_amount,
      CASE WHEN bill.total_amount>0 THEN round((bill.paid_amount/bill.total_amount*100)::numeric,2) ELSE 0 END,
      bill.preventif_count, bill.preventif_amount, bill.preventif_paid,
      bill.korektif_count, bill.korektif_amount, bill.korektif_paid,
      bill.irisan_count, bill.irisan_amount, bill.irisan_paid,
      (SELECT count(*) FROM public.field_visits fv
        WHERE fv.ulp_id = v_ulp_id
           OR (fv.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id())),
      (SELECT count(*) FROM public.pdil_records pr
        WHERE EXISTS (
          SELECT 1 FROM public.customers c
          WHERE (c.ulp_id = v_ulp_id
                 OR (c.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id()))
            AND (c.id_pelanggan=pr.id_pelanggan OR c.id::text=pr.id_pelanggan)
        )),
      (SELECT count(*) FROM public.pdil_records pr
        WHERE pr.status='PENDING'
          AND EXISTS (
            SELECT 1 FROM public.customers c
            WHERE (c.ulp_id = v_ulp_id
                   OR (c.ulp_id IS NULL AND v_ulp_id = public.ulp_legacy_id()))
              AND (c.id_pelanggan=pr.id_pelanggan OR c.id::text=pr.id_pelanggan)
          ))
    FROM bill;

  ELSE
    RETURN QUERY
    WITH bill AS (
      SELECT
        count(*) FILTER (WHERE b.status='PAID') AS paid_customers,
        count(*) FILTER (WHERE b.status='UNPAID') AS unpaid_customers,
        coalesce(sum(b.amount),0) AS total_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.status='PAID'),0) AS paid_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.status='UNPAID'),0) AS unpaid_amount,
        count(*) FILTER (WHERE b.category='PREVENTIF' AND b.status='UNPAID') AS preventif_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='PREVENTIF' AND b.status='UNPAID'),0) AS preventif_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='PREVENTIF' AND b.status='PAID'),0) AS preventif_paid,
        count(*) FILTER (WHERE b.category='KOREKTIF' AND b.status='UNPAID') AS korektif_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='KOREKTIF' AND b.status='UNPAID'),0) AS korektif_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='KOREKTIF' AND b.status='PAID'),0) AS korektif_paid,
        count(*) FILTER (WHERE b.category='IRISAN' AND b.status='UNPAID') AS irisan_count,
        coalesce(sum(b.amount) FILTER (WHERE b.category='IRISAN' AND b.status='UNPAID'),0) AS irisan_amount,
        coalesce(sum(b.amount) FILTER (WHERE b.category='IRISAN' AND b.status='PAID'),0) AS irisan_paid
      FROM public.billings b
      JOIN public.customers c ON c.id=b.customer_id
      WHERE b.period=v_period
        AND lower(trim(b.biller_id))=lower(trim(v_biller_id))
        AND lower(trim(c.biller_id))=lower(trim(v_biller_id))
        AND NOT public.is_shared_supervisor_rbm(c.rbm_code)
    )
    SELECT
      (SELECT count(*)
       FROM public.customers c
       WHERE lower(trim(c.biller_id))=lower(trim(v_biller_id))
         AND NOT public.is_shared_supervisor_rbm(c.rbm_code)),
      bill.paid_customers,
      bill.unpaid_customers,
      bill.total_amount,
      bill.paid_amount,
      bill.unpaid_amount,
      CASE WHEN bill.total_amount>0 THEN round((bill.paid_amount/bill.total_amount*100)::numeric,2) ELSE 0 END,
      bill.preventif_count, bill.preventif_amount, bill.preventif_paid,
      bill.korektif_count, bill.korektif_amount, bill.korektif_paid,
      bill.irisan_count, bill.irisan_amount, bill.irisan_paid,
      (SELECT count(*) FROM public.field_visits fv WHERE lower(trim(fv.biller_id))=lower(trim(v_biller_id))),
      (
        SELECT count(*)
        FROM public.pdil_records pr
        WHERE EXISTS (
          SELECT 1
          FROM public.customers c
          WHERE lower(trim(c.biller_id))=lower(trim(v_biller_id))
            AND NOT public.is_shared_supervisor_rbm(c.rbm_code)
            AND (c.id_pelanggan=pr.id_pelanggan OR c.id::text=pr.id_pelanggan)
        )
      ),
      (
        SELECT count(*)
        FROM public.pdil_records pr
        WHERE pr.status='PENDING'
          AND EXISTS (
            SELECT 1
            FROM public.customers c
            WHERE lower(trim(c.biller_id))=lower(trim(v_biller_id))
              AND NOT public.is_shared_supervisor_rbm(c.rbm_code)
              AND (c.id_pelanggan=pr.id_pelanggan OR c.id::text=pr.id_pelanggan)
          )
      )
    FROM bill;
  END IF;
END;
$function$;

GRANT EXECUTE ON FUNCTION public.get_operational_dashboard_stats() TO authenticated, service_role;

-- Verifikasi cepat: total pelanggan per akun setelah perbaikan.
begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','18552ac2-27da-4cf0-9f4a-d75cb32cec18','role','authenticated')::text, true);
select 'SUMEDANG_ADMIN' who, total_customers, total_amount, paid_amount, unpaid_amount
from public.get_operational_dashboard_stats();
rollback;

begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','b9c2452b-ac1a-4ee2-875b-12e59c3699c0','role','authenticated')::text, true);
select 'TANJUNG_ADMIN' who, total_customers, total_amount, paid_amount, unpaid_amount
from public.get_operational_dashboard_stats();
rollback;

begin;
set local role authenticated;
select set_config('request.jwt.claims',
  json_build_object('sub','0a873d03-4e04-4b22-bf2a-94cf15b7f3d8','role','authenticated')::text, true);
select 'SUPER_ADMIN' who, total_customers, total_amount, paid_amount, unpaid_amount
from public.get_operational_dashboard_stats();
rollback;
