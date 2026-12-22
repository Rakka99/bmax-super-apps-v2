-- ============================================================================
-- restore_provider_paid_notifications_20261121.sql
--
-- Koreksi atas cleanup yang terlalu luas: 9.616 notifikasi BILLING_PAID yang
-- dihapus pukul 12:54 UTC ternyata semuanya berasal dari penutupan normal
-- worker karena provider menyatakan PAID / PAID_NO_AMOUNT untuk 202611
-- (bukan penutupan administratif overlap/rekonsiliasi manual).
--
-- Notifikasi "Tagihan Lunas" untuk baris tersebut faktual dan harus
-- dikembalikan. Notifikasi penutupan administratif (overlap, zero-amount
-- manual, carry provider-paid) tetap dihapus.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_paid_notification_restore_20261121 (
  notification_id uuid PRIMARY KEY,
  old_notification_id uuid,
  user_id uuid,
  billing_id uuid,
  id_pelanggan text,
  period text,
  original_created_at timestamptz,
  restored_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.billing_paid_notification_restore_20261121
  ADD COLUMN IF NOT EXISTS old_notification_id uuid;

WITH candidates AS (
  SELECT x.notification_id, x.user_id, x.billing_id, x.id_pelanggan,
         x.period, x.notification_created_at,
         c.nama
  FROM public.billing_paid_notification_cleanup_20261121 x
  JOIN public.billings b ON b.id = x.billing_id
  JOIN public.customers c ON c.id = b.customer_id
  WHERE b.status = 'PAID'
    AND b.period = '202611'
    AND NOT EXISTS (
      SELECT 1 FROM public.user_notifications un
      WHERE un.user_id = x.user_id
        AND un.type = 'BILLING_PAID'
        AND un.entity_type = 'BILLING'
        AND un.entity_id = x.billing_id
    )
    AND NOT EXISTS (
      SELECT 1 FROM public.billing_consolidated_overlap_backup_20261121 o
      WHERE o.prior_billing_id = x.billing_id
    )
    AND NOT EXISTS (
      SELECT 1 FROM public.billing_provider_paid_reconciliation_20261121 r
      WHERE r.billing_id = x.billing_id
    )
),
inserted AS (
  INSERT INTO public.user_notifications (
    user_id, type, title, message, entity_type, entity_id, created_at
  )
  SELECT user_id,
         'BILLING_PAID',
         'Tagihan Lunas',
         'Tagihan periode ' || period || ' untuk IDPEL ' || id_pelanggan ||
           ' (' || COALESCE(nama, '-') || ') telah LUNAS.',
         'BILLING',
         billing_id,
         notification_created_at
  FROM candidates
  RETURNING id, user_id, entity_id, created_at
)
INSERT INTO public.billing_paid_notification_restore_20261121 (
  notification_id, old_notification_id, user_id, billing_id, id_pelanggan, period, original_created_at
)
SELECT i.id, x.notification_id, i.user_id, i.entity_id, x.id_pelanggan, x.period, i.created_at
FROM inserted i
JOIN public.billing_paid_notification_cleanup_20261121 x
  ON x.billing_id = i.entity_id AND x.user_id = i.user_id;

UPDATE public.billing_paid_notification_cleanup_20261121 x
SET restored_at = now()
WHERE EXISTS (
  SELECT 1
  FROM public.billing_paid_notification_restore_20261121 r
  WHERE r.billing_id = x.billing_id
    AND r.user_id = x.user_id
);

DO $$
DECLARE
  v_restored bigint;
  v_expected bigint;
BEGIN
  SELECT count(*) INTO v_restored
  FROM public.billing_paid_notification_restore_20261121;

  SELECT count(*) INTO v_expected
  FROM public.billing_paid_notification_cleanup_20261121 x
  JOIN public.billings b ON b.id = x.billing_id
  WHERE b.status = 'PAID'
    AND b.period = '202611'
    AND NOT EXISTS (
      SELECT 1 FROM public.billing_consolidated_overlap_backup_20261121 o
      WHERE o.prior_billing_id = x.billing_id
    )
    AND NOT EXISTS (
      SELECT 1 FROM public.billing_provider_paid_reconciliation_20261121 r
      WHERE r.billing_id = x.billing_id
    );

  IF v_restored <> v_expected THEN
    RAISE EXCEPTION 'Restore tidak lengkap: % dari %', v_restored, v_expected;
  END IF;

  RAISE NOTICE 'OK: % notifikasi provider-paid dipulihkan', v_restored;
END $$;

SELECT count(*) AS restored_notifications,
       count(distinct billing_id) AS restored_billings,
       min(original_created_at)::timestamp(0) AS first_original,
       max(original_created_at)::timestamp(0) AS last_original
FROM public.billing_paid_notification_restore_20261121;

COMMIT;
