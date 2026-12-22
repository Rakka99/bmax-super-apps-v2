# BMAX Super Apps — Phase 12

## Production Audit & Data Governance

Implemented without changing the existing UI/theme/layout/navigation.

### Backend
- Centralized audit logging for PDIL submit/approve/reject.
- Customer change history with old/new JSON snapshots.
- Integrity RPC for orphan billing/payment, duplicate customer IDPEL, and unassigned active tasks.
- Customer change history RPC with role-scoped access.
- PDIL state transition hardening: SUBMITTED -> APPROVED/REJECTED only.
- `submitted_by` is used for the submitter; `verified_by` is reserved for reviewer.
- SECURITY DEFINER RPCs use fixed search_path and authenticated-only execute grants.

### Android
- Added repository APIs for production integrity check and customer change history.
- Existing UI is untouched.

### Validation
- Supabase integrity RPC was verified against the live schema after correcting the billing foreign key to `billings.customer_id -> customers.id`.
- Full Gradle build was not run because the environment does not provide a usable Gradle binary/wrapper runtime.

## Live validation

The integrity check found `26773` orphan billing rows in period `202608`. These are concentrated in the existing `IMPORT` dataset (53573 total / 26773 orphan) and were not deleted or rewritten automatically. Payment integrity is clean (`0` orphan payments), duplicate customer IDPEL is `0`, and active unassigned tasks are `0`. This is intentionally surfaced as a data-governance warning for a later reconciliation/cleanup phase.
