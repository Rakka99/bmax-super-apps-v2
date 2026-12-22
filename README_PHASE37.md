# Phase 37 — Android Authentication E2E & Biller Login Certification

## Objective

Certify the production login path for ADMIN, SUPERVISOR, and BILLER without using `app_metadata.role` as an authorization prerequisite.

## Canonical flow

Supabase Auth password sign-in → active session → `get_current_user_context()` → `public.profiles.role` → active/profile ownership validation → `UserSession`.

## Biller database gate

The live production database was verified for 106 active Biller profiles:

- 106 active Biller profiles
- 106 linked Auth users
- 106 confirmed Auth emails
- 106 configured password hashes
- 106 valid profile-to-biller mappings

This proves account provisioning/readiness, not manual entry of 106 human passwords. Passwords must never be exported or stored in source/CI.

## Android fixes

- Central `OperationalRoleMapper` accepts ADMIN, SUPERVISOR, BILLER.
- Login no longer depends on JWT `app_metadata.role`.
- Invalid profile role produces a safe operational error.
- Supabase configuration build gate rejects missing/placeholder values before debug/release APK generation.
- Existing UI is unchanged.

## Build configuration

Provide either:

- `.env` with `SUPABASE_URL` and `SUPABASE_ANON_KEY`, or
- CI environment `SUPABASE_URL` + `SUPABASE_ANON_KEY` (or `SUPABASE_PUBLISHABLE_KEY`).

Do not commit `.env`, `local.properties`, passwords, tokens, service-role/secret keys, or keystores.

## Required E2E tests in Antigravity/device

1. Build with real Supabase project configuration.
2. Verify diagnostic host is the real project host, not `YOUR_PROJECT.supabase.co`.
3. Login an authorized ADMIN test account.
4. Logout.
5. Login an authorized BILLER test account.
6. Verify `get_current_user_context()` returns BILLER and the correct biller ownership fields.
7. Login an authorized SUPERVISOR test account if an active Supervisor account is provisioned.
8. Test inactive/missing/invalid-profile rejection.
9. Kill/relaunch and verify session restore.
10. Verify no force-close and no credential/token logging.

## Limitation

A literal 106/106 password exercise requires the authorized credentials for all 106 accounts. The app/database must not collect or persist those credentials. The database gate therefore certifies 106/106 provisioning, while device E2E certifies actual authentication using designated authorized test accounts.
