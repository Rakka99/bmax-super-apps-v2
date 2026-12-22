# Bmax SuperApps — Monitoring & Trend Live Patch (2026-09-17)

## Scope
This patch is limited to the Monitoring & Trend Billing flow and does not change the existing database schema, tables, columns, authentication, navigation, or application architecture.

## Changes
- `BillingMonitoringViewModel.kt`
  - Added a single monitoring-specific polling loop at 10 seconds.
  - Added a `Mutex` to prevent overlapping monitoring refresh requests.
  - Manual refresh now refreshes only the monitoring aggregate data instead of triggering a full billing data refresh.
  - Updates a dedicated `lastMonitoringRefreshTime` only after both monitoring RPCs succeed.
  - Keeps existing DataSyncManager refresh events as a compatibility trigger.
- `ReportScreen.kt`
  - The live timestamp now reflects the last successful Monitoring RPC refresh.
- `phase_50_monitoring_current_period_reconciliation.sql`
  - Keeps `synced_at` as the inquiry-time source with `created_at` fallback.
  - Restricts Monitoring summary/trend to the billing period represented by each selected range's end timestamp.
  - No table/column/schema changes.

## Database validation
Production Supabase monitoring functions were updated with the same logic.
The current `202609` billing population remains the source of truth for valid billing monitoring.

## Build status
The included source contains the requested patch. A local Gradle build was not completed in this environment because the wrapper needs to download Gradle 9.3.1 and outbound access to `services.gradle.org` is unavailable here.
