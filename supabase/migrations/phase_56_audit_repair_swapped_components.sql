-- ============================================================================
-- PHASE 56 — AUDIT + REPAIR MASSAL KOMPONEN TAGIHAN TERTUKAR
-- ============================================================================
-- KONTEKS (kasus acuan IDPEL 535110964641 / period 202609):
--   Sinkronisasi sempat menulis komponen terbalik:
--     amount       = total/1.08        (681.898)  <-- BASE PALSU
--     admin_bank   = 8% x amount       (54.552)   <-- ADMIN PALSU (proporsional)
--     total_amount = RPTAG asli        (736.450)  <-- RPTAG tersimpan di total
--   Authority PLN Mobile: RPTAG=736.450, ADMIN PLN=5.000, TOTAL=741.450.
--
-- TANDA TANGAN (SIGNATURE) BARIS TERTUKAR — SEMUA harus benar:
--   1. total_amount = amount + admin_bank + penalty   (konsisten internal)
--   2. admin_bank ~ round(amount x 6%/7%/8%) selisih ketat (<= max(2, 0.1% amount))
--   3. admin_bank % 100 <> 0  (admin asli PLN/PPOB "flat": 2600/3800/5000 dst,
--      selalu kelipatan 100; admin palsu proporsional -> digitnya acak)
--
-- KEBIJAKAN REPAIR (deterministik + reversible):
--   amount_baru       = total_amount_lama          (RPTAG asli dari provider)
--   admin_bank_baru   = median admin baris SEHAT ber-daya sama (flat, <3% amount);
--                       fallback: daya 450 -> 2600, selain itu -> 5000
--   total_amount_baru = OTOMATIS (kolom GENERATED = amount + admin_bank + penalty)
--   penalty & synced_at TIDAK disentuh (melindungi Daily Trend Monitoring yang
--   memakai COALESCE(synced_at, created_at) sebagai inquiry time).
--
-- KEAMANAN:
--   * Backup otomatis satu tabel ops (bukan schema aplikasi) sebelum UPDATE.
--   * Idempotent: dijalankan ulang -> 0 baris (baris sudah sehat tak lolos filter).
--   * Presisi diutamakan di atas cakupan: baris "hampir cocok" masuk keranjang
--     SUSPICIOUS untuk review manual, TIDAK di-update otomatis.
--   * Jalankan SELURUH file ini sekali jalan di SQL Editor (satu sesi).
-- ============================================================================


-- ============================================================================
-- BAGIAN 0 — PRE-FLIGHT: ukur blakas radius sebelum apa pun
-- ============================================================================
DROP TABLE IF EXISTS _cand_ids;
CREATE TEMP TABLE _cand_ids AS
SELECT b.id
FROM billings b
JOIN customers c ON c.id = b.customer_id
WHERE b.customer_id IS NOT NULL
  AND b.amount > 0
  AND b.admin_bank > 0
  AND b.admin_bank % 100 <> 0
  AND b.total_amount = b.amount + b.admin_bank + COALESCE(b.penalty, 0)
  AND LEAST(
        ABS(b.admin_bank - ROUND(b.amount * 0.08)),
        ABS(b.admin_bank - ROUND(b.amount * 0.07)),
        ABS(b.admin_bank - ROUND(b.amount * 0.06))
      ) <= GREATEST(2, ROUND(b.amount * 0.001));

SELECT '=== 0a. RINGKASAN PRE-FLIGHT ===' AS banner;
SELECT
  (SELECT COUNT(*) FROM billings)                                                AS total_rows,
  (SELECT COUNT(*) FROM billings b
     WHERE b.customer_id IS NOT NULL AND b.amount > 0 AND b.admin_bank > 0
       AND b.admin_bank % 100 = 0
       AND b.admin_bank < b.amount * 0.03
       AND b.total_amount = b.amount + b.admin_bank + COALESCE(b.penalty, 0))    AS rows_sehat_admin_flat,
  (SELECT COUNT(*) FROM _cand_ids)                                               AS A_tertukar_auto_fix,
  (SELECT COUNT(*) FROM billings b
     WHERE b.customer_id IS NOT NULL AND b.amount > 0 AND b.admin_bank > 0
       AND b.total_amount = b.amount + b.admin_bank + COALESCE(b.penalty, 0)
       AND (b.admin_bank::numeric / b.amount) BETWEEN 0.055 AND 0.085
       AND b.id NOT IN (SELECT id FROM _cand_ids))                               AS B_suspicious_review_saja,
  (SELECT COUNT(*) FROM billings b
     WHERE b.customer_id IS NOT NULL AND b.amount > 0
       AND COALESCE(b.admin_bank, 0) = 0
       AND b.total_amount = b.amount + COALESCE(b.penalty, 0))                   AS C_admin_hilang_review_saja;

SELECT '=== 0b. SEBARAN KERANJANG A (auto-fix) per periode/biller ===' AS banner;
SELECT b.period, b.biller_id, COUNT(*) AS jumlah, SUM(b.total_amount) AS nilai_rptag_tertimpa
FROM billings b
JOIN _cand_ids i ON i.id = b.id
GROUP BY b.period, b.biller_id
ORDER BY b.period, b.biller_id;


-- ============================================================================
-- BAGIAN 1 — DRY-RUN: pratinjau lama -> baru (TIDAK menulis apa pun)
-- ============================================================================
SELECT '=== 1. PRATINJAU REPAIR (maks 200 baris) ===' AS banner;
WITH cand AS (
  SELECT b.id,
         b.period,
         b.amount        AS old_amount,
         b.admin_bank    AS old_admin,
         b.penalty       AS old_penalty,
         b.total_amount  AS true_rptag,
         COALESCE((regexp_match(COALESCE(c.daya, ''), '(\d+)\s*VA'))[1], '') AS daya_norm,
         c.id_pelanggan,
         c.nama
  FROM billings b
  JOIN customers c   ON c.id = b.customer_id
  JOIN _cand_ids i   ON i.id = b.id
),
ref AS (
  SELECT daya_norm,
         ROUND(PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY admin_val))::int AS admin_med
  FROM (
    SELECT b.id,
           COALESCE((regexp_match(COALESCE(c.daya, ''), '(\d+)\s*VA'))[1], '') AS daya_norm,
           b.admin_bank::numeric AS admin_val
    FROM billings b
    JOIN customers c ON c.id = b.customer_id
    WHERE b.customer_id IS NOT NULL AND b.amount > 0 AND b.admin_bank > 0
      AND b.admin_bank % 100 = 0
      AND b.admin_bank < b.amount * 0.03
      AND b.total_amount = b.amount + b.admin_bank + COALESCE(b.penalty, 0)
  ) h
  GROUP BY daya_norm
  HAVING ROUND(PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY admin_val)) < 20000
)
SELECT c.id,
       c.true_rptag                                   AS rptag_asli_dari_total_lama,
       c.old_amount                                   AS amount_lama_salah,
       c.old_admin                                    AS admin_lama_salah,
       COALESCE(r.admin_med,
                CASE WHEN c.daya_norm = '450' THEN 2600 ELSE 5000 END) AS admin_baru,
       c.true_rptag
         + COALESCE(r.admin_med, CASE WHEN c.daya_norm = '450' THEN 2600 ELSE 5000 END)
         + COALESCE(c.old_penalty, 0)                                  AS total_baru,
       c.id_pelanggan, c.nama, c.period
FROM cand c
LEFT JOIN ref r USING (daya_norm)
ORDER BY c.period, c.id_pelanggan
LIMIT 200;


-- ============================================================================
-- BAGIAN 2 — BACKUP (ops-tabel terpisah; BUKAN schema aplikasi; hapus setelah validasi)
-- ============================================================================
SELECT '=== 2. BACKUP baris yang akan direpair ===' AS banner;
CREATE TABLE IF NOT EXISTS billings_repair_bak_20260923 (LIKE billings INCLUDING DEFAULTS);
INSERT INTO billings_repair_bak_20260923
SELECT b.*
FROM billings b
JOIN _cand_ids i ON i.id = b.id
WHERE NOT EXISTS (SELECT 1 FROM billings_repair_bak_20260923 k WHERE k.id = b.id);
SELECT COUNT(*) AS backed_up_rows FROM billings_repair_bak_20260923;


-- ============================================================================
-- BAGIAN 3 — REPAIR MASSAL (hanya keranjang A; idempotent)
-- ============================================================================
SELECT '=== 3. EKSEKUSI REPAIR ===' AS banner;
WITH cand AS (
  SELECT b.id,
         b.total_amount  AS true_rptag,
         b.penalty       AS penalty_val,
         COALESCE((regexp_match(COALESCE(c.daya, ''), '(\d+)\s*VA'))[1], '') AS daya_norm
  FROM billings b
  JOIN customers c   ON c.id = b.customer_id
  JOIN _cand_ids i   ON i.id = b.id
),
ref AS (
  SELECT daya_norm,
         ROUND(PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY admin_val))::int AS admin_med
  FROM (
    SELECT b.id,
           COALESCE((regexp_match(COALESCE(c.daya, ''), '(\d+)\s*VA'))[1], '') AS daya_norm,
           b.admin_bank::numeric AS admin_val
    FROM billings b
    JOIN customers c ON c.id = b.customer_id
    WHERE b.customer_id IS NOT NULL AND b.amount > 0 AND b.admin_bank > 0
      AND b.admin_bank % 100 = 0
      AND b.admin_bank < b.amount * 0.03
      AND b.total_amount = b.amount + b.admin_bank + COALESCE(b.penalty, 0)
  ) h
  GROUP BY daya_norm
  HAVING ROUND(PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY admin_val)) < 20000
),
fix AS (
  SELECT c.id,
         c.true_rptag,
         c.penalty_val,
         COALESCE(r.admin_med, CASE WHEN c.daya_norm = '450' THEN 2600 ELSE 5000 END) AS admin_new
  FROM cand c
  LEFT JOIN ref r USING (daya_norm)
)
UPDATE billings b
SET amount       = f.true_rptag,
    admin_bank   = f.admin_new
    -- total_amount TIDAK di-set: kolom GENERATED (dihitung DB = sum).
FROM fix f
WHERE b.id = f.id;
-- Catat angka "N rows affected" yang ditampilkan SQL Editor.


-- ============================================================================
-- BAGIAN 4 — VERIFIKASI SETELAH REPAIR
-- ============================================================================
SELECT '=== 4a. Sisa baris pola tertukar (HARUS 0) ===' AS banner;
SELECT COUNT(*) AS sisa_pola_tertukar
FROM billings b
WHERE b.customer_id IS NOT NULL AND b.amount > 0 AND b.admin_bank > 0
  AND b.admin_bank % 100 <> 0
  AND b.total_amount = b.amount + b.admin_bank + COALESCE(b.penalty, 0)
  AND LEAST(
        ABS(b.admin_bank - ROUND(b.amount * 0.08)),
        ABS(b.admin_bank - ROUND(b.amount * 0.07)),
        ABS(b.admin_bank - ROUND(b.amount * 0.06))
      ) <= GREATEST(2, ROUND(b.amount * 0.001));

SELECT '=== 4b. Konsistensi global total = amount + admin + penalty ===' AS banner;
SELECT COUNT(*) AS baris_tidak_konsisten
FROM billings
WHERE customer_id IS NOT NULL
  AND total_amount <> amount + COALESCE(admin_bank, 0) + COALESCE(penalty, 0);

SELECT '=== 4c. Spot-check kasus acuan IDPEL 535110964641 ===' AS banner;
SELECT c.id_pelanggan, c.nama, b.period, b.status,
       b.amount AS rptag, b.admin_bank AS admin_pln,
       b.total_amount AS total_tagihan
FROM billings b
JOIN customers c ON c.id = b.customer_id
WHERE c.id_pelanggan = '535110964641' AND b.period = '202609';
-- Harapkan: rptag=736450, admin_pln=5000, total_tagihan=741450 (= PLN Mobile)


-- ============================================================================
-- BAGIAN 5 — RESTORE (jalankan HANYA jika perlu mengembalikan)
-- ============================================================================
-- UPDATE billings b
-- SET amount       = k.amount,
--     admin_bank   = k.admin_bank
--     -- penalty & total_amount: penalty tidak berubah; total_amount kolom generated.
-- FROM billings_repair_bak_20260923 k
-- WHERE k.id = b.id;

-- Setelah validasi selesai dan tidak diperlukan restore:
-- DROP TABLE billings_repair_bak_20260923;
