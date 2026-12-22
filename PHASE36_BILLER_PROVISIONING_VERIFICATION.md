# Phase 36 — Biller Account Provisioning & 106/106 Login Verification

## Purpose

Ensure every production Biller has a coherent Supabase Auth user, operational profile, active biller mapping, confirmed email, and password credential configured, while keeping authorization server-side.

## Production baseline verified

- Active BILLER profiles: **106**
- Active biller records: **106**
- Active BILLER profiles with valid `biller_id` mapping: **106/106**
- Active BILLER profiles with email: **106/106**
- Active BILLER profiles linked to `auth.users`: **106/106**
- Email-confirmed active BILLER Auth users: **106/106**
- Active BILLER Auth users with password hash: **106/106**
- Active BILLER profile email vs Auth email mismatch: **0**
- Duplicate active BILLER `biller_id`: **0**
- Duplicate active BILLER username: **0**

## Important distinction

The database checks above prove **account provisioning/readiness**, not that all 106 human passwords have been manually exercised through the Android APK. Passwords are not retrieved or logged. A true 106/106 interactive login test requires the authorized credentials for those 106 accounts and must be performed without recording passwords in source, CI logs, or reports.

## Canonical login flow

Supabase Auth password login → authenticated session → `get_current_user_context()` → `public.profiles` → role/active validation → `UserSession`.

`app_metadata.role` is **not** a login prerequisite.

## RPC

`public.get_biller_account_readiness()` is an ADMIN/SUPERVISOR-only audit RPC. It does not create Auth users, change passwords, or expose password values.

## Acceptance criteria

- BILLER role is accepted by the Android authentication gate.
- `profiles.active=true` is required.
- `profiles.id=auth.users.id` is required.
- `profiles.biller_id=billers.username` and active biller mapping are required for operational readiness.
- Invalid/inactive/missing profile accounts are rejected after Auth, with a safe operational message.
- No dependency on `app_metadata.role` remains in production login logic.
- UI is unchanged.
