-- ============================================================================
-- PHASE 57 (REVISI) — GUARD ANTI-KOMPONEN TERTUKAR PADA public.billings
-- ============================================================================
-- FAKTA SKEMA (terverifikasi via uji REST 428C9):
--   * total_amount adalah KOLOM GENERATED (= amount + admin_bank + penalty,
--     dihitung database). Konsekuensi:
--     - SET total_amount eksplisit SELALU ditolak (428C9) — inilah akibat
--       "0 rows" pada phase_55 dan larangan UPDATE OF total_amount.
--     - BEFORE trigger tidak boleh memakai UPDATE OF total_amount dan tidak
--       boleh mengandalkan NEW.total_amount (belum dihitung ulang).
--   * Jadi validasi memakai pasangan (amount, admin_bank) SAJA — pola
--     tertukar tetap tertangkap penuh karena korupsinya justru di dua kolom itu.
--
-- TANDA TANGAN POLA TERTUKAR (SEMUA harus benar baru diblokir):
--   1. admin_bank ~ round(amount x 6%/7%/8%), toleransi ketat
--      (<= max(2, 0.1% x amount)) — pola fabrikasi base=total/1.08.
--   2. admin_bank % 100 <> 0 — admin asli PPOB selalu flat kelipatan 100
--      (2600/3800/5000 dst); admin palsu proporsional berdigit acak (54552).
--      Syarat ini mencegah false positive baris admin flat berapa pun.
--   * admin_bank = 0/NULL atau amount = 0 -> dilewati (sah).
--
-- KEAMANAN:
--   * Trigger HANYA memvalidasi — tidak menulis kolom apa pun.
--   * Tidak ada CREATE/ALTER/DROP TABLE, kolom, index, constraint, RLS.
--   * Idempotent. Jalankan seluruh bagian aktif (1 + 2) di SQL Editor.
-- ============================================================================


-- ============================================================================
-- BAGIAN 1 — FUNGSI VALIDASI (tanpa sentuhan kolom total)
-- ============================================================================
CREATE OR REPLACE FUNCTION public.validate_billing_components()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  v_amount numeric;
  v_admin  numeric;
BEGIN
  v_amount := COALESCE(NEW.amount, 0);
  v_admin  := COALESCE(NEW.admin_bank, 0);

  IF v_amount <= 0 OR v_admin <= 0 THEN
    RETURN NEW;
  END IF;

  IF LEAST(
       ABS(v_admin - ROUND(v_amount * 0.08)),
       ABS(v_admin - ROUND(v_amount * 0.07)),
       ABS(v_admin - ROUND(v_amount * 0.06))
     ) <= GREATEST(2, ROUND(v_amount * 0.001))
     AND (v_admin % 100) <> 0
  THEN
    RAISE EXCEPTION
      'GUARD-BILLINGS: komponen tertukar terdeteksi (id=%, period=%): '
      'amount=% terlihat sebagai base palsu (total/1.08) dan admin_bank=% '
      'proporsional ~8%% (bukan flat PPOB kelipatan 100). Baris ditolak. '
      'Tulis ulang: amount=RPTAG, admin_bank=flat kelipatan 100, '
      'total_amount TIDAK perlu diisi (kolom generated).',
      NEW.id, NEW.period, v_amount, v_admin;
  END IF;

  RETURN NEW;
END;
$$;


-- ============================================================================
-- BAGIAN 2 — PASANG TRIGGER (tanpa UPDATE OF total_amount — kolom generated)
-- ============================================================================
DROP TRIGGER IF EXISTS trg_billings_guard_swapped_components ON public.billings;
CREATE TRIGGER trg_billings_guard_swapped_components
BEFORE INSERT OR UPDATE OF amount, admin_bank, penalty
ON public.billings
FOR EACH ROW
EXECUTE FUNCTION public.validate_billing_components();

-- ============================================================================
-- VERIFIKASI PASANG (harus mengembalikan 1 baris)
-- ============================================================================
SELECT tgname, tgenabled
FROM pg_trigger
WHERE tgrelid = 'public.billings'::regclass
  AND tgname = 'trg_billings_guard_swapped_components';


-- ============================================================================
-- BAGIAN 3 — UJI TOLAK / TERIMA (jalankan di SQL Editor; transaksi = tanpa jejak)
-- ============================================================================
-- 3a. TOLAK — diharapkan ERROR "GUARD-BILLINGS: komponen tertukar terdeteksi"
-- BEGIN;
-- UPDATE billings
-- SET amount = 681898, admin_bank = 54552, penalty = 0
-- WHERE customer_id = (SELECT id FROM customers WHERE id_pelanggan = '535110964641')
--   AND period = '202609';
-- ROLLBACK;
--
-- 3b. TERIMA — diharapkan UPDATE 1 (tanpa error)
-- BEGIN;
-- UPDATE billings
-- SET amount = 736450, admin_bank = 5000, penalty = 0
-- WHERE customer_id = (SELECT id FROM customers WHERE id_pelanggan = '535110964641')
--   AND period = '202609';
-- -- cek hasil: total_amount otomatis = 741450 (= PLN Mobile)
-- SELECT amount, admin_bank, penalty, total_amount FROM billings
-- WHERE customer_id = (SELECT id FROM customers WHERE id_pelanggan = '535110964641')
--   AND period = '202609';
-- ROLLBACK;
--
-- 3c. REPAIR FINAL SATU BARIS (tanpa ROLLBACK — jalankan setelah 3a/3b lolos;
--     total_amount otomatis menjadi 741450 karena kolom generated):
-- UPDATE billings
-- SET amount = 736450, admin_bank = 5000, penalty = 0
-- WHERE customer_id = (SELECT id FROM customers WHERE id_pelanggan = '535110964641')
--   AND period = '202609';
