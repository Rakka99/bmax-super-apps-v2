-- ============================================================================================
-- PHASE 53 - OPERATIONAL CATEGORY STATUS (CATEGORY + STATUS) + PEMISAHAN NOMINAL
-- --------------------------------------------------------------------------------------------
-- Tujuan:
--   RPC status kategori operasional untuk dashboard: kategori dihitung dari KOMBINASI
--   `category + status` (bukan kolom `category` saja), sehingga:
--     * PAID  = Lunas/histori  -> TIDAK PERNAH dihitung sebagai tugas aktif.
--     * UNPAID = tugas aktif   -> satu-satunya yang masuk monitoring/penugasan/saldo.
--
-- PEMISAHAN NOMINAL PERMANEN (aturan final):
--   * SALDO DASHBOARD  = SUM(amount)                              -> RP TAG PLN saja
--     (TANPA admin_bank, TANPA penalty; hanya status='UNPAID' untuk saldo berjalan.)
--   * INVOICE/TAGIHAN  = total_amount = amount + admin_bank + penalty -> customer-facing.
--   Keduanya sengaja TIDAK sama: Dashboard Saldo != Total Invoice.
--
-- Sumber data: public.billings (scope role ditentukan RLS; fungsi tidak melewati RLS).
--
-- Batasan yang dipatuhi:
--   * HANYA CREATE OR REPLACE FUNCTION. Tidak ada CREATE/ALTER/DROP TABLE, tidak ada kolom
--     baru, tidak ada perubahan tipe/constraint, tidak ada migration penghapus data.
--   * Idempoten: aman dijalankan berulang.
--   * Tidak ada hardcode periode: p_period wajib dikirim pemanggil (yyyyMM dinamis).
-- ============================================================================================

CREATE OR REPLACE FUNCTION public.get_operational_category_status(p_period text)
RETURNS TABLE (
    category        text,
    total_count     bigint,
    paid_count      bigint,
    unpaid_count    bigint,
    total_amount    numeric,   -- customer-facing: amount + admin_bank + penalty
    paid_amount     numeric,   -- RP TAG (amount) saja — statistik lunas berbasis RP TAG
    unpaid_amount   numeric,   -- RP TAG (amount) saja — DASAR SALDO DASHBOARD
    customer_total  numeric    -- customer-facing seluruh status: amount + admin_bank + penalty
)
LANGUAGE sql
STABLE
SECURITY INVOKER
SET search_path = public
AS $$
    SELECT
        b.category::text                                                    AS category,
        COUNT(*)::bigint                                                    AS total_count,
        COUNT(*) FILTER (WHERE b.status = 'PAID')::bigint                   AS paid_count,
        COUNT(*) FILTER (WHERE b.status = 'UNPAID')::bigint                 AS unpaid_count,
        COALESCE(SUM(b.amount), 0)::numeric                                 AS total_amount,
        COALESCE(SUM(b.amount) FILTER (WHERE b.status = 'PAID'), 0)::numeric     AS paid_amount,
        COALESCE(SUM(b.amount) FILTER (WHERE b.status = 'UNPAID'), 0)::numeric   AS unpaid_amount,
        COALESCE(SUM(b.amount + COALESCE(b.admin_bank,0) + COALESCE(b.penalty,0)), 0)::numeric AS customer_total
    FROM public.billings b
    WHERE b.period = p_period
    GROUP BY b.category
    ORDER BY b.category;
$$;
