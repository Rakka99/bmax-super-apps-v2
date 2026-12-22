# BMAX Super Apps — Phase 5

Operational dashboard and ranking are now designed around server-side aggregates with real-time refresh triggers.

Implemented:
- Supabase RPC `get_operational_dashboard_stats()` with role-aware scope.
- Supabase RPC `get_operational_biller_rankings(scope)` for Wilayah/ULP leaderboard.
- Realtime publication additions for billings, payments, field_visits, and pdil_records.
- Android repository StateFlows for dashboard and rankings.
- Dashboard hardcoded production/demo values removed.
- Ranking screen no longer snapshots empty lists; it observes repository state.
- Realtime changes trigger a fresh aggregate read.

Note: applying `supabase/migrations/phase_5_realtime_dashboard.sql` to the production project is required before the new RPC calls can succeed. The Android app intentionally surfaces zero/empty operational metrics until the server returns data; it does not fall back to demo numbers.
