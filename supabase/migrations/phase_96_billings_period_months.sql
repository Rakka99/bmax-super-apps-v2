-- phase_96: jumlah bulan yang dicakup satu billing IRISAN.
-- Dipakai aplikasi untuk menampilkan BL/TH dengan benar:
--   2 bulan -> NOV26/DES26
--   3 bulan -> OKT26/NOV26/DES26
-- Non-IRISAN = 1 bulan.
BEGIN;

ALTER TABLE public.billings
  ADD COLUMN IF NOT EXISTS period_months smallint NOT NULL DEFAULT 1;

ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_period_months_check;
ALTER TABLE public.billings
  ADD CONSTRAINT billings_period_months_check
  CHECK (period_months BETWEEN 1 AND 4) NOT VALID;
ALTER TABLE public.billings
  VALIDATE CONSTRAINT billings_period_months_check;

CREATE TEMP TABLE tmp_billing_period_months ON COMMIT DROP AS
SELECT b.id AS billing_id,
       CASE
         WHEN b.category <> 'IRISAN' THEN 1
         WHEN a.provider_period_raw ~* '4[[:space:]]*bulan' THEN 4
         WHEN a.provider_period_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}$' THEN 4
         WHEN a.provider_period_raw ~* '3[[:space:]]*bulan' THEN 3
         WHEN a.provider_period_raw ~ '^[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2},[A-Z]{3}[0-9]{2}$' THEN 3
         ELSE 2
       END AS months
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN LATERAL (
  SELECT provider_period_raw
  FROM public.pitu_inquiry_audit
  WHERE idpel = c.id_pelanggan AND period = b.period
  ORDER BY last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true;

UPDATE public.billings b
SET period_months = t.months
FROM tmp_billing_period_months t
WHERE b.id = t.billing_id
  AND b.period_months IS DISTINCT FROM t.months;

SELECT category, period_months, count(*) AS rows
FROM public.billings
GROUP BY 1, 2
ORDER BY 1, 2;

COMMIT;
