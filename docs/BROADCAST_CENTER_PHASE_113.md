# Broadcast Center (Phase 113)

Status: implemented — migration applied to production, backoffice deployed, Android release 2.6.6 built and E2E verified.

## Tujuan

Pesan resmi dari backoffice ke aplikasi Biller:

- ADMIN/SUPERVISOR hanya dapat mengirim ke **username prioritas** pada ULP-nya sendiri:
  - Sumedang Kota: 24 username prioritas;
  - Tanjung Sari: 43 username prioritas.
- ADMIN dengan ULP Sumedang Kota juga dapat mengirim ke semua 67 username prioritas
  (24 Sumedang + 43 Tanjung Sari), bukan seluruh biller di database.
- ADMIN global tanpa ULP tidak dapat mengirim.
- Biller menerima kartu mengambang in-app (pesan berjalan/marquee), notifikasi Android
  heads-up saat aplikasi di latar belakang, dan inbox broadcast.
- Isolasi ULP ditegakkan server-side (RPC + RLS); tidak ada penerima lintas ULP untuk
  broadcast ULP-scope.

## Database

Migrasi: `supabase/migrations/phase_113_broadcast_center.sql`

Objek:

| Objek | Fungsi |
|---|---|
| `public.broadcasts` | Header broadcast: judul, pesan, scope, ULP target, pengirim, jumlah penerima, waktu. |
| `public.broadcast_priority_billers` | Daftar username target prioritas: 24 Sumedang Kota + 43 Tanjung Sari (phase_114). |
| `public.user_notifications` | Baris penerima (`type='BROADCAST'`, `entity_type='broadcast'`, `entity_id=broadcasts.id`). |
| `public.backoffice_broadcast_audience(text)` | Menghitung audiens + hak all-ULP. |
| `public.backoffice_send_broadcast(text,text,text)` | Validasi role/ULP/rate-limit, fan-out penerima, audit, dalam satu transaksi. |
| `public.backoffice_list_broadcasts(int,int)` | Riwayat + jumlah penerima/dibaca; scope ULP sendiri + ALL. |

Aturan penting:

- `broadcasts` tidak dapat diakses langsung client (revoke semua dari `anon`/`authenticated`);
  hanya lewat RPC `SECURITY DEFINER`.
- Hak ALL_BILLERS: role ADMIN dan ULP pengirim berkode `SUMEDANG-KOTA`.
- Rate limit: satu broadcast per 30 detik per pengirim, diserialisasi dengan
  `pg_advisory_xact_lock` agar dua permintaan bersamaan tidak lolos.
- Audit: `BROADCAST_SENT` berisi scope + jumlah penerima; isi pesan tidak diduplikasi ke audit.
- Penerima = profile role `BILLER` yang `biller_id`/`username` cocok dengan
  `broadcast_priority_billers` aktif. Status `profiles.active` tidak mengubah daftar target
  prioritas; baris notifikasi untuk akun nonaktif tetap tersimpan sampai akun diaktifkan.
- Audience 202612: 24 (ULP Sumedang), 43 (ULP Tanjung), 67 (ALL_BILLERS).

## Backoffice

- Menu `Broadcast` (`backoffice/lib/features.ts`), grup ORGANISASI (ADMIN) / TIM (SUPERVISOR).
- Halaman `/dashboard/broadcast`:
  - form judul/pesan, target ULP sendiri (default), opsi semua ULP hanya untuk Admin Sumedang Kota;
  - jumlah penerima dari RPC audiens;
  - konfirmasi sebelum kirim;
  - riwayat dengan jumlah penerima, jumlah dibaca, persentase, dan pagination.
- Server action `backoffice/app/dashboard/broadcast/actions.ts` memetakan error RPC ke pesan UI.

## Android

- `BroadcastNotifier` (`app/src/main/java/com/example/util/BroadcastNotifier.kt`)
  - channel `bmax_broadcast_v1`, IMPORTANCE_HIGH, suara + getar + badge;
  - id notifikasi deterministik, dedup 10 menit;
  - PendingIntent membawa `broadcastId` + `notificationId` untuk deep link inbox.
- `BmaxRepository`
  - `broadcastNotices: StateFlow<List<BroadcastNotice>>` untuk overlay;
  - `handleRealtimeNotification` menangani `type='BROADCAST'` (foreground → overlay,
    background → notifikasi Android);
  - `refreshNotificationsFromBackend` menjadi fallback polling: hanya broadcast baru
    (belum ada di Room) dan berusia ≤24 jam, maksimal 3 per siklus;
  - `broadcastInbox` + `unreadBroadcastCount` dari Room.
- `BroadcastOverlayHost` di root navigasi (`BroadcastOverlayHost.kt`): slide/fade, glass card
  border gradient, marquee, auto-dismiss 12 detik, tombol Baca/Tutup.
- `BroadcastInboxScreen` (`ui/screens/broadcast/`): daftar pesan, detail dialog, tandai
  `read_at`; deep link dari notifikasi.
- Dashboard: lonceng broadcast dengan badge jumlah belum dibaca.
- `BackendKeepAliveWorker`: memanggil `refreshNotificationsFromBackend()` setiap siklus sebagai
  jaring pengaman bila Realtime beku.

Batasan fase 1: bila aplikasi di-force-stop atau foreground service dihentikan OS, pesan
instan belum dijamin. FCM adalah fase 2 bila jaminan saat aplikasi benar-benar mati dibutuhkan.

## Bukti pengujian

- SQL produksi (transaksi rollback): ULP test 2 penerima; Supervisor 2 penerima;
  Admin Tanjung ditolak ALL; Admin Sumedang ALL 108 penerima; Biller ditolak;
  read_count=1 setelah biller menandai dibaca; Admin Tanjung tidak melihat broadcast ULP lain.
- Backoffice: `npm run typecheck`, `npm run build`, 56 tes Vitest lulus
  (termasuk mapping audiens/riwayat dan persentase dibaca).
- Android: seluruh `testDebugUnitTest` lulus; tes khusus broadcast mencakup:
  - id notifikasi deterministik, dedup, channel HIGH;
  - intent deep link membawa id broadcast/notifikasi;
  - antrean overlay dedup dan dibatasi;
  - foreground → overlay, background → notifikasi Android.
- Smoke test produksi: halaman broadcast tampil untuk Admin ULP (hanya target ULP) dan
  Admin Sumedang Kota (opsi semua ULP, 108 biller). Tidak ada error console.
- E2E perangkat fisik CPH2755 (Android 17), APK 2.6.2:
  - Login biller uji, kirim dari backoffice ke ULP uji (2 penerima).
  - Overlay in-app muncul otomatis (diverifikasi via UI Automator): judul, pesan, tombol
    Tutup/Baca.
  - Pesan masuk inbox; membuka detail menandai `read_at`; backoffice menampilkan 1/2 (50%).
  - Aplikasi di latar belakang: notifikasi Android `Uji E2E Notifikasi` terbit di shade
    (channel `bmax_broadcast_v1`, IMPORTANCE=4) dengan judul/isi yang benar.
  - Ketukan notifikasi membuka inbox/detail pesan yang sama.
  - Ditemukan bug: setelah logout→login, kanal Realtime `user_notifications` tidak aktif
    atau tetap SUBSCRIBED dengan otorisasi sesi lama. Perbaikan final:
    `startRealtimeBillingStatus` melacak auth user kanal dan me-restart listener bila user
    berubah, serta logout memutus socket Realtime (`disconnectRealtime`) agar login berikutnya
    membuat koneksi baru dengan JWT baru.
  - Diuji ulang pada APK 2.6.6: setelah logout→login, socket baru tersambung, kanal
    `user_notifications` SUBSCRIBED, dan broadcast background langsung memunculkan notifikasi
    `Uji E2E Final 2.6.6` (deep link inbox juga diverifikasi). Tidak ada loop error.

## Phase 114 — target username prioritas

- Migrasi: `supabase/migrations/phase_114_broadcast_priority_targets.sql`.
- Tabel `broadcast_priority_billers` seeded 24 username Sumedang Kota + 43 Tanjung Sari.
- RPC audience/send memakai daftar tersebut; `target_mode=PRIORITY_BILLERS`.
- Hasil uji produksi (transaksi rollback):
  - Admin Sumedang: ULP 24 penerima, ALL 67 penerima.
  - Admin Tanjung: ULP 43 penerima; ALL ditolak `FORBIDDEN_ALL`.
  - `53511.aap` dan `53511.haryadi` tidak termasuk 24 target.
  - Semua 67 memiliki profile; 2 Sumedang + 33 Tanjung berstatus `active=false`,
    sehingga notifikasi tersimpan tetapi baru terbaca setelah akun diaktifkan.
- Backoffice: label target diubah menjadi “Biller prioritas ULP …” dan
  “Semua biller prioritas (24 + 43)”.

## Deploy / rollback

- Migrasi sudah diterapkan ke database produksi (idempotent; aman dijalankan ulang).
- Backoffice rilis: `20261210T111052Z` (health check OK).
- APK rilis final: `dist/id.bmax.smdk-v2.6.6-20261209.apk` (2.6.6 / kode 28),
  SHA-256 `396977c7599898718f7da39e2ee34b5f5c7f1df6a4951197af3302dfb1339a93`,
  sertifikat sama dengan rilis sebelumnya (update tanpa uninstall).

Rollback backoffice:

```bash
bash backoffice/deploy/rollback.sh
```

Rollback database (hati-hati: menghapus riwayat broadcast):

```sql
drop function if exists public.backoffice_list_broadcasts(integer, integer);
drop function if exists public.backoffice_send_broadcast(text, text, text);
drop function if exists public.backoffice_broadcast_audience(text);
drop table if exists public.broadcast_priority_billers;
drop table if exists public.broadcasts;
-- Baris user_notifications bertipe BROADCAST dapat dihapus terpisah bila diperlukan:
-- delete from public.user_notifications where type = 'BROADCAST';
```

Rollback APK: pasang kembali APK stabil sebelumnya (`dist/id.bmax.smdk-v2.6.3-20261209.apk`).
