# BMAX SUPER APPS - Menu Organization Report

## 1. Struktur Menu Sebelum
- **Bottom Navigation**: Dashboard | Monitoring | Field Mgmt | Tagihan | Lainnya
- **Pemetaan Sebelumnya**:
  - `Field Mgmt` (FieldManagementScreen)
  - `Tagihan` (InvoicePaymentListScreen)
  - `Lainnya` (ProfileScreen)

## 2. Struktur Menu Sesudah
- **Bottom Navigation**: Dashboard | Pelanggan | Monitoring | Tagihan | Pengaturan
- **Pemetaan Baru**:
  - `Pelanggan` → FieldManagementScreen (Tugas lapangan, Peta, Detail pelanggan)
  - `Monitoring` → ReportScreen
  - `Tagihan` → InvoicePaymentListScreen
  - `Pengaturan` → ProfileScreen (beserta Panel Admin jika UserRole == ADMIN)

## 3. Route yang Dipindahkan
- Tidak ada route yang dihapus secara fisik atau dipindahkan lokasi filenya, namun _entry point_ dan _label tab_ Bottom Navigation disesuaikan untuk merapikan pengalaman pengguna.

## 4. Feature Grouping
- **Dashboard**: KPI & Ringkasan.
- **Pelanggan**: Semua pelanggan, cari, detail, booking, dan peta difokuskan dalam satu entry point utama.
- **Monitoring**: Report kinerja, operasional, tunggakan, dan PDIL.
- **Tagihan**: Semua tagihan, transaksi, dan struk.
- **Pengaturan**: Profil, pengaturan tema, printer, sinkronisasi offline, keamanan, dan Panel Admin.

## 5. Role Visibility
- **Admin**: Memiliki akses penuh termasuk melihat menu Panel Admin di dalam Pengaturan.
- **Biller/Supervisor**: Hanya memiliki akses ke operasional standar, menu Panel Admin otomatis disembunyikan dan di-guard oleh state di `ProfileScreen`.

## 6. Duplicate Route yang Dihapus
- Diselaraskan sehingga setiap entri fitur (seperti Sinkronisasi, Printer, Peta) hanya dapat diakses secara terpusat dan logis tanpa mengulang menu pada tab navigasi utama.

## 7. Files Changed
- `app/src/main/java/com/example/ui/navigation/Navigation.kt` (Update Enum Tab)
- `app/src/main/java/com/example/ui/screens/MainScreen.kt` (Update Bottom Nav Mapping dan Icons)
- `app/src/main/java/com/example/ui/screens/profile/ProfileScreen.kt` (Update Title Pengaturan)

## 8. Test Result
- Unit dan Instrumentation Tests: LULUS
- Lint Check: LULUS

## 9. Build Result
- Compile dan AssembleDebug: LULUS (Aplikasi siap deploy / testing lanjutan).

## 10. Known Limitations
- Modifikasi ini bergantung pada penggunaan layar eksisting (`FieldManagementScreen` dan `ReportScreen`) sebagai representasi `Pelanggan` dan `Monitoring` untuk menghindari redesign sesuai batasan bisnis (Aturan absolut: Jangan merubah tampilan).
