# Audit Inquiry & Billing — Username Prioritas (202612)

Snapshot read-only 10 Desember 2026 sekitar 10:54 UTC. Scope **hanya username prioritas**
(26 lane 53511 + 43 lane 53517) yang diambil dari metadata job `PITU_PLN_STATUS` terbaru.
Tidak ada data produksi yang diubah.

## 1. Kesehatan lane inquiry

| Lane | Job 24 jam | Bersih | With errors | Failed | Avg runtime | Max runtime |
|---|---:|---:|---:|---:|---:|---:|
| 53511 Sumedang Kota | 1.314 | 1.257 (95,7%) | 23 | 34 | 20,6 dtk | 25,5 dtk |
| 53517 Tanjung Sari | 1.364 | 1.321 (96,8%) | 28 | 15 | 21,0 dtk | 25,4 dtk |

- Job berjalan bergantian tiap ~20 detik per lane; tidak ada job `RUNNING` macet.
- Job `FAILED` adalah stale heartbeat (`max_job_runtime_ms=35000`) yang ditandai scheduler
  pada menit ke-3; job berikutnya pulih. Bukan error logika lane.
- Beberapa timeout/HTTP 502 provider terjadi 07:05–07:48 UTC dan pulih; setelah itu bersih.
- Retry queue 202612: **1.308 DONE, 3 PENDING, 0 DEAD**. Tiga PENDING =
  `PROVIDER_BILLING_ID_BLOCKED` lane 53517, retry 11 Des.

## 2. Cakupan billing & inquiry prioritas

| Lane | Biller | Pelanggan aktif | Billing 202612 | Unpaid | RPTAG | Audit 202612 | Billing belum inquiry |
|---|---:|---:|---:|---:|---:|---:|---:|
| 53511 | 26 | 35.741 | 35.347 | 24.644 | 3.394.334.115 | 35.736 | **0** |
| 53517 | 43 | 52.422 | 51.697 | 37.904 | 5.729.456.849 | 52.422 | **0** |
| **Total** | **69** | **88.163** | **87.044** | **62.548** | **9.123.790.964** | **88.158** | **0** |

- **Tidak ada billing prioritas yang belum diinquiry.**
- Audit terbaru semua biller prioritas berada dalam ±0,1 jam dari snapshot; tidak ada
  biller prioritas yang audit terakhirnya >6 jam.
- Pelanggan aktif tanpa billing 202612: **1.119**
  - 1.113 sudah diaudit (missing-billing lane),
  - **6 belum diaudit** (daftar di bawah).
- Audit error 202612: 671 (386 lane 53511, 285 lane 53517), semuanya respons bisnis
  provider HTTP 200: `BILL_NOT_AVAILABLE` 449, `BILLING_ID_BLOCKED` 196,
  `HTTP_200` 20, `IAK_CODE_09` 4, `REQUEST_TIMEOUT` 2. Tidak ada HTTP 429/5xx.

## 3. Enam pelanggan prioritas belum billing & belum audit

| Lane | Biller | IDPEL | Nama | Billing terakhir |
|---|---|---|---|---:|
| 53511 | 53511.bangbang.w | 535110931351 | ENAH | 202610 |
| 53511 | 53511.bangbang.w | 535111909203 | TJAHYAR | 202609 |
| 53511 | 53511.ceppytaufik | 535111028975 | WAWAN | 202609 |
| 53511 | 53511.dadanwijaya | 535111130102 | APAY | 202608 |
| 53511 | 53511.dadanwijaya | 535111130185 | TAHRUP | 202609 |
| 53511 | 53511.dadanwijaya | 535111683008 | IROS ROSILAH | 202608 |

Tidak ada di `pitu_prepaid_blocklist`; pelanggan aktif tetapi tidak punya billing 202612
dan belum masuk audit. Perlu query manual ke provider atau review status pelanggan.

## 4. Anomali billing prioritas

### 53517.ryan
- 1.302 pelanggan aktif, 871 billing 202612, 1.302 audit.
- **431 pelanggan tanpa billing 202612**, 430 di antaranya punya billing 202611
  (`period_months=4`).
- Provider mengembalikan periode consolidated lama:
  - 425 baris `MEI 2026 - AGU 2026 (4 Bulan)`
  - 2 baris `JUN 2026 - SEP 2026 (4 Bulan)`
  - 2 error (`BILLING_ID_BLOCKED`, `IAK_CODE_09`)
- Artinya bukan inquiry yang gagal, tetapi billing 202612 untuk grup consolidated ini
  belum/tidak terbentuk. Perlu review aturan consolidated/4 bulan dan konfirmasi provider.

### Anomali kecil lain
- Banyak biller prioritas memiliki 1–35 pelanggan aktif tanpa billing 202612; audit
  terakhir mereka ada dan sebagian besar berstatus `BILL_NOT_AVAILABLE` /
  `BILLING_ID_BLOCKED` / `PERIOD_MISMATCH`.
- Integritas billing prioritas: 4.064 baris `PAID` dengan amount NULL dan
  `nominal_status=UNAVAILABLE` (PAID_NO_AMOUNT, bukan nominal negatif/0);
  0 UNPAID amount 0; 0 amount negatif; 0 penalty pada RPTAG.

## 5. Kesimpulan

1. Lane 53511 dan 53517 **berjalan cepat dan sehat**; semua billing prioritas sudah
   diinquiry. Error yang tersisa adalah respons bisnis provider, bukan lane macet.
2. Data billing prioritas perlu perhatian pada:
   - 6 pelanggan belum billing & belum audit;
   - 431 pelanggan `53517.ryan` dengan consolidated period lama;
   - 1.113 pelanggan tanpa billing 202612 yang sudah diaudit (missing billing).
3. Tidak ada perubahan data produksi dalam audit ini.

## 6. Bukti

- `.work/priority-audit-202612.csv` — 69 username prioritas, lengkap dengan jumlah
  pelanggan, billing, audit, error, dan gap.
- `.work/priority-inquiry-audit.sql`, `.work/priority-unbilled-detail.sql`,
  `.work/priority-missing-exact.sql`.
