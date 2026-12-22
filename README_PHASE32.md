# Phase 32 — Android ↔ Supabase Integration & Force-Close Hardening

This phase hardens runtime integration against the production Supabase schema prepared in Phase 31.

## Runtime changes
- Supabase configuration is validated without throwing from object initialization.
- Missing `.env` configuration now becomes a controlled login/configuration failure rather than a startup force-close.
- Authenticated user context is loaded from `public.get_current_user_context()`.
- Role and biller ownership are server-authoritative for ADMIN, SUPERVISOR, and BILLER.
- `profiles.biller_id → billers.username` is preserved as the production ownership key.
- Realtime remains best-effort; REST/RPC, Room, and WorkManager remain usable when Realtime is unavailable.
- Login, session restore, and logout paths are defensive and never create demo authorization state.
- Production profile fallbacks no longer inject a personal/demo name or unit.
- Payment/customer/field UI keeps the existing presentation unchanged.
- Printer and mapping null-handling was tightened without changing layout.

## Build note
The container used for this phase does not include an Android SDK or a working Gradle wrapper JAR, so no APK/AAB compile result is claimed here.

Build on a configured Android environment with:

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
./gradlew :app:bundleRelease
```
