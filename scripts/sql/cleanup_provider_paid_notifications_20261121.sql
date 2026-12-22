-- ============================================================================
-- cleanup_provider_paid_notifications_20261121.sql
--
-- !!! SUDAH DIEKSEKUSI 2026-11-21 12:54 UTC — JANGAN DIJALANKAN ULANG !!!
-- Skrip ini menghapus SEMUA notifikasi BILLING_PAID provider-paid tanpa
-- payment lokal, termasuk 9.616 notifikasi penutupan normal worker yang
-- faktual. Notifikasi tersebut sudah dipulihkan lewat
-- restore_provider_paid_notifications_20261121.sql. Jika dijalankan ulang,
-- skrip ini akan menghapus lagi 9.616 notifikasi tersebut karena DELETE-nya
-- memakai seluruh isi tabel backup. Gunakan hanya untuk penutupan
-- administratif (overlap / rekonsiliasi manual) dengan filter yang tepat.
--
-- Worker menutup banyak billing karena provider menyatakan PAID/PAID_NO_AMOUNT.
-- Trigger create_billing_paid_notification membuat notifikasi "Tagihan Lunas"
-- untuk setiap perubahan status ke PAID, termasuk rekonsiliasi provider yang
-- tidak punya payment lokal. Notifikasi ini menyesatkan dan menumpuk.
--
-- Skrip ini membackup lalu menghapus notifikasi BILLING_PAID hari ini untuk
-- billing PAID tanpa payment lokal yang audit provider-nya PAID/PAID_NO_AMOUNT.
-- ============================================================================

\pset pager off
\set ON_ERROR_STOP on

-- Guard: skrip ini sudah superseded. Untuk menjalankan ulang secara sengaja,
-- set bmax.allow_broad_paid_notification_cleanup='on' di sesi psql.
DO $$
BEGIN
  IF current_setting('bmax.allow_broad_paid_notification_cleanup', true)
     IS DISTINCT FROM 'on' THEN
    RAISE EXCEPTION
      'Skrip cleanup lama sudah superseded dan tidak boleh dijalankan ulang tanpa flag eksplisit';
  END IF;
END $$;

BEGIN;

CREATE TABLE IF NOT EXISTS public.billing_paid_notification_cleanup_20261121 (
  notification_id uuid PRIMARY KEY,
  user_id uuid,
  billing_id uuid,
  customer_id uuid,
  id_pelanggan text,
  period text,
  amount numeric,
  penalty numeric,
  validation_status text,
  notification_created_at timestamptz,
  reason text NOT NULL,
  captured_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.billing_paid_notification_cleanup_20261121
  ADD COLUMN IF NOT EXISTS restored_at timestamptz;

INSERT INTO public.billing_paid_notification_cleanup_20261121 (
  notification_id, user_id, billing_id, customer_id, id_pelanggan,
  period, amount, penalty, validation_status, notification_created_at, reason
)
SELECT un.id, un.user_id, b.id, b.customer_id, c.id_pelanggan,
       b.period, b.amount, b.penalty, a.validation_status, un.created_at,
       'PROVIDER_PAID_RECONCILIATION_NO_LOCAL_PAYMENT'
FROM public.user_notifications un
JOIN public.billings b ON b.id = un.entity_id
JOIN public.customers c ON c.id = b.customer_id
JOIN LATERAL (
  SELECT x.validation_status
  FROM public.pitu_inquiry_audit x
  WHERE x.idpel = c.id_pelanggan
    AND x.period = b.period
    AND x.validation_status IN ('PAID','PAID_NO_AMOUNT')
  ORDER BY x.last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true
WHERE un.type = 'BILLING_PAID'
  AND un.entity_type = 'BILLING'
  AND un.created_at >= '2026-11-21 00:00:00+00'
  AND b.status = 'PAID'
  AND NOT EXISTS (
    SELECT 1 FROM public.payments p
    WHERE p.billing_id = b.id AND p.status = 'PAID'
  )
ON CONFLICT (notification_id) DO NOTHING;

DELETE FROM public.user_notifications un
WHERE un.id IN (
  SELECT notification_id
  FROM public.billing_paid_notification_cleanup_20261121
  WHERE restored_at IS NULL
);

DO $$
DECLARE
  v_backup bigint;
  v_remaining bigint;
BEGIN
  SELECT count(*) INTO v_backup
  FROM public.billing_paid_notification_cleanup_20261121
  WHERE restored_at IS NULL;

  SELECT count(*) INTO v_remaining
  FROM public.user_notifications un
  WHERE un.id IN (
    SELECT notification_id
    FROM public.billing_paid_notification_cleanup_20261121
    WHERE restored_at IS NULL
  );

  IF v_remaining <> 0 THEN
    RAISE EXCEPTION 'Masih ada % notifikasi yang belum terhapus', v_remaining;
  END IF;

  RAISE NOTICE 'OK: % notifikasi rekonsiliasi provider dibackup dan dihapus', v_backup;
END $$;

SELECT count(*) AS backed_up_notifications
FROM public.billing_paid_notification_cleanup_20261121
WHERE restored_at IS NULL;

COMMIT;
