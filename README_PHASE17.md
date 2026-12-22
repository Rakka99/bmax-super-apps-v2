# BMAX Super Apps — Phase 17

## Operational Reporting & Export

- Added authenticated `get_operational_report(period)` RPC.
- Reports are server-authoritative and scoped by role: ADMIN/SUPERVISOR/MANAGER see the operational scope; Biller is restricted to their `profiles.biller_id`.
- Metrics: billing totals, paid/unpaid, amounts, collection rate, field visits, PDIL, pending PDIL, reconciliation audit count, and remaining orphan billing.
- Added Android DTO and repository access.
- Added CSV serialization utility without changing the existing visual theme, colors, navigation, layout, or components.

## Verification

The RPC requires an authenticated active profile and validates `YYYYMM` periods. It does not use service-role credentials in the Android client.
