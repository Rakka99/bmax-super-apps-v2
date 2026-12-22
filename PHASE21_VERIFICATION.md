# Phase 21 Verification Record

Date: 2026-09-03

## Static verification
- Source security scan: PASS
- No service-role key pattern detected in Android source
- No cleartext HTTP endpoints detected in Android source
- Report production counters no longer use the previous fixed financial/counter values
- No Gradle wrapper/runtime is bundled; release APK/AAB build remains an external build step

## Live Supabase verification
- `profiles` is the actual authorization table; reconciliation was corrected from the obsolete `user_profiles` reference.
- `billing_reconciliation_log` uses `status` and `created_by`; reporting was corrected to those actual columns.
- `apply_billing_reconciliation(text)`: anon EXECUTE = false, authenticated EXECUTE = true.
- `get_operational_report(text)`: anon EXECUTE = false, authenticated EXECUTE = true.
- `run_operational_integrity_check()`: anon EXECUTE = false, authenticated EXECUTE = true.

## Data integrity snapshot — 202608
- Billing rows: 53,573
- Valid customer relations: 26,800
- Dangling/orphan billing rows: 26,773
- Master customers: 145,758
- Customers without biller: 0
- Duplicate IDPEL: 0
- Orphan payments: 0
- Active unassigned field tasks: 0

The 26,773 dangling billing rows are **not marked as reconciled**. They require execution of `apply_billing_reconciliation('202608')` through an authenticated ADMIN/SUPERVISOR session. The SQL/admin execution context has no `auth.uid()`, so it correctly cannot perform this authenticated operation.
