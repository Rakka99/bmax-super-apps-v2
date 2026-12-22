# BMAX Super Apps — Phase 25

## Production Hardening & Demo-Data Sanitization

This phase preserves the existing visual theme, colors, layout, navigation and component structure.

### Changes
- Removed production-facing fake 2024 payment-period fallbacks.
- Removed fake biller balance amount from the payment method label.
- Removed named fake dashboard activity fallback customers.
- Removed fake 20 May 2024 sync timestamp.
- Replaced hardcoded sync module record counts with server-backed wording.
- Reasserted authenticated-only execution for the Phase 24 privileged reconciliation RPC.

### Security contract
`execute_and_verify_billing_reconciliation(text)` remains:
- authenticated-only
- ADMIN/SUPERVISOR checked inside the function
- `search_path = ''`
- atomic verification before/after relinking

### Important
Phase 25 does not claim the 202608 orphan billing rows are zero. The final zero-orphan state must be verified from an authenticated ADMIN/SUPERVISOR session.
