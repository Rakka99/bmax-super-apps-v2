# Phase 33 — End-to-End Operational Validation Gate

## Production database verification
Verified on 2026-09-03:
- customers: 145,758
- billings 202608: 26,800
- orphan billing 202608: 0
- orphan payments: 0
- active unassigned field tasks: 0
- active ADMIN: 2
- active BILLER: 106
- active SUPERVISOR: 0

The zero-Supervisor result is a real account-state finding; no test Supervisor account is fabricated.

## Security gate
- Trigger-only `validate_billing_ownership()` and `validate_payment_ownership()` are no longer callable through the Data API.
- Internal staging/quarantine/audit tables have no client table privileges.
- Application RPCs retain `authenticated` execution where required.
- Realtime remains an accelerator; REST/RPC + Room + WorkManager remain the operational fallback.

## E2E test matrix for Android device/emulator
1. Cold start with valid `.env`: no crash; Splash resolves session.
2. Cold start without Supabase configuration: controlled configuration state; no force-close.
3. Anonymous user: protected RPCs/data denied.
4. BILLER login: customer/billing/task data restricted to own biller ownership.
5. SUPERVISOR login: data restricted to assigned ULP.
6. ADMIN login: global operational visibility.
7. Customer search: server RPC + Room cache fallback.
8. Payment: server-authoritative transaction; duplicate/replay rejected safely.
9. Field visit: fresh device GPS and durable outbox when offline.
10. PDIL: submit → supervisor review → notification → audit/master update.
11. Realtime disconnected: app continues through REST/RPC/cache/sync.
12. Realtime reconnect: operational aggregates refresh without duplicate UI state.
13. Empty payment history: screen remains valid and non-crashing.
14. Missing Maps key: mapping feature degrades without process crash.
15. Release build: R8/resources shrink without reflection/serialization crash.

## Build limitation
This environment does not contain the Android SDK or a complete Gradle wrapper JAR, so Phase 33 does not claim a compiled APK/AAB. The archive is source/build-gate ready for Android Studio or a CI runner with Android SDK + Gradle.
