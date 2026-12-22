-- =============================================================================
-- PHASE 74 — ROLLBACK MANUAL
-- =============================================================================
-- STATUS: RANCANGAN. JANGAN DIJALANKAN OTOMATIS.
--
-- Jalankan HANYA jika migrasi phase_74 sudah dieksekusi dan harus dibatalkan.
-- File ini mengembalikan:
--   * category dan penalty dari backup 1.057 baris;
--   * function trigger lama yang mengubah IRISAN/menyalin penalty;
--   * kolom irisan_kind, constraint, dan index baru.
--
-- Tabel backup TIDAK dihapus. Jangan hapus backup sebelum rekonsiliasi selesai.
--
-- PENTING:
--   - Trigger lama hanya boleh diaktifkan kembali jika memang ingin kembali ke
--     perilaku lama. Trigger lama adalah penyebab 147 baris menjadi IRISAN dan
--     denda Oktober disalin ke November.
--   - Matikan sync PITU dan pembayaran selama rollback.
--   - Pause cron job 14 `pln-status-engine-every-1m` selama rollback; jika
--     tidak, trigger lama akan segera menyalin IRISAN/denda lagi.
--   - Jika rollback hanya ingin mengembalikan uang tetapi tetap memakai engine
--     baru, gunakan bagian RESTORE FINANSIAL saja dan jangan restore function
--     trigger lama. Namun category IRISAN + kind CARRY akan ditolak trigger
--     baru; dalam mode itu, ubah kind terlebih dahulu atau tetap memakai
--     trigger validasi-only.
-- =============================================================================

BEGIN;

-- 1) Hentikan guard baru agar restore data tidak ditolak.
ALTER TABLE public.billings
  DISABLE TRIGGER trg_billings_irisan_guard;

-- 2) Restore seluruh nilai finansial dari backup.
UPDATE public.billings b
SET
  category = x.old_category,
  penalty = x.old_penalty
FROM public.billing_irisan_carry_backup_20261115 x
WHERE b.id = x.billing_id;

-- 3) Restore function trigger lama (perilaku sebelum phase 74).
CREATE OR REPLACE FUNCTION public.enforce_irisan_aktif_billing()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_prev_period  text;
  v_prev_status  text;
  v_prev_penalty numeric;
  v_old_penalty  numeric;
BEGIN
  -- Hanya baris periode 202611 ke atas yang tetap / menjadi UNPAID.
  -- (periode historis tidak disentuh agar tampilan sejarah tidak berubah)
  IF NEW.period IS NULL OR NEW.period !~ '^[0-9]{6}$' OR NEW.period < '202611' THEN
    RETURN NEW;
  END IF;
  IF NEW.status IS NULL OR upper(NEW.status) <> 'UNPAID' THEN
    RETURN NEW; -- pembayaran / PAID: tidak dijaga
  END IF;

  v_old_penalty := CASE WHEN TG_OP = 'UPDATE' THEN coalesce(OLD.penalty, 0) ELSE 0 END;
  v_prev_period := to_char(to_date(NEW.period, 'YYYYMM') - interval '1 mon', 'YYYYMM');

  SELECT status, penalty
    INTO v_prev_status, v_prev_penalty
  FROM public.billings
  WHERE customer_id = NEW.customer_id
    AND period = v_prev_period
  LIMIT 1;

  IF v_prev_status IS NULL OR upper(v_prev_status) <> 'UNPAID' THEN
    RETURN NEW; -- demosi sah: prev sudah LUNAS / baris prev tidak ada
  END IF;

  -- IRISAN-AKTIF: tag wajib IRISAN + denda tidak boleh di-nol-kan.
  NEW.category := 'IRISAN';
  NEW.penalty := greatest(coalesce(NEW.penalty, 0), v_old_penalty, coalesce(v_prev_penalty, 0));
  RETURN NEW;
END;
$function$;

ALTER TABLE public.billings
  ENABLE TRIGGER trg_billings_irisan_guard;

-- 4) Lepaskan constraint dan index baru.
ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_irisan_carry_category_check;
ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_irisan_murni_category_check;
ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_irisan_kind_check;

DROP INDEX IF EXISTS public.billings_period_irisan_kind_idx;

-- 5) Hapus kolom baru. Backup tetap menyimpan old_irisan_kind = NORMAL.
ALTER TABLE public.billings
  DROP COLUMN IF EXISTS irisan_kind;

COMMIT;

-- Verifikasi rollback:
--   SELECT count(*) FROM public.billing_irisan_carry_backup_20261115;
--   SELECT count(*) FROM public.billings
--    WHERE period='202611' AND status='UNPAID' AND category='IRISAN';
--   SELECT count(*) FROM public.billings
--    WHERE period='202611' AND status='UNPAID'
--      AND category='IRISAN' AND penalty=0;
--
-- Setelah rollback, engine versi baru tidak boleh dijalankan karena engine itu
-- menulis kolom irisan_kind yang sudah dihapus. Rollback aplikasi/engine juga
-- harus dilakukan bersama rollback database.
-- =============================================================================
