# BMAX Super Apps — Phase 6

## Production Data Pipeline & Master Pelanggan

Phase 6 hardens the data pipeline between raw import staging, master customers, and production billings.

### Implemented
- `public.customers` now stores `biller_id`, `ulp_id`, and `rbm_code` mapping fields.
- Deterministic Biller mapping from `username` / `kode_petugas` with one selected profile per customer.
- `refresh_master_customers()` RPC upserts the full customer master without mutating staging data.
- `merge_billing_master(period)` fixed to match `customer_import_staging` IDs against `customers.id_pelanggan`.
- Billing merge preserves `PAID` status while refreshing imported billing attributes.
- Dashboard/ranking SQL excludes orphan billing rows by joining against the production customer master.
- Added indexes for customer assignment and period/category/status reporting.
- Mobile repository exposes `runProductionMasterPipeline(period)` for controlled operational refreshes.
- Removed index-based fake field-task category/status generation.

### Live validation
- Customer staging rows processed: 145,758.
- Master customer rows upserted: 145,758.
- Biller mapping unmatched: 0.
- Billing staging period available: 202608 with 26,806 rows.
- Billing rows matched to master customers: 26,800.
- Unmatched billing rows: 6; these IDs are intentionally not fabricated into master customers.
- Existing legacy 202608 billing rows remain preserved; operational dashboard queries now ignore billing rows whose customer is not in the production master.

### Important
The 6 unmatched billing IDs are retained in staging and are not force-created as customers because their corresponding master customer records are absent from `customer_import_staging_v2`.
