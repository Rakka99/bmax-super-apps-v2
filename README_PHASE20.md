# BMAX Super Apps — Phase 20

Production Release & Security Hardening.

## Scope
- Release build uses R8/minification and resource shrinking.
- Cleartext HTTP traffic disabled.
- Android backup disabled to avoid exporting operational/local data.
- Release signing remains environment-based; no keystore/password is committed.
- Added release environment and source security validation scripts.
- Existing UI/theme/navigation are unchanged.

## Release prerequisites
Set `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`, `SUPABASE_URL`, and `SUPABASE_ANON_KEY` outside source control.

Run source validation:
`./scripts/verify-source.sh`

Run release environment validation:
`./scripts/verify-release.sh`

Then build from Android Studio/OpenCode with the project's normal Gradle release task.

## Important
A full APK/AAB build cannot be claimed from this environment because the project does not contain a Gradle wrapper/runtime here. Build validation must be performed in Android Studio/OpenCode or another machine with the configured Android SDK/JDK/Gradle environment.
