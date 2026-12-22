# Deploy produksi backoffice

Paket ini menjalankan backoffice sebagai container Docker di VPS, mendengarkan
**hanya di `127.0.0.1:3101`**, lalu dipublikasikan oleh Cloudflare Tunnel sebagai
`https://backoffice.bmax.web.id`.

Tidak ada perubahan pada Supabase (RPC/RLS/skema). Tidak ada port publik baru.

> **Status VPS bmax.web.id (23 Nov 2026):** aplikasi sudah berjalan sebagai
> container `bmax-backoffice` di `127.0.0.1:3101`. Tunnel yang ada berjalan
> sebagai container `bmax-cf-tunnel-prod` dengan **token/remote config**, jadi
> publikasi hostname dilakukan di dashboard Cloudflare, bukan dengan mengedit
> `/etc/cloudflared/config.yml`.
>
> **Publikasi (23 Nov 2026):** route `backoffice.bmax.web.id →
> http://127.0.0.1:3101` dan CNAME `cfargotunnel.com` sudah aktif. Terverifikasi:
> `/api/health` → `200`, `/login` → `200`, `/dashboard` tanpa sesi → `307` ke
> `/login`, dan ingress `bmax.web.id → 127.0.0.1:8003` tetap berjalan.

## Isi paket

| File | Fungsi |
|---|---|
| `Dockerfile` | Build multi-stage Next.js `standalone`, berjalan sebagai user non-root |
| `docker-compose.prod.yml` | Container, port loopback, healthcheck, log rotation |
| `app/api/health/route.ts` | Endpoint `/api/health` (200/503, tanpa auth) |
| `deploy/deploy.sh` | Dijalankan dari PC: arsip → upload → build → start → healthcheck |
| `deploy/remote-deploy.sh` | Bagian yang dieksekusi di VPS oleh `deploy.sh` |
| `deploy/rollback.sh` | Kembali ke rilis sebelumnya tanpa rebuild |
| `deploy/configure-cloudflare.sh` | Tambah ingress + DNS untuk tunnel **file-managed** (bukan tunnel token VPS ini) |
| `deploy/cloudflared-ingress.yml` | Potongan ingress untuk referensi manual |
| `deploy/rotate-tunnel-token.sh` | Rotasi token tunnel dari PC dengan handoff tanpa downtime |
| `deploy/remote-rotate-tunnel-token.sh` | Bagian rotasi yang dieksekusi di VPS |
| `deploy/healthcheck.sh` | Cek container, health lokal, dan health publik |

## Prasyarat di VPS

- Docker Engine + plugin `docker compose` (`docker compose version`).
- Tunnel Cloudflare. Di VPS ini tunnel berjalan sebagai container
  `bmax-cf-tunnel-prod` dengan token dan ingress dikelola remote; tidak ada
  `/etc/cloudflared/config.yml` di host.
- `curl` tersedia (untuk healthcheck).
- Public key deploy sudah ada di `/root/.ssh/authorized_keys`.
  Keypair lokal: `.work/bmax_deploy_key` (private) dan `.work/bmax_deploy_key.pub`.

## 1. Deploy pertama (dari PC, Git Bash)

```bash
cd "/c/Users/Administrator/Documents/antigravity/mysterious-rutherford/Bmax Super Apps V2"

DEPLOY_HOST=root@IP_VPS DEPLOY_PORT=20241 \
  bash backoffice/deploy/deploy.sh
```

Yang dilakukan skrip:

1. Membuat arsip source (tanpa `node_modules`, `.next`, dan file `.env`).
2. Mengunggahnya ke `/opt/bmax-backoffice/releases/<timestamp>/`.
3. Pada deploy pertama, menyalin `backoffice/.env.local` menjadi
   `/opt/bmax-backoffice/shared/.env.production` dengan mode `600`.
   Nilainya tidak pernah dicetak.
4. `docker compose build` dengan build arg `NEXT_PUBLIC_*` dari file env itu.
5. `docker compose up -d` dengan image `bmax-backoffice:<timestamp>`.
6. Menunggu `http://127.0.0.1:3101/api/health` selama maksimal 80 detik.
7. Menjadikan rilis baru sebagai `/opt/bmax-backoffice/current`, menyimpan 5
   rilis terakhir.

Jika healthcheck gagal, rilis tidak dijadikan `current` dan log container
ditampilkan.

Untuk memakai env produksi yang berbeda dari `.env.local`, buat sekali di VPS:

```bash
install -d -m 700 /opt/bmax-backoffice/shared
install -m 600 /dev/null /opt/bmax-backoffice/shared/.env.production
nano /opt/bmax-backoffice/shared/.env.production
```

Isi minimal:

```
NEXT_PUBLIC_SUPABASE_URL=https://bmax.web.id
NEXT_PUBLIC_SUPABASE_ANON_KEY=<anon key>
```

`NEXT_PUBLIC_*` ikut di-inline saat build, jadi setelah mengubah nilainya jalankan
deploy ulang (bukan hanya restart).

## 2. Publikasikan hostname (dashboard Cloudflare)

Untuk VPS ini, tunnel dikelola remote (token). UI Cloudflare 2026 tidak lagi
memakai tab **Public Hostname**; route publik sekarang ada di tab **Routes**.

1. Buka salah satu:
   - `https://dash.cloudflare.com/?to=/:account/tunnels` → pilih akun →
     **Networking → Tunnels**, atau
   - Zero Trust: `https://one.dash.cloudflare.com` → **Networks → Connectors**.
2. Pilih tunnel `bmax-cf-tunnel-prod`
   (ID `d7796dff-3853-4d78-a2cf-b10d7c382c12`).
3. Buka tab **Routes**, lalu **Add route → Published application**.
   Jika tombol itu tidak ada: buka menu **⋯** di kanan baris tunnel pada daftar
   tunnel → **Configure** → **Published application routes** →
   **Add a published application route**.
4. Isi:
   - **Hostname:** subdomain `backoffice`, domain `bmax.web.id`, path kosong
   - **Service type:** `HTTP`
   - **Service URL:** `127.0.0.1:3101` (bila satu field: `http://127.0.0.1:3101`)
   - Pengaturan origin lain: biarkan default
5. **Save**. Cloudflare menambahkan route dan membuat CNAME `backoffice` →
   `d7796dff-3853-4d78-a2cf-b10d7c382c12.cfargotunnel.com` (Proxied).

Catatan:

- Domain `bmax.web.id` hanya muncul di dropdown bila zone dan tunnel berada di
  akun yang sama. Kalau tidak ada, ganti akun di pemilih akun dashboard.
- Jangan membuat A record ke IP VPS. Hostname ini harus lewat CNAME
  `cfargotunnel.com` agar trafik masuk ke tunnel, bukan langsung ke origin.
- Tunnel ini sudah punya catch-all `http://127.0.0.1:8003` untuk `bmax.web.id`.
  Route `backoffice` harus di atas catch-all dan catch-all tetap terakhir.
  Setelah menyimpan, pastikan `https://bmax.web.id/auth/v1/health` masih `200`.
- Bila CNAME tidak dibuat otomatis: **DNS → Records → Add record → CNAME**,
  name `backoffice`, target `<tunnel-id>.cfargotunnel.com`, proxy **Proxied**,
  TTL **Auto**.
- Bila tab Routes / tombol Add route tidak terlihat sama sekali, akun itu tidak
  punya izin edit tunnel. Perlu API token dengan scope
  **Account → Cloudflare Tunnel: Edit** dan **Zone → DNS: Edit**.

Tunnel berjalan dengan host network, sehingga `127.0.0.1:3101` di dalam
container cloudflared menunjuk ke loopback VPS tempat backoffice listen.

### Alternatif: tunnel file-managed

Hanya jika tunnel dikelola lewat file lokal dan ada `cert.pem`. Jangan jalankan
ini di VPS bmax saat ini karena tidak ada config lokal dan tunnel memakai token.

```bash
ssh -i .work/bmax_deploy_key -p 20241 \
  -o StrictHostKeyChecking=accept-new \
  root@IP_VPS \
  'bash -s' < backoffice/deploy/configure-cloudflare.sh
```

Skrip mencadangkan config, menambahkan ingress `backoffice.bmax.web.id →
http://127.0.0.1:3101`, memvalidasi sebelum menimpa, membuat CNAME bila
`cert.pem` ada, lalu merestart cloudflared.

## 3. Verifikasi

Dari PC:

```bash
curl -fsS https://backoffice.bmax.web.id/api/health
curl -sI https://backoffice.bmax.web.id/login | head -n 1
```

Dari VPS (container + publik sekaligus):

```bash
ssh -i .work/bmax_deploy_key -p 20241 root@IP_VPS \
  'bash -s' < backoffice/deploy/healthcheck.sh
```

Contoh respons sehat:

```json
{"status":"ok","service":"bmax-backoffice","release":"20261123T120000Z","supabase":"configured","time":"..."}
```

`503` atau `"degraded"` berarti env Supabase tidak terbaca oleh container.

## 4. Rollback

```bash
DEPLOY_HOST=root@IP_VPS DEPLOY_PORT=20241 bash backoffice/deploy/rollback.sh
```

Rollback memakai image rilis sebelumnya yang masih tersimpan, mengarahkan
`current` ke rilis itu, lalu memeriksa health. Tidak ada rebuild dan tidak ada
perubahan database.

## 5. Rotasi token tunnel

Token tunnel ini sempat terbaca dari `docker inspect` karena dikirim sebagai
argumen `--token`. Rotasi dilakukan sekali, lalu container dijalankan dengan
`--token-file` agar token tidak lagi muncul di `docker inspect` atau `ps`.

1. Dashboard Cloudflare → **Networking → Tunnels** → `bmax-cf-tunnel-prod` →
   **Rotate token**.
2. Buka **Add a replica** dan salin token `eyJ...` dari perintah instalasi.
   Jangan menempelkannya ke chat, issue, atau commit.
3. Simpan satu baris ke `backoffice/.cloudflared.token` (sudah di-.gitignore),
   atau file lain lalu set `TOKEN_FILE=/path/ke/file`.
4. Jalankan dari PC:

```bash
DEPLOY_HOST=root@IP_VPS DEPLOY_PORT=20241 \
  bash backoffice/deploy/rotate-tunnel-token.sh
```

Yang dilakukan skrip:

- memvalidasi token (diawali `eyJ`, tanpa spasi/enter di tengah),
- menyalinnya ke `/opt/bmax-backoffice/shared/cloudflared.token` mode `600`,
- menjalankan replica baru `bmax-cf-tunnel-prod-next` dengan
  `--token-file /etc/cloudflared/token`,
- menunggu `Registered tunnel connection` sebelum menyentuh container lama,
- menghentikan connector lama dan mengganti nama replica baru menjadi
  `bmax-cf-tunnel-prod` (kedua connector sempat aktif bersamaan, jadi tidak ada
  downtime),
- memverifikasi `/api/health` = `200` dan gateway Supabase tetap merespons,
- menghapus container lama sehingga token lama tidak tersimpan lagi.

Image `cloudflare/cloudflared` berjalan sebagai UID `65532`, sehingga skrip
memakai `--user 65532:65532` dan membuat file token dimiliki UID tersebut dengan
mode `400` di dalam direktori `shared` yang tetap `700 root`. Jangan mengubah
pemilik file tanpa menyesuaikan `--user` container.

Jika connector baru gagal terdaftar, skrip berhenti dan container lama tidak
diubah. Rotasi tetap membuat token lama tidak bisa dipakai untuk koneksi baru,
tetapi koneksi yang sudah terbuka bertahan sampai connector di-restart. Bila
token benar-benar bocor dan ada connector asing, setelah rotasi hapus semua
koneksi lewat `DELETE /accounts/{account_id}/cfd_tunnel/{tunnel_id}/connections`
(API token dengan izin `Cloudflare Tunnel: Edit`); connector kita akan
reconnect otomatis memakai token baru.

## Operasional

```bash
# status
docker ps --filter name=bmax-backoffice
docker inspect --format '{{.State.Health.Status}}' bmax-backoffice

# log
docker logs --tail=100 bmax-backoffice

# health lokal di VPS
curl -fsS http://127.0.0.1:3101/api/health
```

Container memakai `restart: unless-stopped`, healthcheck setiap 30 detik, dan
log maksimal 3 × 10 MB.

## Keamanan

- Port hanya diikat ke loopback VPS; tidak ada `3101` yang terbuka ke internet.
- Container berjalan sebagai user `nextjs` (UID 1001), bukan root.
- `.dockerignore` mengecualikan seluruh file `.env*` dari build context, jadi
  tidak ada file env yang disalin ke image. Hanya `NEXT_PUBLIC_*` (URL dan anon
  key, yang memang dikirim ke browser) yang di-inline saat build.
- File env di VPS bermode `600`. Token tunnel disimpan di
  `/opt/bmax-backoffice/shared/cloudflared.token` (mode `600`) dan dibaca dengan
  `--token-file`, sehingga tidak muncul di `docker inspect` atau `ps`.
- `/api/health` dikecualikan dari middleware auth agar healthcheck tidak
  bergantung pada sesi Supabase, dan tidak mengembalikan nilai rahasia.
