# Phase 16 — Billing Reconciliation Apply Hardening

This phase keeps the existing BMAX Super Apps UI/theme/navigation unchanged and hardens the authenticated reconciliation apply operation.

## Production finding
For billing period `202608` there are 53,573 billing rows:
- 26,800 have a valid master customer relation.
- 26,773 have a dangling `customer_id` relation (the value is non-null but the referenced customer no longer exists).
- 0 have a NULL `customer_id`.

The previous apply function only targeted NULL customer IDs, so it could not repair the 26,773 dangling rows. This phase corrects that condition.

## Apply behavior
`apply_billing_reconciliation('YYYYMM')` now:
- requires an authenticated Supabase session;
- permits only ADMIN or SUPERVISOR;
- targets only billing rows whose customer relation is missing/dangling;
- matches exact IDPEL from the first segment of `external_reference` against `customers.id_pelanggan`;
- updates `customer_id` and synchronizes `biller_id` from the master customer;
- writes `billing_reconciliation_log` audit rows;
- does not delete billing data;
- is idempotent because already-valid relations are excluded.

## Important execution note
The SQL editor/admin execution context has no `auth.uid()`, so directly running the RPC from an administrative SQL session intentionally returns `AUTH_REQUIRED`. The actual apply must be invoked from the BMAX app while signed in as an ADMIN/SUPERVISOR (or another authenticated client session).

## Verification after authenticated apply
Run an authenticated operation and verify:
- period 202608 orphan/dangling customer relations = 0;
- biller mismatch against master = 0;
- audit log rows for the relinked records = 26,773;
- total billing rows remain 53,573.
