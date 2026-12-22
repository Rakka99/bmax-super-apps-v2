# Demo & Live Mode

## Demo Mode

Default saat aplikasi dibuka.

- Data dari `lib/demo-data.ts` (deterministik, lokal).
- Label `DEMO` pada sidebar dan topbar.
- Chart ticker hanya menggunakan nilai simulasi.
- Tidak ada request ke Supabase, Pitucode, VPS, Docker, atau Redis.
- Aksi sensitif hanya toast + dialog simulasi.
- Tidak ada penulisan database.

## Live Mode

Switch di topbar tersedia, tetapi **belum dikonfigurasi**.

Saat Live dipilih:

- `LiveGuard` mengganti seluruh konten halaman dengan panel `LIVE • DISCONNECTED`.
- Angka demo tidak ditampilkan.
- Tidak ada fallback diam-diam ke data simulasi.
- Tombol konfigurasi Live dinonaktifkan.

## Menambahkan Live adapter (masa depan)

1. Buat `lib/data/live.ts` yang mengimplementasikan interface data source.
2. Simpan service role key hanya di server (environment server, bukan `NEXT_PUBLIC_*`).
3. Tambahkan route handler/server action dengan otorisasi role dan RLS.
4. Live Mode hanya aktif jika env backend lengkap dan health check sukses.
5. Jika health check gagal, tampilkan `Disconnected`; jangan fallback ke demo.
6. Audit setiap aksi tulis.

## Guardrail

- Jangan menaruh service role key di client bundle.
- Jangan memakai `NEXT_PUBLIC_SUPABASE_SERVICE_ROLE_KEY`.
- Jangan menjalankan migrasi/schema change dari UI.
- Jangan menampilkan tombol yang mengklaim aksi nyata sebelum backend tersedia.
