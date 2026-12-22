# BMAX Super Apps — Phase 15
## Scheduler & Auto Reconciliation

Phase 15 adds controlled scheduled billing reconciliation without changing the existing UI.

### Production database
- `billing_scheduler_config`: scheduler configuration and last-run state.
- `billing_scheduler_runs`: immutable operational run history.
- `run_scheduled_billing_reconciliation(period)`: authenticated ADMIN/SUPERVISOR RPC.
- Exact IDPEL matching only.
- Ambiguous IDPEL is skipped.
- No billing deletion.
- Every run is audited through `audit_logs`.

### Android
- `BillingSchedulerWorker` uses WorkManager with network connectivity.
- Unique periodic work prevents duplicate scheduler registrations.
- Worker invokes the server-authoritative reconciliation RPC.
- Failed runs retry using WorkManager.
- Existing UI/theme/layout/navigation/components are untouched.

### Important operational note
Supabase `pg_cron`/`pg_net` were not installed on the project when Phase 15 was checked. Therefore the safe default is an Android WorkManager scheduler, plus a server RPC that can later be invoked by a trusted server-side scheduler/Edge Function without changing the database contract.

The scheduled job is intentionally limited to exact reconciliation. It does not auto-publish arbitrary imported rows and does not delete orphan billing records.
