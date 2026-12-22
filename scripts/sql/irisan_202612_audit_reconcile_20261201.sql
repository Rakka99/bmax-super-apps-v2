BEGIN;

UPDATE public.pitu_inquiry_audit a
SET validation_status = 'VALID',
    provider_reason = 'SUCCESS_WITH_BILL',
    metadata = coalesce(a.metadata, '{}'::jsonb) || jsonb_build_object(
      'previous_validation_status', a.validation_status,
      'previous_provider_reason', a.provider_reason,
      'classification', 'IRISAN_MURNI',
      'backfill', 'IRISAN_202612'
    )
FROM private.billings_irisan_202612_backfill_targets t
WHERE a.idpel = t.id_pelanggan
  AND a.period = '202612'
  AND a.provider_reason = 'PROVIDER_CONSOLIDATED_PERIOD'
  AND a.validation_status = 'REJECTED';

SELECT validation_status, provider_reason, count(*) AS rows
FROM public.pitu_inquiry_audit
WHERE period = '202612'
  AND metadata->>'backfill' = 'IRISAN_202612'
GROUP BY 1, 2;

COMMIT;
