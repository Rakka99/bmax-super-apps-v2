# BMAX Super Apps — Phase 8

## Field Operations & GPS

This phase preserves the existing Compose theme, colors, component styling, navigation, and layout. Changes are operational only:

- Requests runtime location permission using the existing screen.
- Obtains a fresh high-accuracy device GPS fix before saving a visit.
- Requires operational accuracy of <=100 m for check-in submission.
- Uses the actual device coordinate instead of the stored customer coordinate.
- Adds a 250 m local geofence guard when a real customer target coordinate exists.
- Keeps offline-first Visit storage; SyncWorker sends the same record later.
- Adds a server-side 250 m geofence validation to `record_field_visit`.
- Production Room creation no longer seeds demo data; debug seeding remains available only in DEBUG builds.

### Server migration
Apply `supabase/migrations/phase_8_field_gps_geofence.sql` to the connected Supabase project before production deployment.
