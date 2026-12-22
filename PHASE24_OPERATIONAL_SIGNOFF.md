# Phase 24 — Atomic Authenticated Reconciliation

- Added an authenticated, manager-only RPC that previews safety, relinks deterministic orphan billing rows, and verifies zero remaining orphans in one transaction.
- Added Android repository + executor wrapper; no UI/theme/navigation changes.
- Android never receives or embeds a service-role key.
- Production RPC must be invoked by a logged-in ADMIN/SUPERVISOR.

## Operational run
1. Build/install the current source.
2. Sign in as ADMIN or SUPERVISOR.
3. Invoke `Phase24AuthenticatedReconciliationExecutor.execute("202608")` from the existing operational/admin action flow.
4. Confirm returned `orphan_billing == 0`.
5. Run the existing integrity check and confirm it is healthy.

The database migration is applied, but the 26,773 legacy orphan rows are **not claimed as repaired** until an authenticated user actually executes the RPC. Admin SQL has no `auth.uid()` session and must not bypass this control.
