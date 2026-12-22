-- =============================================================================
-- phase_63: KATEGORI IRISAN — SATU SUMBER KANONIK `invoice_billing_display`
-- =============================================================================
-- AUDIT (24 Sep 2026, proyek Supabase pcvzfthpbytrydsvrhtg):
--   * View `invoice_billing_display` SUDAH ADA (12 kolom) tetapi TIDAK memiliki GRANT
--     ke role `authenticated` maupun `anon` -> seluruh pembacaan dari aplikasi gagal
--     42501 "permission denied for view invoice_billing_display". Akibatnya Android
--     menghitung sendiri dari `billings` dan menampilkan IRISAN tanpa denda tunggakan:
--     19.767 (seharusnya 22.767) dan periode hanya "202609" (seharusnya 202608,202609).
--   * Audit massal TANPA batas 1000 baris (Content-Range terverifikasi):
--       - baris UNPAID 202609 = 202 (KOREKTIF 197, IRISAN 5)
--       - baris UNPAID 202608 = 252
--       - IRISAN UNPAID 202609 = 5; kelima-limanya punya baris 202608 UNPAID
--         => IRISAN AKTIF = 5, tanpa baris pendahulu = 0, invoice_total NULL = 0,
--            invoice_total 0 = 0
--       - `total_amount = amount + penalty` berlaku pada SEMUA baris (0 pelanggaran)
--   * Empat contoh wajib lulus (dihitung dari data mentah):
--       IIS WARSIATI  535112361405 : 19.767 + 3.000 = 22.767
--       ATANG         535110514175 : 23.493 + 3.000 = 26.493
--       HERIE NOERDIAN 535111257607: 31.919 + 3.000 = 34.919
--       SOPIAN BUDIMAN 535110564105: 400.108 + 3.000 = 403.108
--
-- RUMUS FINAL (customer-facing):
--   IRISAN AKTIF  = kategori IRISAN
--                   AND tagihan periode berjalan UNPAID
--                   AND tagihan periode sebelumnya (idpel sama) UNPAID
--     rptag_pln     = billings.total_amount periode berjalan        ("RPTAG 202609")
--     penalty       = billings.penalty periode sebelumnya (tunggakan) -- DIHITUNG SEKALI
--     invoice_total = rptag_pln + penalty
--                   = billings.total_amount berjalan + penalty sebelumnya UNPAID
--     admin_pln     = billings.admin_bank -- METADATA, TIDAK PERNAH DIJUMLAHKAN
--     period        = '<sebelumnya>,<berjalan>'   mis. '202608,202609'
--     status        = status tagihan berjalan
--     category      = kategori tagihan berjalan ('IRISAN')
--   SELAIN ITU (PREVENTIF / KOREKTIF / IRISAN tidak-aktif):
--     rptag_pln = amount, penalty = penalty, invoice_total = total_amount,
--     period = periode sendiri, status/category = baris tagihan itu sendiri.
--     => formula billing normal TIDAK BERUBAH.
--
-- YANG TIDAK DIUBAH (dijamin): saldo dashboard tetap SUM(amount); kolom
-- billings.amount/admin_bank/penalty/total_amount tidak disentuh (tanpa UPDATE);
-- RBM, round-robin, SAKOTAG/SAKOTAB, DDTN, DTE/DTM, autentikasi tetap. Tidak ada DDL tabel.
--
-- CATATAN KEAMANAN: view dibuat WITH (security_invoker = true) sehingga RLS pada
-- `billings`/`customers` tetap berlaku — role `authenticated` hanya melihat tagihan
-- milik scope-nya sendiri (biller isolation tidak bocor).
-- =============================================================================

-- ---------------------------------------------------------------------------
-- LANGKAH 1 — AUDIT READ-ONLY sebelum perbaikan (tidak mengubah apa pun)
-- ---------------------------------------------------------------------------
select
    '1a. sidik jari proyek' as langkah,
    (select count(*) from public.billings where period = '202609')          as billing_202609,
    (select count(*) from public.billings where period = '202609'
       and upper(coalesce(status,'')) = 'PAID')                             as lunas_202609,
    (select count(*) from public.billings where period = '202609'
       and upper(coalesce(status,'')) = 'UNPAID')                           as belum_202609;

select
    '1b. kandidat IRISAN 202609' as langkah,
    count(*)                                                       as irisan_unpaid,
    count(*) filter (where prev.status is not null
                     and upper(prev.status) = 'UNPAID')            as irisan_aktif,
    count(*) filter (where prev.customer_id is null)               as tanpa_periode_sebelumnya,
    count(*) filter (where prev.customer_id is not null
                     and upper(prev.status) <> 'UNPAID')           as periode_sebelumnya_sudah_lunas,
    coalesce(sum(cur.total_amount
                 + case when prev.customer_id is not null
                             and upper(prev.status) = 'UNPAID'
                        then coalesce(prev.penalty,0) else 0 end),0) as total_invoice_aktif
from public.billings cur
left join public.billings prev
       on prev.customer_id = cur.customer_id
      and prev.period = to_char((to_date(cur.period,'YYYYMM') - interval '1 month'), 'YYYYMM')
where cur.period = '202609'
  and upper(coalesce(cur.category,'')) = 'IRISAN'
  and upper(coalesce(cur.status,'')) = 'UNPAID';

-- ---------------------------------------------------------------------------
-- LANGKAH 2 — (RE)BUAT VIEW KANONIK
-- Dibuat dengan nama sementara dulu: bila ada kesalahan sintaks, view lama tetap
-- utuh dan tidak ada jendela di mana objek hilang.
-- ---------------------------------------------------------------------------
drop view if exists public.invoice_billing_display_new;

create view public.invoice_billing_display_new
with (security_invoker = true)
as
with enriched as (
    select
        cur.id,
        cur.customer_id,
        cur.period            as cur_period,
        cur.status            as cur_status,
        cur.category          as cur_category,
        cur.amount            as cur_amount,
        cur.penalty           as cur_penalty,
        cur.admin_bank        as cur_admin_bank,
        cur.total_amount      as cur_total_amount,
        cur.rbm_code,
        cur.biller_id,
        prev.period           as prev_period,
        prev.status           as prev_status,
        prev.penalty          as prev_penalty
    from public.billings cur
    left join public.billings prev
           on prev.customer_id = cur.customer_id
          and prev.period = to_char((to_date(cur.period,'YYYYMM') - interval '1 month'), 'YYYYMM')
)
select
    e.id,
    c.id_pelanggan                                                        as idpel,
    coalesce(c.nama, '')                                                  as customer_name,
    -- Periode tampilan: IRISAN aktif menampilkan dua periode (mis. 202608,202609).
    case when (upper(coalesce(e.cur_category,'')) = 'IRISAN'
               and upper(coalesce(e.cur_status,'')) = 'UNPAID'
               and upper(coalesce(e.prev_status,'')) = 'UNPAID')
         then e.prev_period || ',' || e.cur_period
         else e.cur_period end                                            as period,
    e.cur_status                                                          as status,
    e.cur_category                                                        as category,
    -- IRISAN aktif: "RPTAG" yang ditampilkan = tagihan periode berjalan (total_amount),
    -- supaya rptag_pln + penalty = invoice_total konsisten dengan rincian struk.
    case when (upper(coalesce(e.cur_category,'')) = 'IRISAN'
               and upper(coalesce(e.cur_status,'')) = 'UNPAID'
               and upper(coalesce(e.prev_status,'')) = 'UNPAID')
         then e.cur_total_amount
         else e.cur_amount end                                            as rptag_pln,
    coalesce(e.cur_admin_bank, 0)                                         as admin_pln,   -- metadata saja
    -- Denda tampilan: IRISAN aktif = denda tunggakan periode sebelumnya (sekali saja).
    case when (upper(coalesce(e.cur_category,'')) = 'IRISAN'
               and upper(coalesce(e.cur_status,'')) = 'UNPAID'
               and upper(coalesce(e.prev_status,'')) = 'UNPAID')
         then coalesce(e.prev_penalty, 0)
         else coalesce(e.cur_penalty, 0) end                              as penalty,
    -- TOTAL KANONIK: total_amount berjalan + denda tunggakan yang belum lunas.
    e.cur_total_amount
      + case when (upper(coalesce(e.cur_category,'')) = 'IRISAN'
                   and upper(coalesce(e.cur_status,'')) = 'UNPAID'
                   and upper(coalesce(e.prev_status,'')) = 'UNPAID')
             then coalesce(e.prev_penalty, 0)
             else 0 end                                                   as invoice_total,
    e.rbm_code,
    e.biller_id
from enriched e
left join public.customers c on c.id = e.customer_id;

drop view if exists public.invoice_billing_display;
alter view public.invoice_billing_display_new rename to invoice_billing_display;

-- ---------------------------------------------------------------------------
-- LANGKAH 3 — HAK BACA (penyebab 42501)
-- authenticated = sesi aplikasi; service_role = job/edge function; anon TIDAK (tanpa login).
-- ---------------------------------------------------------------------------
revoke all on public.invoice_billing_display from anon;
grant select on public.invoice_billing_display to authenticated;
grant select on public.invoice_billing_display to service_role;

-- ---------------------------------------------------------------------------
-- LANGKAH 4 — VERIFIKASI (harus sama dengan spek)
-- ---------------------------------------------------------------------------
select
    '4a. empat contoh wajib lulus' as langkah,
    idpel,
    customer_name,
    category,
    status,
    period,
    rptag_pln,
    penalty,
    invoice_total
from public.invoice_billing_display
where idpel in ('535112361405','535110564105','535111257607','535110514175')
  and period like '%202609%'
order by idpel;

select
    '4b. audit massal IRISAN 202609' as langkah,
    count(*)                                                          as jumlah_irisan,
    count(distinct idpel)                                             as pelanggan_unik,
    count(*) filter (where invoice_total is null)                     as null_invoice_total,
    count(*) filter (where invoice_total = 0)                         as nol_invoice_total,
    -- Spek §5/§16: belum lunas WAJIB dua periode; sudah lunas TIDAK BOLEH dianggap irisan aktif.
    count(*) filter (where status = 'UNPAID' and position(',' in period) = 0)   as unpaid_periode_tunggal,
    count(*) filter (where status <> 'UNPAID' and position(',' in period) > 0)  as paid_di_irisan_aktif,
    count(*) filter (where rptag_pln + penalty <> invoice_total)      as tidak_rekonsiliasi,
    count(*) filter (where coalesce(admin_pln,0) <> 0)                as admin_metadata_non_nol,
    coalesce(sum(invoice_total),0)                                    as total_invoice
from public.invoice_billing_display
where category = 'IRISAN' and period like '%202609%';
-- HARUS: null_invoice_total=0, nol_invoice_total=0, unpaid_periode_tunggal=0,
--        paid_di_irisan_aktif=0, tidak_rekonsiliasi=0 (admin_metadata_non_nol informatif,
--        karena admin_pln TIDAK PERNAH dijumlahkan ke invoice_total).

-- Kelengkapan: semua baris (semua kategori) wajib memenuhi rptag_pln + penalty = invoice_total
select
    '4c. rekonsiliasi seluruh baris periode 202609' as langkah,
    count(*)                                                          as total_baris,
    count(*) filter (where rptag_pln + penalty <> invoice_total)      as tidak_rekonsiliasi,
    count(*) filter (where invoice_total is null)                     as null_invoice_total
from public.invoice_billing_display
where period like '%202609%';

-- Segarkan schema cache PostgREST supaya pembacaan via REST langsung aktif.
notify pgrst, 'reload schema';

-- =============================================================================
-- SELESAI. Verifikasi dari sisi aplikasi: panel diagnostik Sinkronisasi -> PERIKSA ULANG,
-- lalu buka pelanggan IRISAN (mis. IIS WARSIATI 535112361405):
--   Status Operasional / Daftar Tagihan / Detail / Cetak Invoice / Preview-Share
--   semuanya harus menampilkan Rp22.767 dan Periode 202608,202609.
-- =============================================================================
