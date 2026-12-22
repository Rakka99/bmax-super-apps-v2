# Bmax SuperApps — Reset Password & Theme Adaptation Fix

Tanggal: 2026-09-05

## Reset Password
- Android client no longer calls the `admin-password-reset` Edge Function.
- `SupabaseRepository.resetBillerPassword()` now calls the existing authenticated RPC `public.reset_biller_password(p_target_user_id, p_new_password)`.
- Client validates target/password before RPC call and maps known server errors to safe Indonesian messages.
- Admin/User Management adds a loading/duplicate-click guard while the reset request is in progress.
- Existing Supabase RPC remains the authorization boundary: active ADMIN caller, BILLER target, password minimum 8 characters. No schema change was made.

## Theme
- Theme selection is persisted in SharedPreferences (`bmax_ui_preferences`) so LIGHT/DARK/SYSTEM survives process restart.
- Added adaptive page background and glass-card brushes based on the active `MaterialTheme`.
- Migrated core legacy `Vibrant*` UI tokens to Material 3 semantic colors (`background`, `surface`, `surfaceVariant`, `onSurface`, `onSurfaceVariant`, `primary`, `outline`, etc.).
- Updated Dashboard, Info Pelanggan, Monitoring & Tren Tagihan, Invoice/Tagihan, Admin Panel, Ranking, Field Visit, Sync, PDIL, Mapping, Receipt, Payment and related screens/components to follow the active theme more consistently.
- Top bars, search fields, admin cards, generic cards, buttons and text now use theme-aware colors where applicable.

## Validation
- Secret-file scan: PASS (no `.env`, `local.properties`, `secrets.properties`, keystore/JKS files in the patched source tree).
- Android source scan: PASS — no `admin-password-reset` reference remains in Kotlin source; `reset_biller_password` is referenced by the repository.
- Basic delimiter balance scan: PASS across Kotlin source files.
- Core legacy `VibrantBackground/VibrantSurface/VibrantTextPrimary/VibrantTextSecondary/VibrantPrimary/VibrantBorder` references in UI source: 0.
- Full Gradle compile could not be executed because this source package does not contain `gradle/wrapper/gradle-wrapper.jar` and the environment has no system Gradle/Android SDK.

## Important
The live database was inspected before this patch. The existing password-reset RPC is present and grants EXECUTE to `authenticated` but not `anon`. The existing `admin-password-reset` Edge Function remains deployed, but the Android app no longer depends on its request-body serialization path.
