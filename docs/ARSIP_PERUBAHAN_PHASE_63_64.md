# 📦 ARSIP PERUBAHAN — PHASE 63 & 64
**Bmax SuperApps V2 • Proyek Supabase `pcvzfthpbytrydsvrhtg` • 25 Sep 2026**
Status: **SELESAI & TERVERIFIKASI END-TO-END** (SQL dieksekusi di server, APK terpasang di device CPH2755/ed2ec207)

---

## BAGIAN 1 — PHASE 63: KATEGORI IRISAN

### 1.1 Latar masalah
- View `invoice_billing_display` ada di server tetapi **tanpa GRANT** → aplikasi selalu gagal baca (42501) → Android menghitung sendiri dari `billings` → IRISAN tampil **Rp19.767** tanpa denda tunggakan, periode hanya `202609`.
- Seharusnya (konsisten PLN Mobile): **Rp22.767** dengan periode `202608,202609`.

### 1.2 Formula IRISAN final (customer-facing)
```
IRISAN AKTIF  = kategori IRISAN AND periode berjalan UNPAID AND periode sebelumnya (idpel sama) UNPAID
invoice_total = total_amount periode berjalan + penalty periode sebelumnya   (dihitung SEKALI)
rptag_pln     = total_amount periode berjalan
penalty       = penalty periode sebelumnya
period        = "<prev>,<berjalan>"  →  202608,202609
admin_pln     = admin_bank → METADATA SAJA, tidak pernah dijumlahkan
Tanpa hardcode Rp5.000. Kategori lain TIDAK BERUBAH
(PREVENTIF: amount; KOREKTIF: total_amount = amount + penalty).
```

### 1.3 Perubahan backend — `supabase/migrations/phase_63_irisan_invoice_display.sql`
1. **LANGKAH 1** audit read-only (sidik jari + kandidat IRISAN).
2. **LANGKAH 2** buat ulang view via `invoice_billing_display_new` → drop lama → rename; `security_invoker = true` (RLS `billings`/`customers` tetap berlaku); join prev-periode via `to_char(to_date(period,'YYYYMM') - interval '1 month','YYYYMM')`.
3. **LANGKAH 3** `GRANT SELECT` → `authenticated` + `service_role`; revoke `anon`.
4. **LANGKAH 4** verifikasi 4a/4b/4c + `NOTIFY pgrst, 'reload schema'`.
> Catatan perbaikan kecil saat eksekusi: baris 4b `position(',')` → `position(',' in period)`.

### 1.4 Perubahan Android (Kotlin)
| File | Perubahan |
|---|---|
| `data/repository/SupabaseRepository.kt` | DTO kanonik `InvoiceBillingDto` (12 kolom); `fetchInvoiceBillingDisplay()` (filter IRISAN, klien-filter periode berjalan, catch → emptyMap + log `BMAX-IRISAN`); injeksi di `buildOperationalDto`/`toOperationalDto`; 2 call site (fetch operasional & daftar billing) |
| `data/network/OperationalCustomerDto.kt` | + `invoice_total`; `totalTagihan` = backend menang bila >0 |
| `data/local/entity/Entities.kt` | + kolom `invoiceTotal`; `totalTagihan` = kanonik → fallback RPTAG+denda |
| `data/local/AppDatabase.kt` | **Migrasi Room v6→v7** + backfill IRISAN (`billAmount+penaltyAmount` utk baris IRISAN periode ber-koma) — angka benar seketika |
| `data/repository/BmaxRepository.kt` | `toLocalEntity()` simpan `invoiceTotal`; **`isCustomerInScope`**: periode gabungan `202608,202609` dianggap in-scope bila periode aktif anggota daftar (5 IRISAN kembali ke daftar tugas: 185 → 190) |
| `ui/screens/payment/InvoicePaymentListScreen.kt`, `InvoicePreviewScreen.kt`, `InvoiceHistoryScreen.kt`, `PaymentScreen.kt`, `InvoiceEntryScreen.kt` | Total dokumen dari `totalTagihan` kanonik; penomoran invoice seragam pakai periode berjalan `split(',').last()` (5 titik) |
| `data/network/BillDto.kt` | + `invoice_total` opsional; `totalTagihan` ikut kontrak "backend menang" (menghapus jalur recompute laten) |
| `app/src/test/java/com/example/IrisanInvoiceTotalTest.kt` | **10 test pengunci** (4 spek, IIS detail, regresi kategori lain, fallback nol, anti-double penalty, admin tak ikut, tanpa hardcode 5000, model kanonik, entity Room kanonik, saldo RPTAG) |

### 1.5 Hasil audit massal (uncapped, Content-Range terverifikasi)
- UNPAID 202609 = **202** (KOREKTIF 197, IRISAN 5); UNPAID 202608 = 252
- IRISAN aktif **5/5** (semua punya prev UNPAID); 0 tanpa prev; 0 `invoice_total` NULL; 0 nol
- Invariant `total_amount = amount + penalty`: **0 pelanggaran**
- Pasca-phase_63 (REST 200): IIS **19.767+3.000=22.767**, ATANG **26.493**, HERIE **34.919**, SOPIAN **403.108** — semua `202608,202609`, `admin_pln=0`; baris KOREKTIF identik (mis. 8.499+3.000=11.499)

### 1.6 Hasil E2E device (IIS WARSIATI • 535112361405)
| Layar | Hasil |
|---|---|
| Status Operasional | Kartu **Rp 22.767 • UNPAID**; chip **Irisan (5)**; daftar 190 tugas |
| Detail Penugasan Irisan | **Periode `202608,202609`**, **Total Rp 22.767**, Belum Lunas, RBM SAAKKGB, tempo 2026-09-20 |
| Cetak Invoice → chip Irisan | **INV/PLN/202609/361405** • Periode **202608,202609** • **Rp 22.767** (HERIE Rp 34.919) |
| Preview/Share | Satu model dokumen (PNG/PDF/WhatsApp identik) |
Bukti: `evidence/dashboard_20260925_2000.png`, `evidence/cetak_invoice_irisan.png`, `evidence/cetak_invoice_preview_iis.png`

---

## BAGIAN 2 — PHASE 64: RANKING BILLER (menuntaskan phase_54/61/62)

### 2.1 Diagnosis terverifikasi REST (sebelum)
| Objek | Status | Arti |
|---|---|---|
| RPC `app_get_biller_ranking` | 42501 permission denied for view `biller_ranking` | Fungsi ADA; GRANT view kurang |
| RPC `app_get_my_biller_rank` | 404 PGRST202 | Fungsi BELUM ADA |
| View `biller_ranking` | 42501 | Objek ada |

### 2.2 Perubahan backend — `supabase/migrations/phase_64_biller_ranking_server_fix.sql`
1. **LANGKAH 1** audit state (relkind, hak per role, keberadaan 3 fungsi dependensi).
2. **LANGKAH 2** `GRANT SELECT ON biller_ranking TO authenticated, service_role` (revoke anon; bekerja utk view & matview).
3. **LANGKAH 3** `CREATE OR REPLACE FUNCTION app_get_my_biller_rank(text)` — `language sql stable security definer set search_path=public`; hanya baris agregat milik pemanggil (`current_profile_biller_id()` / `profiles.biller_id`); ranking: payment-rate desc → paid desc → biller_id asc; return persis kontrak `MyBillerRankDto`; `GRANT EXECUTE` authenticated+service_role, revoke anon/public.
4. **LANGKAH 4** uji panggil kedua RPC (202609) + matriks hak + **`NOTIFY pgrst, 'reload schema'`** (menghapus PGRST202 seketika).
> Tanpa UPDATE/DDL tabel; RLS, saldo, IRISAN, autentikasi tidak tersentuh.

### 2.3 Hasil verifikasi (sesudah)
**REST (sesi authenticated):**
- `app_get_biller_ranking` → **200 OK**: rank 9, 1285 tagihan (1095 PAID/190 UNPAID), rate 85.21%, unpaid **25.590.169** = saldo dashboard
- `app_get_my_biller_rank` → **200 OK**: **rank 9 dari 106 biller**, angka identik

**Device:**
- Dashboard: badge **#9**, "Peringkat 9 dari 106 biller periode ini", Tagihan Lunas 1095/1285, Rp 180.070.116, leaderboard Wilayah (UP3) tampil
- Panel **DIAGNOSTIK BACKEND**: **5/5 pemeriksaan OK** (KPI ✓, Ranking biller RPC ✓, Peringkat saya ✓, Denyut nadi ✓, Realtime ✓)
Bukti: `evidence/diagnostik_5_per_5.png`, `evidence/peringkat_saya_rank9.png`

---

## BAGIAN 3 — REGRESI & JAMINAN
- **Unit test**: 185 test, 0 gagal (`BUILD SUCCESSFUL`).
- **Build**: `clean assembleDebug` SUCCESS → APK ~29 MB → install Success → 0 crash; migrasi Room v7 mulus.
- **Saldo dashboard**: tetap `SUM(amount)` snapshot UNPAID — label layar "RP TAG PLN saja • tanpa admin & denda" (Rp 25.590.169; total pelanggan 1.281). Komposisi 1078/203 → 1091/189+ murni pergerakan bisnis (pembayaran LIVE terus masuk).
- **KOREKTIF/PREVENTIF**: formula tidak berubah; tidak ada UPDATE kolom `billings`.
- **Tidak tersentuh**: RBM, round-robin, SAKOTAG/SAKOTAB, DDTN, autentikasi, RLS, Edge Function.

## BAGIAN 4 — PANDUAN EKSEKUSI (riwayat; keduanya SUDAH dijalankan)
1. SQL Editor proyek `pcvzfthpbytrydsvrhtg` → salin **seluruh** file migrasi → Run (idempotent, boleh diulang).
2. phase_63 → cek 4a (4 contoh: 22767/26493/34919/403108, periode `202608,202609`), 4b & 4c (semua = 0).
3. phase_64 → notice LANGKAH 2/3 OK; Uji 1 = leaderboard; Uji 2 boleh 0 baris dari dashboard (normal); 4c = true/true.
4. Aplikasi: Sinkronisasi → PERIKSA ULANG → harus 5/5; PERINGKAT SAYA terisi.
5. Bila view `biller_ranking`/`invoice_billing_display` suatu saat dibuat ulang dari luar, **GRANT ikut hilang** — jalankan ulang LANGKAH 2 masing-masing file.

## BAGIAN 5 — DAFTAR BERKAS
- `supabase/migrations/phase_63_irisan_invoice_display.sql`
- `supabase/migrations/phase_64_biller_ranking_server_fix.sql`
- `evidence/`: dashboard_20260925_2000.png · cetak_invoice_irisan.png · cetak_invoice_preview_iis.png · diagnostik_5_per_5.png · peringkat_saya_rank9.png
