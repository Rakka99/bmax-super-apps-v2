# Phase 27 — Production Observability & Disaster-Recovery Readiness

- Added authenticated `get_production_health()` RPC.
- ADMIN/SUPERVISOR only; SECURITY DEFINER with empty search_path.
- Returns authoritative customer, billing, payment and integrity counters.
- Added Android DTO and repository access without changing UI.
- Health is unhealthy if orphan billing, orphan payment, or active unassigned field tasks exist.
- `pending_sync` is reserved for a future server-side outbox metric; Android WorkManager remains authoritative for local pending sync.
- No service-role credentials are embedded in the client.
