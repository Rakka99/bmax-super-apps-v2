# Bmax Super Apps V2 — Source Audit

## Audit scope
Latest uploaded Android source ZIP was inspected for build consistency, Maps implementation, real-data integrity, and exposed local secrets. Existing package/architecture/navigation/repository/database contracts were preserved.

## Fixed in this source snapshot
- Removed deterministic/hash-based RBM fallback from presentation screens; RBM now comes only from customer data, otherwise `RBM -`.
- RBM filter lists are populated from actual customer RBM values instead of hard-coded A–E buckets.
- Google Maps markers, route polyline, and fit-to-bounds skip customers without valid coordinates instead of plotting `0,0`.
- Removed fabricated customer telemetry numbers from the detail UI; unavailable values now display `Tidak tersedia`.
- Synchronized the CI Android SDK gate with the app's existing `compileSdk = 37` / `targetSdk = 37` configuration.
- Removed `.env`, `local.properties`, and `secrets.properties` from the distributable source tree.

## Build limitation in this environment
The uploaded project does not contain `gradle/wrapper/gradle-wrapper.jar`, and this environment has no system Gradle installation, so a full APK build could not be executed here. Static source gates were run:
- Phase 37 auth/role static gate: PASS
- Source security scan: PASS
- Build-ready gate: updated for SDK 37; full build requires Android Studio/Gradle environment with the required SDK.

## Security action required
The uploaded archive contained local configuration files with a Supabase client key and a Google Maps API key. They were not copied into the sanitized source archive. Rotate the exposed Google Maps API key as a precaution, and keep all client configuration out of Git/source archives. The Supabase publishable/anon key is intended for client use, but can also be rotated if you prefer a clean credential boundary after this upload.
