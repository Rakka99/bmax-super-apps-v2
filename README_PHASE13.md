# BMAX Super Apps — Phase 13 Billing Reconciliation

## Scope
- Safe reconciliation of imported orphan billings.
- Exact deterministic match by IDPEL parsed from `external_reference` (`IDPEL-PERIOD`).
- No automatic deletion.
- Every relink is recorded in `billing_reconciliation_log` and `audit_logs`.
- Production function restricted to authenticated ADMIN/SUPERVISOR.

## Operations
1. Call `preview_billing_reconciliation('YYYYMM')`.
2. Verify `safe_to_apply=true`, `deterministic_exact_idpel` equals expected candidates, and `ambiguous=0`.
3. Call `apply_billing_reconciliation('YYYYMM')` as ADMIN/SUPERVISOR.
4. Re-run Phase 12 integrity check.

## UI
No UI/theme/layout/navigation changes were made.
