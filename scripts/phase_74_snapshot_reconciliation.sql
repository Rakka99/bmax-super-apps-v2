-- =============================================================================
-- PHASE 74 — SNAPSHOT RECONCILIATION (READ-ONLY)
-- =============================================================================
-- Jalankan SEBELUM migration phase_74. File ini tidak menulis tabel permanen.
-- Snapshot acuan: 2026-11-15 08:48:24 UTC.
-- Cron job 14 (pln-status-engine-every-1m) masih aktif; split IRISAN/non-IRISAN
-- berubah setiap menit dan sengaja ditampilkan sebagai INFO, bukan PASS/FAIL.
-- Hentikan cron tersebut sebelum memakai snapshot ini untuk migration.
-- Sumber kebenaran carry efektif:
--   * billing periode 202611 berstatus UNPAID;
--   * audit periode 202611 terbaru bertipe satu bulan;
--   * raw periode tepat = NOV26 (periode target), bukan sekadar satu bulan;
--   * billing periode 202610 tepat sebelumnya berstatus UNPAID.
--
-- Baris audit satu bulan yang raw-nya bukan NOV26 tetap dihitung sebagai
-- "excluded" dan tidak boleh masuk IRISAN_CARRY.
-- =============================================================================

BEGIN TRANSACTION READ ONLY;

WITH one_month AS (
  SELECT
    b.id,
    b.category,
    b.penalty,
    upper(trim(a.provider_period_raw)) AS raw
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN LATERAL (
    SELECT provider_period_raw
    FROM public.pitu_inquiry_audit
    WHERE idpel = c.id_pelanggan AND period = b.period
    ORDER BY last_queried_at DESC NULLS LAST
    LIMIT 1
  ) a ON true
  JOIN public.billings p
    ON p.customer_id = b.customer_id AND p.period = '202610'
  WHERE b.period = '202611'
    AND b.status = 'UNPAID'
    AND upper(trim(a.provider_period_raw)) ~ '^[A-Z]{3}[0-9]{2}$'
    AND p.status = 'UNPAID'
), carry AS (
  SELECT * FROM one_month WHERE raw = 'NOV26'
), murni AS (
  SELECT b.id
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN LATERAL (
    SELECT provider_period_raw
    FROM public.pitu_inquiry_audit
    WHERE idpel = c.id_pelanggan AND period = b.period
    ORDER BY last_queried_at DESC NULLS LAST
    LIMIT 1
  ) a ON true
  WHERE b.period = '202611'
    AND b.status = 'UNPAID'
    AND b.category = 'IRISAN'
    AND (upper(a.provider_period_raw) LIKE '%,%'
         OR upper(a.provider_period_raw) ~ '\\( *[23] *BULAN *\\)'
         OR upper(a.provider_period_raw) ~ '(^|[^0-9])[23][[:space:]]*BULAN'
         OR upper(a.provider_period_raw) LIKE '%SAMPAI%')
    AND upper(trim(a.provider_period_raw)) ~ '(^|,)[[:space:]]*NOV26[[:space:]]*$'
), irisan AS (
  SELECT id FROM public.billings
  WHERE period = '202611' AND status = 'UNPAID' AND category = 'IRISAN'
), metrics AS (
  SELECT 'audit_one_month_prev_unpaid' AS metric, count(*)::bigint AS actual, 1057::bigint AS expected FROM one_month
  UNION ALL
  SELECT 'carry_effective_target', count(*)::bigint, 1056::bigint FROM carry
  UNION ALL
  SELECT 'carry_old_irisan', count(*)::bigint, NULL::bigint FROM carry WHERE category = 'IRISAN'
  UNION ALL
  SELECT 'carry_non_irisan', count(*)::bigint, NULL::bigint FROM carry WHERE category <> 'IRISAN'
  UNION ALL
  SELECT 'carry_old_penalty', coalesce(sum(penalty), 0)::bigint, NULL::bigint FROM carry WHERE category = 'IRISAN'
  UNION ALL
  SELECT 'audit_excluded_non_target', count(*)::bigint, 1::bigint FROM one_month WHERE raw <> 'NOV26'
  UNION ALL
  SELECT 'irisan_murni_target', count(*)::bigint, NULL::bigint FROM murni
  UNION ALL
  SELECT 'irisan_review_legacy', (count(*) - (SELECT count(*) FROM murni) - (SELECT count(*) FROM carry WHERE category = 'IRISAN'))::bigint, NULL::bigint FROM irisan
)
SELECT metric, actual, expected,
       CASE WHEN expected IS NULL THEN 'INFO'
            WHEN actual = expected THEN 'PASS'
            ELSE 'FAIL' END AS status
FROM metrics
ORDER BY metric;

-- Detail satu-satunya baris audit yang bukan carry target.
WITH one_month AS (
  SELECT
    b.id,
    c.id_pelanggan,
    c.nama,
    b.period,
    b.status,
    b.category,
    b.penalty,
    a.provider_period_raw,
    p.status AS prev_status
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN LATERAL (
    SELECT provider_period_raw
    FROM public.pitu_inquiry_audit
    WHERE idpel = c.id_pelanggan AND period = b.period
    ORDER BY last_queried_at DESC NULLS LAST
    LIMIT 1
  ) a ON true
  JOIN public.billings p
    ON p.customer_id = b.customer_id AND p.period = '202610'
  WHERE b.period = '202611'
    AND b.status = 'UNPAID'
    AND upper(trim(a.provider_period_raw)) ~ '^[A-Z]{3}[0-9]{2}$'
    AND p.status = 'UNPAID'
    AND upper(trim(a.provider_period_raw)) <> 'NOV26'
)
SELECT id, id_pelanggan, nama, period, status, category, penalty,
       provider_period_raw, prev_status
FROM one_month
ORDER BY id;

-- Status scheduler: harus active=false sebelum migration dijalankan.
SELECT jobid, jobname, schedule, active
FROM cron.job
WHERE jobname = 'pln-status-engine-every-1m';

ROLLBACK;
