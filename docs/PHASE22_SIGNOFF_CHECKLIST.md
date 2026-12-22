# Phase 22 Sign-off Checklist

- [x] Authorization source verified: `public.profiles`
- [x] Reconciliation RPC requires authenticated user
- [x] Admin/Supervisor authorization enforced
- [x] Anonymous EXECUTE revoked
- [x] SECURITY DEFINER search_path pinned to empty
- [x] Reconciliation log uses actual production columns
- [x] Reconciliation indexes installed
- [x] Android authenticated executor added
- [x] UI preserved
- [x] Duplicate IDPEL = 0
- [x] Orphan payment = 0
- [x] Active task without assignment = 0
- [ ] Execute `apply_billing_reconciliation('202608')` from authenticated Admin/Supervisor session
- [ ] Re-run `run_operational_integrity_check()` and verify `orphan_billing = 0`
- [ ] Compare dashboard/report totals after reconciliation
- [ ] Build signed Release APK
- [ ] Build signed Release AAB
- [ ] Install and smoke-test authenticated flows
