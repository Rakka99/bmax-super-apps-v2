-- =====================================================================
-- PHASE 55 — REPAIR KOMPONEN TAGIHAN SATU BARIS (kasus PLN Mobile)
-- IDPEL  : 535110964641   Periode: 202609
-- Ekspektasi authority (PLN Mobile):
--   RP TAG PLN    = 736.450
--   ADMIN PLN     = 5.000
--   TOTAL TAGIHAN = 741.450
--
-- ATURAN:
--   * TIDAK ada perubahan schema/tabel/kolom/RLS/constraint.
--   * HANYA UPDATE DATA 1 baris billings (idpel + periode tsb).
--   * Aman dijalankan berulang (idempotent).
--   * Menjaga pemisahan nominal: kolom amount tetap RP TAG PLN.
-- =====================================================================

-- 0) SEBELUM — catat kondisi awal untuk audit
SELECT b.id, c.id_pelanggan, c.nama, b.period, b.status, b.category,
       b.amount AS rptag, b.admin_bank, b.penalty, b.total_amount
FROM billings b
JOIN customers c ON c.id = b.customer_id
WHERE c.id_pelanggan = '535110964641'
  AND b.period = '202609';

-- 1) REPAIR 1 BARIS: set komponen sesuai authority PLN Mobile,
--    total_amount = amount + admin_bank + penalty (741.450).
UPDATE billings b
SET amount      = 736450,   -- RP TAG PLN (tetap RPTAG, tidak pernah jadi total)
    admin_bank  = 5000,     -- ADMIN PLN
    penalty     = 0         -- DENDA (sesuai PLN Mobile: tidak ada denda)
    -- total_amount TIDAK di-set: kolom GENERATED (dihitung DB = 736450+5000+0 = 741.450)
FROM customers c
WHERE c.id = b.customer_id
  AND c.id_pelanggan = '535110964641'
  AND b.period = '202609';

-- 2) SESUDAH — verifikasi hasil
SELECT b.id, c.id_pelanggan, c.nama, b.period, b.status, b.category,
       b.amount AS rptag, b.admin_bank, b.penalty, b.total_amount,
       (b.amount + COALESCE(b.admin_bank,0) + COALESCE(b.penalty,0)) AS expected_total
FROM billings b
JOIN customers c ON c.id = b.customer_id
WHERE c.id_pelanggan = '535110964641'
  AND b.period = '202609';

-- 3) (OPSIONAL) REPAIR MASSAL pola yang sama — hanya jalankan jika sudah dicek.
--    Pola salah: total_amount menyimpan RPTAG, sedangkan admin_bank menampung
--    8% dari nilai itu. Rumus koreksi konsisten dengan PLN Mobile:
--      amount      = total_amount lama (yang sebenarnya RPTAG)
--      admin_bank  = round(8% * amount)   -- samakan dengan pola baris benar lain
--      total_amount= amount + admin_bank + penalty
--    Kolom invoice/IDPEL tidak disentuh; baris PAID juga diperbaiki komponennya.
--    Catatan: operator menentukan persentase admin sesuai tarif masing-masing;
--    8% adalah pola yang teramati pada data kasus (681898+54552=736450).
--
-- UPDATE billings b
-- SET amount       = total_amount,
--     admin_bank   = round(COALESCE(total_amount,0) * 0.08),
--     total_amount = COALESCE(total_amount,0) + round(COALESCE(total_amount,0) * 0.08) + COALESCE(penalty,0),
--     synced_at    = timezone('utc', now()),
--     updated_at   = timezone('utc', now())
-- WHERE admin_bank >= total_amount * 0.06   -- pola salah: admin ~8% dari "total"
--   AND total_amount = amount + COALESCE(admin_bank,0) + COALESCE(penalty,0)
--   AND admin_bank > 20000;                 -- admin PLN wajar jauh di bawah ini
--
-- SETELAH mass repair, verifikasi:
-- SELECT COUNT(*) FROM billings
-- WHERE total_amount <> amount + COALESCE(admin_bank,0) + COALESCE(penalty,0);
-- (harus 0)
