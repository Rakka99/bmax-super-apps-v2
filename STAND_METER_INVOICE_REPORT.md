# STAND METER PITUCODE PADA INVOICE & CETAK — LAPORAN IMPLEMENTASI

Tanggal: 8 Okt 2026 • Scope: tampilan + cetak invoice (dan pipeline validasi yang menyuplainya)
Prinsip: **Stand Meter adalah INFORMASI METER, bukan komponen finansial.**

---

## 1. Alur data yang sekarang berlaku

```text
PituCode response (data.stand_meter)
        ↓  validator murni (supabase/functions/_shared/pitu-validation.ts)
pitu_inquiry_audit.stand_meter              (fase 65)
        ↓  hanya bila audit VALID (IDPEL + periode cocok & konsisten)
billings.stand_meter                        (fase 65, dijaga trigger)
        ↓
invoice_billing_display.stand_meter         (fase 66, fallback audit VALID terbaru)
        ↓  (aplikasi membaca billings.stand_meter langsung; RPC resolusi untuk fallback)
CustomerEntity.standMeter / PaymentEntity.standMeter
        ↓
Halaman detail pelanggan → Preview invoice → Cetak (ESC/POS teks + PNG/PDF bitmap)
```

Aturan pengamanan yang tetap berlaku sepanjang jalur ini: **nominal tidak pernah disentuh.**
`amount`, `admin_bank`, `penalty`, `status`, `category` tidak berubah karena kehadiran Stand Meter
(dijaga dua lapis: validator TypeScript menolak menulis, dan trigger `trg_bmax_guard_pitu_billing_write`
di database menolak `UPDATE billings` ber-source `PITUCODE` yang mengubah nominal).

---

## 2. Berkas yang diubah / dibuat

**Worker & validasi (server)**
- [pitu-validation.ts](supabase/functions/_shared/pitu-validation.ts) — alias Stand Meter
  (`stand_meter`, `standmeter`, `standMeter`, `meter_stand`, `meter_awal_akhir`) + pembacaan objek
  bersarang `detail`/`data`; baris audit membawa `stand_meter`, `provider_paid`, `provider_period_text`.
- [pitu-validation.test.ts](supabase/functions/_shared/pitu-validation.test.ts) — 38 uji aturan §1–§26.
- [pitu-pln-inquiry/index.ts](supabase/functions/pitu-pln-inquiry/index.ts) — worker inquiry: tulis audit →
  update billing hanya setelah validasi (lewat RPC gerbang).

**Database (idempoten, non-destruktif)**
- [phase_65_pitu_idpel_period_validation.sql](supabase/migrations/phase_65_pitu_idpel_period_validation.sql) —
  kolom `billings.stand_meter` + `pitu_inquiry_audit.stand_meter`, RPC gerbang `bmax_record_pitu_inquiry`,
  trigger penjaga, antrean `pitu_amount_reconciliation`.
- [phase_66_invoice_stand_meter.sql](supabase/migrations/phase_66_invoice_stand_meter.sql) —
  `invoice_billing_display.stand_meter` (COALESCE billings → audit VALID terbaru), view audit
  `security_invoker`, RPC `bmax_resolve_stand_meter` ber-scope.
- [phase66_stand_meter_verification.sql](scripts/phase66_stand_meter_verification.sql) — query verifikasi §13.
- [local_pg_fixture_phase65_66.sql](scripts/local_pg_fixture_phase65_66.sql) + [local_pg_test_phase65_66.sql](scripts/local_pg_test_phase65_66.sql) —
  fixture & 14 skenario pembuktian yang dijalankan di Postgres sungguhan (bisa diulang).

**Android**
- [Entities.kt](app/src/main/java/com/example/data/local/entity/Entities.kt) — `CustomerEntity.standMeter`,
  `PaymentEntity.standMeter`.
- [AppDatabase.kt](app/src/main/java/com/example/data/local/AppDatabase.kt) — Room v9 + `MIGRATION_8_9`.
- [StandMeterDisplay.kt](app/src/main/java/com/example/util/StandMeterDisplay.kt) — prioritas sumber +
  label "Belum tersedia" (satu tempat, dipakai UI dan cetak).
- [OperationalCustomerDto.kt](app/src/main/java/com/example/data/network/OperationalCustomerDto.kt),
  [SupabaseRepository.kt](app/src/main/java/com/example/data/repository/SupabaseRepository.kt) —
  `stand_meter` ikut tersinkron dari `billings`; `resolveStandMeter()` (RPC) untuk fallback.
- [BmaxRepository.kt](app/src/main/java/com/example/data/repository/BmaxRepository.kt) —
  pemetaan ke cache, `resolveStandMeterForCustomer()` (menulis hasil resolusi ke cache agar
  preview = cetak), Stand Meter disalin ke dokumen invoice.
- [CustomerDetailScreen.kt](app/src/main/java/com/example/ui/screens/customer/CustomerDetailScreen.kt) —
  baris **Stand Meter** (monospace) tepat sebelum RINCIAN TAGIHAN.
- [InvoicePreviewScreen.kt](app/src/main/java/com/example/ui/screens/payment/InvoicePreviewScreen.kt) —
  baris Stand Meter pada kartu INFORMASI PELANGGAN + dokumen pratinjau membawa `standMeter` dari
  pelanggan, sehingga pratinjau, PNG/PDF, dan cetak memakai angka yang sama.
- [ReceiptScreen.kt](app/src/main/java/com/example/ui/screens/payment/ReceiptScreen.kt) — struk pelunasan:
  nilai pembayaran dulu, lalu cache pelanggan untuk baris lama yang belum menyimpannya.
- [InvoiceRenderer.kt](app/src/main/java/com/example/ui/screens/payment/InvoiceRenderer.kt) — baris
  `STAND METER` pada jalur **teks ESC/POS** dan **bitmap (PNG/PDF)**, sebelum RP TAG PLN.
- [InvoiceHistoryScreen.kt](app/src/main/java/com/example/ui/screens/payment/InvoiceHistoryScreen.kt) —
  dokumen riwayat ikut membawa Stand Meter.
- [StandMeterInvoiceTest.kt](app/src/test/java/com/example/StandMeterInvoiceTest.kt) — 10 uji baru.
- [ReceiptTextContractTest.kt](app/src/test/java/com/example/ReceiptTextContractTest.kt) — kontrak struk
  diperbarui (lihat §5).

---

## 3. Mapping Acceptance Criteria

| AC | Cara dipenuhi | Bukti |
|---|---|---|
| AC-01 parse `data.stand_meter` | alias + objek bersarang `detail` di validator | uji "AC-01: Stand Meter dibaca dari semua alias field provider", "…objek bersarang `detail`" |
| AC-02 tersimpan di `pitu_inquiry_audit` | baris audit membawa `stand_meter` (hanya bila valid) | uji "§15 audit row…", migrasi fase 65/66 |
| AC-03 tersedia di `invoice_billing_display` | kolom `stand_meter` COALESCE billings → audit VALID terbaru | fase 66 + skrip verifikasi §13 |
| AC-04 `InvoiceDisplayDto` membaca `stand_meter` | `OperationalCustomerDto.stand_meter` → `CustomerEntity.standMeter` | kompilasi + uji pemetaan tidak mengubah nominal |
| AC-05 halaman invoice menampilkan nilai | baris Stand Meter (monospace) di detail & preview | uji "struk mencetak Stand Meter sebelum RP TAG PLN", 326 uji hijau |
| AC-06 cetak menampilkan Stand Meter | jalur teks + bitmap, sebelum RP TAG PLN | uji kontrak struk (posisi + nilai) |
| AC-07…AC-11 nominal/admin/denda/status/kategori tidak berubah | Stand Meter tidak masuk rumus apa pun; trigger DB menolak perubahan nominal ber-source `PITUCODE` | uji "stand meter tidak mengubah total invoice pelanggan", "…status dan kategori", "struk dengan dan tanpa Stand Meter punya nominal identik" |
| AC-12 berlaku semua pelanggan | tidak ada IDPEL hardcoded; nilai mengalir per baris billing/audit | grep + uji berbasis nilai provider (`00004055-00004097`) |
| AC-13 tanpa Stand Meter → "Belum tersedia" | `StandMeterDisplay.value()` | uji "tanpa sumber apa pun hasilnya belum tersedia", "struk menampilkan Belum tersedia bila Stand Meter kosong" |
| AC-14 tidak crash saat null | semua jalur memakai helper yang mengubah null/kosong → label | uji null + `""` + `"   "` |
| AC-15 formula RPTAG tidak berubah | tidak ada perubahan pada `TagihanCalculator`/`resolveBillingAmount` | 326 uji (termasuk seluruh uji nominal lama) hijau |

---

## 4. Hasil verifikasi yang dijalankan

| Pemeriksaan | Hasil |
|---|---|
| Uji validator TypeScript (`node --test`) | **38 uji, 0 gagal** |
| Uji unit Android (`:app:testDebugUnitTest`) | **326 uji, 0 gagal, 0 error, 0 skipped** |
| Build debug (`:app:assembleDebug`) | **BUILD SUCCESSFUL in 12m 2s**, `EXIT=0` — dijalankan ulang setelah perbaikan jalur dokumen pratinjau & struk pelunasan |
| APK | `app/build/outputs/apk/debug/app-debug.apk`, sha256 `d82caa2ad0968dcf…` — tidak ada berkas `src/main` yang lebih baru dari APK |
| Uji khusus Stand Meter | `StandMeterInvoiceTest` 10/10 hijau; `ReceiptTextContractTest` 5/5 hijau |
| **Eksekusi migrasi di Postgres sungguhan** | **fase 65 dan 66 `EXIT=0`** di PostgreSQL 18.6 (WSL Ubuntu) |
| **14 skenario perilaku database** | **14/14 PASS** — lihat [phase65_66_postgres_run.txt](evidence/phase65_66_postgres_run.txt) |
| **Query laporan Stand Meter per pelanggan** | **`EXIT=0`** di PostgreSQL 18.6 — membedakan sumber `BILLING` vs `NONE` untuk dua pelanggan pada periode berjalan tanpa menggeser nominal; bukti [phase65_66_local_report_run.txt](evidence/phase65_66_local_report_run.txt) |
| **Runner penerapan produksi** ([apply_phase65_66.sh](scripts/apply_phase65_66.sh)) | Mode `all` dijalankan **utuh terhadap database lokal**: fase 65 OK → fase 66 OK (dijalankan dua kali → idempoten) → cek objek `t` semua + `{security_invoker=true}` → laporan per pelanggan → `EXIT=0`; bukti [phase65_66_runner_local_all_mode.txt](evidence/phase65_66_runner_local_all_mode.txt) |
| Runner tanpa kredensial | berhenti bersih `EXIT=2` dengan pesan tindakan, tanpa membocorkan apa pun |

Rincian 14 skenario yang lulus di database sungguhan:

| # | Skenario | Bukti |
|---|---|---|
| S1 | VALID (IDPEL + periode cocok) | `stand_meter=00004055-00004097`, status `UNPAID`, source `PITUCODE`, `amount=17848 admin=8900 denda=0 kategori=IRISAN`, audit `VALID` |
| S2 | INVALID_IDPEL | audit `INVALID_IDPEL` tercatat; billing tetap `source=PIPELINE`, `stand_meter=NULL`, `update={}` |
| S3 | INVALID_PERIOD (periode lain) | billing periode target tidak berubah |
| S4 | AMOUNT_MISMATCH | antrean reconciliation: `bmax=55555 provider=55556 selisih=1 status=PENDING`, `billings.amount` tetap 55555 |
| S5 | Trigger tanpa audit VALID | `PITU_UNVALIDATED_BILLING_UPDATE: IDPEL=535110562205 PERIOD=202610 tanpa audit VALID` |
| S6 | Trigger ubah nominal | `PITU_NOMINAL_WRITE_FORBIDDEN`, `amount` tetap 17848 |
| S7 | resolve prioritas BILLING | `source=BILLING` |
| S8 | resolve prioritas AUDIT | billing dikosongkan → `source=AUDIT`, nilai dari audit |
| S9 | resolve periode lain | `stand_meter=NULL source=NONE` |
| S10 | scope biller lain | biller B → `NULL/NONE` |
| S11 | view `invoice_billing_display` | `stand_meter` dari audit; `rptag=17848 admin=8900 denda=0 total=26748`; kategori/status tetap |
| S12 | view audit | `reloptions=security_invoker=true` |
| S13 | AC-AMOUNT-01 | `0 baris berubah dari 2` pada amount/admin/denda/kategori/status |
| S14 | peran `anon` | `PERMISSION DENIED` pada RPC gerbang |

Cara mengulang (PowerShell/bash, Postgres lokal atau WSL): jalankan
[local_pg_fixture_phase65_66.sql](scripts/local_pg_fixture_phase65_66.sql) → fase 65 → fase 66 →
[local_pg_test_phase65_66.sql](scripts/local_pg_test_phase65_66.sql); tabel `pg_test_results`
menampilkan PASS/FAIL per skenario.

---

## 5. Satu kontrak lama yang sengaja diubah

`ReceiptTextContractTest` sebelumnya berbunyi:

```kotlin
// STAND METER dihapus dari struk — baris tidak boleh ada lagi.
assertFalse(lines.any { it.startsWith("STAND METER") })
```

Perubahan ini **diminta oleh spec baru** (§7: Stand Meter WAJIB ikut tercetak) dan alasan penghapusan
lama tetap dihormati: yang dilarang adalah nilai meter **karangan**. Kontrak baru menegaskan:

- baris `STAND METER` ada, berada **setelah BL/TH dan sebelum RP TAG PLN**;
- isinya **nilai provider** atau **"Belum tersedia"** — tidak pernah `null`/kosong;
- nominal (`RP TAG PLN`, `DENDA`, `TOTAL BAYAR`) tidak berubah oleh kehadiran baris itu.

Tidak ada asersi lain yang dilonggarkan (lebar kolom, urutan baris, header, pesan penutup, marker QR
tetap diuji seperti sebelumnya).

---

## 6. Cara menerapkan (urutan yang disarankan)

1. Jalankan **fase 65** → **fase 66** — otomatis lewat [apply_phase65_66.sh](scripts/apply_phase65_66.sh)
   (atau tempel manual di SQL Editor; keduanya idempoten).
2. Set secret server: `PITUCODE_INQUIRY_URL`, `PITUCODE_API_KEY` (opsional `PITUCODE_TIMEOUT_MS`).
3. Deploy edge function `pitu-pln-inquiry` (butuh akses jaringan ke endpoint PituCode).
4. Pasang APK baru; buka pelanggan → invoice → cetak, lalu jalankan
   [phase66_stand_meter_verification.sql](scripts/phase66_stand_meter_verification.sql).

---

## 7. Status proyek produksi (diperiksa langsung, 9 Okt 2026)

Proyek yang melayani aplikasi: `pcvzfthpbytrydsvrhtg` (cocok dengan `SUPABASE_URL` di `.env`).
Probe read-only ke PostgREST proyek itu menunjukkan **fase 65 dan 66 belum terpasang**:

| Objek | Respons server | Arti |
|---|---|---|
| `pitu_inquiry_audit` | `401 42501 permission denied for table` | ada (tabel lama; anon tidak berhak) |
| `billings` | `401 42501 permission denied for table` | ada |
| `pitu_amount_reconciliation` | `404 PGRST205 … not in the schema cache` | **belum ada** |
| `bmax_latest_valid_audit` | `404 PGRST205` | **belum ada** |
| `bmax_resolve_stand_meter` | `404 PGRST202 … no matches` | **belum ada** |
| `bmax_record_pitu_inquiry` | `404 PGRST202` | **belum ada** |
| `bmax_record_pitu_amount_mismatch` | `404 PGRST202` | **belum ada** |

Pembedanya sama dengan yang dipakai [PANDUAN_SQL_PHASE_54_60_61.md](PANDUAN_SQL_PHASE_54_60_61.md):
`401/42501` = objek ada tetapi hak kurang; `404 PGRST202/205` = objek tidak ada.

**Kenapa belum saya terapkan sendiri:** workspace hanya memuat *publishable/anon key* (`.env`,
`local.properties`). Kunci itu tidak bisa menjalankan DDL maupun membaca `customers` (terbukti
`42501`), dan repo tidak menyimpan DB password, `service_role`, atau personal access token —
gate keamanan repo ([phase34-ci-gate.sh](scripts/phase34-ci-gate.sh),
[verify-source.sh](scripts/verify-source.sh)) justru melarang `service_role` berada di kode.
Jadi penerapan menunggu kredensial server-side dari pemilik proyek.

Siap dijalankan begitu kredensial tersedia (tambahkan satu baris ke `.env`, yang sudah gitignored):

```bash
SUPABASE_DB_URL=postgresql://postgres.<ref>:<password>@<host>:5432/postgres
# atau: SUPABASE_ACCESS_TOKEN=sbp_...

scripts/apply_phase65_66.sh all   # apply 65 → 66 → cek objek → laporan per pelanggan
```

---

## 8. Keterbatasan jujur (belum diverifikasi)

- **Belum diterapkan di proyek Supabase produksi**: fase 65/66 terbukti jalan di PostgreSQL 18.6 lokal
  (14/14 skenario PASS + laporan per pelanggan), tetapi instance yang melayani aplikasi belum
  tersentuh — statusnya diperiksa langsung dan dilaporkan di §7. Perbedaan versi/ekstensi/RLS
  produksi tetap perlu diperhatikan saat menerapkan.
- **Bukan pengujian beban**: fixture memakai 2 pelanggan; performa view lateral pada ribuan baris
  belum diukur di lingkungan produksi.
- **Endpoint PituCode belum dikonfigurasi**: bentuk permintaan worker memakai kontrak respons yang
  disebut aturan (`nomor_id_pelanggan`, `periode_tagihan`); URL/kredensial diisi lewat secret, sehingga
  perbedaan penamaan field di sisi permintaan tidak memerlukan perubahan kode.
- **Uji perangkat (E2E Android) belum dijalankan** pada sesi ini: nilai Stand Meter di layar dan di
  kertas belum difoto; yang sudah terbukti adalah kontrak teks struk + kompilasi/uji unit penuh.
- `invoice_billing_display` tetap **tidak dipakai aplikasi** (jalur itu dihapus sejak audit 1 Okt karena
  masalah GRANT); aplikasi membaca `billings.stand_meter` + RPC resolusi. Kolom `stand_meter` di view
  disediakan agar kontrak §4/§13 spec terpenuhi untuk konsumen server/reporting.
