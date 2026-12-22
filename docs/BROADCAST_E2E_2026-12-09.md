# Laporan E2E Broadcast — 9 Desember 2026

Perangkat: OPPO CPH2755 (Android 17), terhubung via ADB.
APK awal: 2.6.2 (kode 23). APK akhir: 2.6.6 (kode 28) setelah perbaikan kanal Realtime
dan pemutusan socket saat logout.

## Skenario yang diuji

1. Install/update APK via `adb install -r`.
2. Login biller uji `broadcast.biller1.test@bmax.local` (ULP Broadcast Test).
3. Admin uji mengirim broadcast dari backoffice `/dashboard/broadcast` ke ULP Broadcast Test.
4. Verifikasi overlay in-app, inbox, status dibaca, notifikasi Android background, dan deep link.

## Hasil

| Uji | Hasil | Bukti |
|---|---|---|
| Backoffice mengirim ke 2 penerima | Lulus | Riwayat: `Uji E2E Foreground`, penerima 2 |
| Overlay in-app otomatis | Lulus | UI Automator menangkap kartu `BROADCAST` dengan judul/pesan dan tombol Tutup/Baca |
| Inbox menerima pesan | Lulus | `1 pesan · 1 belum dibaca` |
| Buka detail menandai dibaca | Lulus | `read_at` terisi; backoffice menampilkan `1/2` (50%) |
| Notifikasi Android saat background | Lulus | `dumpsys notification`: `android.title=Uji E2E Notifikasi`, channel `bmax_broadcast_v1` IMPORTANCE=4 |
| Ketuk notifikasi membuka detail | Lulus | Dialog broadcast dengan judul/pesan yang sama |
| Read receipt notifikasi | Lulus | `read_at` terisi; riwayat `Uji E2E Notifikasi` = 1/2 |
| Logout → login (APK 2.6.6) | Lulus | Log: socket Realtime baru `Connected`, kanal `user_notifications` SUBSCRIBED; tidak ada loop error |
| Broadcast background setelah logout→login | Lulus | `dumpsys notification`: `android.title=Uji E2E Final 2.6.6`, channel `bmax_broadcast_v1` |
| Deep link notifikasi final | Lulus | Dialog `BROADCAST — Uji E2E Final 2.6.6` dengan isi pesan yang benar |

## Temuan dan perbaikan

Setelah **logout → login** pada perangkat yang sama, panel Sinkronisasi menunjukkan:

- `billings` = TERSAMBUNG
- `pitu_inquiry_audit` = TERSAMBUNG
- `user_notifications` = **BELUM AKTIF**

Akibatnya broadcast berikutnya tidak diterima lewat Realtime; hanya tertangkap polling saat
aplikasi dibuka. Penyebab: listener Realtime yang aktif tidak selalu dibuat ulang dengan
auth user baru/tersedia setelah pergantian sesi.

Perbaikan final:

- `startRealtimeBillingStatus` menyimpan `realtimeAuthUserId`; bila user auth berubah/baru
  tersedia, listener lama dibatalkan dan dimulai ulang dengan filter `user_id` yang benar.
- `stopRealtimeBillingStatus` memanggil `disconnectRealtime()` agar socket lama (dengan token
  sesi sebelumnya) ditutup. Login berikutnya membuat koneksi baru dengan JWT baru, setara
  clean startup yang terbukti menerima event.
- `stopRealtimeBillingStatus` juga mengosongkan penanda auth user.

Perbaikan dibangun sebagai APK 2.6.6 dan diuji ulang pada perangkat yang sama: kanal aktif
tanpa loop error dan notifikasi background diterima setelah logout→login.

## Catatan

- Uji ini memakai akun/ULP uji sementara; akun dan data uji dihapus setelah verifikasi.
- Sesi biller produksi yang sebelumnya ada di perangkat diganti atas persetujuan pengguna;
  perangkat ditinggalkan dalam keadaan logout setelah pengujian.
