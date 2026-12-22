# Phase 124 - ULP Isolation Hardening (124a-124f)

Tanggal bukti utama: 2026-12-19 s/d 2026-12-22 (Asia/Jakarta)
Lingkungan: production Supabase (read/verify via SSH+psql supabase_admin), APK debug terpasang di OPPO CPH2755 `ed2ec207`.

## Tujuan
- Isolasi data per ULP (RLS + RPC SECURITY DEFINER).
- Pencarian cross-biller dalam ULP tetap jalan; RBM SAKOTA% (DAYA BESAR, shared supervisor) tidak bocor.
- Hanya ADMIN global (aktif, `ulp_id` NULL/kosong) boleh lintas ULP.
- Tanpa dampak produksi destruktif: additive, rollback aman, tanpa perubahan data bisnis.

## Aturan scope (final)
- Global admin: `profiles.role='ADMIN' AND active=true AND ulp_id IS NULL/blank` -> scope NULL (lintas ULP).
- ADMIN/SUPERVISOR scoped: wajib `ulp_id` aktif milik sendiri; tanpa ULP ditolak (`NO_ULP_SCOPE` / `FORBIDDEN` sesuai RPC).
- BILLER: wajib mapping biller aktif + ULP valid; hanya data sendiri/ULP sesuai kontrak; tanpa ULP ditolak (`FORBIDDEN_ULP_SCOPE`).
- Legacy mapping (hanya baris data legacy): `coalesce(ulp_id, ulp_legacy_id())` dipakai untuk `customers`/`billings`/row legacy; **tidak** memetakan `pdil_customer_master`, `master_biller`, profile/biller scope, DAYA BESAR, atau global admin.
- Sentinel scope: `__FORBIDDEN_ULP_SCOPE__` (bukan NULL) untuk mencegah fail-open.
- Helper: `is_global_admin()`, `current_admin_ulp_scope()`, `admin_assert_access(...)`, `admin_assert_global_access()`, `ppob_admin_ulp_scope()`.

## Ringkasan perubahan

### 124a (live)
- Fondasi helper scope global-vs-ULP.
- Artefak: `.work/phase_124_20261219/phase_124a_scope_helpers.sql`, `rollback_124a_scope_helpers.sql`.

### 124b (live)
- RLS hardening tabel sensitif (customers/billings/profiles/staging/ppob/audit terkait).
- Perbaikan performa RLS staging: pakai InitPlan `(select ...)` untuk helper SECURITY DEFINER agar tidak dievaluasi per-row.
- Artefak: `phase_124b_rls_hardening.sql`, `rollback_124b_rls_hardening.sql`, `phase_124d_rls_staging_perf.sql`, `rollback_124d_rls_staging_perf.sql`.

### 124c (live)
- Perbaikan RPC pencarian pelanggan/topology: BILLER wajib ULP non-null, filter `m.scope_ulp_id = ULP`, exclude `is_shared_supervisor_rbm(m.rbm_code)` (SAKOTA%), tanpa `biller_id` filter sempit; guard `p_limit` NULL; ACL authenticated-only.
- Artefak: `phase_124c_search_customer_fix.sql`, `rollback_124c_search_customer_fix.sql`.

### 124d (live)
- Fix timeout RLS `customer_import_staging_v2` akibat helper per-row.
- Bukti: `TOPO_TOKENS_sopiah` 200 OK ~1.54 dtk (sebelum 500/8.18 dtk); burst billing 0.13-0.15 dtk.

### 124e (live)
- RPC `search_topology_idpels` (authenticated-only, limit clamp 1..1000) untuk path topology search.
- Artefak: `phase_124e_topology_search_rpc.sql`, `rollback_124e_topology_search_rpc.sql`.
- Bukti: `.work/phase_124_20261219/test_124e.py`, `probe_rpc124e.py` PASS; RPC 200 warm 0.13-0.19 dtk, cold 2.79 dtk.

### 124f (live)
- Hardening RPC sisa (33 function + 2 helper) untuk PPOB/broadcast/admin/legacy.
- PPOB admin: scope per ULP via `ppob_admin_ulp_scope()`; global PPOB ops (flags, IAK deposit/verify/baseline, audit sensitif) hanya global admin.
- PPOB read: `ppob_history`/`ppob_transaction_detail` admin hanya lihat row ULP sendiri; non-admin hanya row sendiri.
- RLS PPOB: `ppob_audit`/`ppob_iak_deposits` select = `ppob_is_admin() AND is_global_admin()`.
- Broadcast: `ALL_BILLERS` hanya global admin (`sender_ulp_id`/`target_ulp_id` null, audit `ulp_id` null); `ULP_BILLERS` hanya manager ULP sendiri; history manager = own ULP + ALL_BILLERS; global admin lihat semua; NULL-trap role; supervisor tanpa ULP ditolak.
- Admin global-only: backup/log/import/monitoring/sync/system-config (`admin_*` terpilih) hanya global admin; error `FORBIDDEN_GLOBAL_OPERATION` (42501). `system_configuration` active read authenticated, inactive hanya global admin.
- `admin_get_operational_counts` dioptimasi (tanpa ubah signature): single-pass aggregates (`customers` 1 scan, `billings` 1 scan filter period, `profiles` 1 scan), precompute `v_legacy` + `v_legacy_in_scope`, predicate eksplisit `ulp_id = v_scope OR (ulp_id IS NULL AND v_legacy_in_scope)` (ekuivalen coalesce legacy-safe, hindari function call per-row), global fields (`sync_running/sync_failed_24h/last_sync_at/last_health_capture_at`) NULL untuk non-global.
- Artefak: `supabase/migrations/phase_124f_rpc_scope_hardening.sql`, `.work/phase_124_20261219/rollback_124f_rpc_scope_hardening.sql`, `part_124f_*.sql`, `probe_124f.py`.

## Bukti verifikasi

### ACL / definisi live (2026-12-22)
- Snapshot ACL: `.work/phase_124_20261219/acl_124f_live_20261222.txt` (35 row = 34 fungsi target + overload `get_dashboard_stats`).
- Hasil: semua `anon_exec=false`; `authenticated/service_role` sesuai; helper `ppob_admin_ulp_scope()` & `admin_assert_global_access()` = `service_role/postgres` execute only (authenticated false) sesuai desain internal helper; owner `supabase_admin` untuk helper/broadcast tertentu.
- Dump definisi live: `.work/phase_124_20261219/live_defs_124f_dump_20261222.sql`.
- Dump policy publik: `.work/phase_124_20261219/live_policies_public_20261222.tsv`.
- Manifest SHA-256: `.work/phase_124_20261219/manifest_124f_sha256.txt`.

### Probe RPC (rc=0)
- Probe 10 user: `.work/phase_124_20261219/probe_rpc_out.txt` (124c/124e context), `.work/phase_124_20261219/probe_124f_out.txt` (124f).
- Bukti scope penting:
  - Global admin: dapat akses global admin ops/health/settings/system config/operational counts.
  - Admin scoped (`adm_sum`, `adm_tjg`): PPOB admin ULP-scope, `admin_*` global-only -> `FORBIDDEN_GLOBAL_OPERATION`; broadcast ALL_BILLERS -> `FORBIDDEN_ALL`; broadcast ULP -> recipient ULP sendiri.
  - Supervisor/biller: sesuai scope ULP; biller/daya/inactive ditolak sesuai kontrak.

### RLS per-user (2026-12-22)
- Script: `.work/phase_124_20261219/verify_124b_postapply_auth.sql` (UUID global admin diperbaiki ke `0a873d03-4e04-4b22-bf2a-94cf15b7f3d8`; `pitu_inquiry_audit` di-skip karena biaya count; timeout 300s).
- Output: `.work/phase_124_20261219/verify_124b_postapply_auth_20261222.txt`.

### Performa
- RLS staging 124d: `TOPO_TOKENS_sopiah` 200 ~1.54 dtk (dari 500/8.18 dtk); burst billing 0.13-0.15 dtk.
- RPC topology 124e: warm 0.13-0.19 dtk, cold 2.79 dtk.
- `admin_get_operational_counts` 124f: warm global ~7.6 dtk, `adm_sum` ~4.7 dtk, `adm_tjg` ~1.6 dtk (sebelum optimasi 38-57 dtk; sebelum 124f 9-11 dtk pada kondisi berbeda). Catatan: angka tergantung beban DB/warm cache.

## UI / aplikasi
- Android: `AdminOpsViewModel` menampilkan error ramah termasuk `FORBIDDEN_GLOBAL_OPERATION` / `NO_ULP_SCOPE`.
- Backoffice broadcast: `app/dashboard/broadcast/page.tsx` + `actions.ts` mengikuti aturan 124f (global admin only ALL_BILLERS, ULP_BILLERS butuh scope ULP, mapping error FORBIDDEN_GLOBAL_OPERATION/FORBIDDEN_ALL/NO_ULP_SCOPE).
- Build bukti (sebelumnya): `assembleDebug` PASS; APK `app/build/outputs/apk/debug/app-debug.apk` (34.032.898 B, 2026-12-20 18:49:59 +07) terpasang `adb install -r` sukses.

## Rollback
- Jalankan rollback SQL terbalik dari urutan apply (124f -> 124e -> 124d -> 124c -> 124b -> 124a) sesuai kebutuhan insiden.
- File rollback: `.work/phase_124_20261219/rollback_124f_rpc_scope_hardening.sql` (dan rollback 124a-e terkait).
- Rollback bersifat definisi/policy/function only; tidak mengubah data bisnis.

## Risiko / catatan
- `get_dashboard_stats()` tanpa argumen masih ambigu karena overload pre-existing (`get_dashboard_stats(text default null, text default null)`); bukan regresi 124f, client tidak pakai signature 0-arg.
- `pitu_inquiry_audit` besar: verifikasi RLS count di-skip; cek terpisah bila perlu (pakai timeout besar/off-peak).
- Desain existing: `rbm_routes` 570 unmatched, `pdil_customer_master` 1.328 legacy null rows, insert `biller_master` scoped admin, mapping `pitu_inquiry_audit` via `biller.ulp_id` perlu maintenance (di luar 124f).
- Midtrans create/charge masih 403 (aktivasi akun) - bukan blocker 124.
