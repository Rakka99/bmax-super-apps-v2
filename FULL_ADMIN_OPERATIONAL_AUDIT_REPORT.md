# BMAX Super Apps — Full Admin Operational Repair Report

## Scope
Audited the supplied `Bmax Super Apps V2` source archive and the connected Supabase production schema for Admin Control Center, Database Sync, role-based navigation, profile, and Bluetooth printing.

## Root causes found
1. Admin Control Center navigation existed, but Biller Management, Customer Management, Billing Management, and User Management screens were placeholder-only screens with no repository/backend data binding.
2. Admin was still a separate Bottom Navigation item, creating a sixth item and the stacking shown in the screenshot.
3. Database Sync response contract returned JSON objects while the older client contract expected an array. Phase 39 already introduced a robust parser; this repair keeps object-first parsing and array compatibility.
4. Production customer schema uses `nama`, `alamat`, `tarif`, `daya`, `koordinat`, `no_hp`, `biller_id`, `ulp_id`, and `rbm_code`; sync RPC was audited against that canonical schema.
5. Printer screen used hard-coded/fake Bluetooth devices and a fake test-print toast instead of a real Bluetooth connection.
6. Receipt `CETAK STRUK` only displayed a toast and did not transmit ESC/POS data.
7. Profile header hard-coded `Biller PLN` rather than the authenticated role.

## Android changes
- Added real admin repository DTOs and RPC-backed list methods for billers, users, customers, billing, and system configuration.
- Added admin user active/inactive action through server-side RPC.
- Added biller password-reset action using existing server-side `reset_biller_password` RPC; no service-role key is embedded in Android.
- Moved Admin Panel entry from Bottom Navigation to `Lainnya/More`, visible only for authenticated ADMIN users.
- Added Admin route guard.
- Replaced empty management screens with functional paginated/search-oriented screens using backend RPCs.
- Added real Bluetooth paired-device handling, runtime permissions for Android 12+, RFCOMM/SPP connection, test print, and receipt printing.
- Receipt printing now sends ESC/POS bytes through the selected Bluetooth printer.
- Profile role label now reflects the authenticated role.

## Supabase changes
Migration added/applied:
- `phase_40_full_admin_operational_repair`
- `phase_40_admin_configuration_rpc`
- `phase_40_remove_duplicate_payment_fk`

New/updated RPCs:
- `admin_list_billers(text, integer, integer)`
- `admin_list_users(text, integer, integer)`
- `admin_list_customers(text, integer, integer)`
- `admin_list_billings(text, text, integer, integer)`
- `admin_list_system_configuration()`
- `admin_set_profile_active(uuid, boolean)`
- hardened `reset_biller_password(uuid, text)`
- existing Phase 39 sync RPCs retained.

Security model:
- Admin-only checks use `auth.uid()` + `profiles.role` + `profiles.active`.
- Sensitive RPCs are not executable by `anon`/`public`.
- RLS remains enabled on profiles, billers, customers, billings, payments, sync_jobs, sync_error_logs, and system_configuration.
- Duplicate `payments.billing_id` foreign key with `ON DELETE SET NULL` was removed; the stricter `ON DELETE RESTRICT` constraint remains.

## Production database audit snapshot
Verified against the connected Supabase project:
- Customers: 145,758
- Billings: 26,800
- Payments: 0
- Active Admins: 2
- Active Billers: 106
- Active Supervisors: 0
- Orphan billings: 0
- Orphan payments: 0
- Unassigned active field tasks: 0

## Build/test limitation
A full Android Gradle build was not possible in this environment because the supplied project does not include `gradle/wrapper/gradle-wrapper.jar`, and the Gradle distribution could not be bootstrapped here. Kotlin source balance checks passed; a raw Kotlin parser run showed no syntax `expecting` errors, but dependency resolution is unavailable outside Android/Gradle tooling.

The archive intentionally excludes `.env` and `local.properties` so local credentials/configuration are not redistributed.
