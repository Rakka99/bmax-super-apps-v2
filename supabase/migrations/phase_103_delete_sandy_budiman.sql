BEGIN;

CREATE TABLE IF NOT EXISTS private.customer_delete_backup_20261202 (
  customer_id uuid PRIMARY KEY,
  idpel text,
  customer jsonb NOT NULL,
  billings jsonb NOT NULL,
  captured_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO private.customer_delete_backup_20261202 (customer_id, idpel, customer, billings)
SELECT c.id,
       c.id_pelanggan,
       to_jsonb(c),
       coalesce(jsonb_agg(to_jsonb(b)) FILTER (WHERE b.id IS NOT NULL), '[]'::jsonb)
FROM public.customers c
LEFT JOIN public.billings b ON b.customer_id = c.id
WHERE c.id_pelanggan = '535110562246'
GROUP BY c.id
ON CONFLICT (customer_id) DO NOTHING;

DELETE FROM public.billings
WHERE customer_id = (SELECT id FROM public.customers WHERE id_pelanggan = '535110562246');

DELETE FROM public.customers
WHERE id_pelanggan = '535110562246';

SELECT
  (SELECT count(*) FROM public.customers WHERE id_pelanggan = '535110562246') AS customer_left,
  (SELECT count(*) FROM public.billings b JOIN public.customers c ON c.id=b.customer_id WHERE c.id_pelanggan='535110562246') AS billing_left,
  (SELECT count(*) FROM public.pitu_sync_retry_queue r JOIN public.customers c ON c.id=r.customer_id WHERE c.id_pelanggan='535110562246') AS retry_left,
  (SELECT count(*) FROM public.pitu_inquiry_audit WHERE idpel='535110562246') AS audits_kept;

COMMIT;
