# BMAX Super Apps — Phase 21

Final Production Verification & Release Hardening.

## Verified/fixed
- Authenticated reconciliation now authorizes via `public.profiles` (`role`, `active`, `biller_id`).
- Reconciliation targets both NULL and dangling `billings.customer_id` relations.
- Reconciliation writes the actual `billing_reconciliation_log` schema and records the authenticated actor.
- Operational reporting RPC matches the real reconciliation log schema.
- Operational report and integrity-check RPCs are authenticated-only.
- Integrity check now includes unassigned active field tasks in `healthy`.
- Android reconciliation DTO matches the live RPC result (`success`, `period`, `candidates`, `relinked`, `skipped`).
- Report screen's financial/summary counters now consume the server-authoritative operational report instead of fixed production numbers; layout/theme remains unchanged.
- Three tariff-detail rows intentionally show `—` because the current report RPC does not expose tariff-level breakdown; no fabricated financial figures are retained.

## Current database state
Phase 202608 still contains legacy dangling billing relations until an authenticated ADMIN/SUPERVISOR session executes `apply_billing_reconciliation('202608')`. The SQL editor/admin context has no `auth.uid()`, so it must not be used to claim the authenticated apply completed.

## Release limitation
No APK/AAB build is claimed in this environment because the source archive does not include a usable Gradle wrapper/runtime. Perform the final release build in Android Studio/OpenCode with the configured Android SDK, JDK and release signing variables.
