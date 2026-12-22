# BMAX SuperApps — Biller Complete Data Scope Fix

Date: 2026-09-06

## Root cause confirmed

The Android repository was warming Room with only one page at startup:
`warmCustomerCache(maxPages = 1, pageSize = 50)`.
As a result, `allCustomers` was sourced from Room and downstream screens could see only the first 50 cached customers.

## Database verification

No production table/column/schema change was required.

The live database was verified to have:
- 106 active BILLER profiles.
- All 106 active BILLER profiles have a valid `biller_id` with customer ownership rows.
- No active BILLER profile is missing `biller_id`.
- Example Biller `53511.wildan`: 1,285 customers and 252 billings.

Existing RLS and operational RPCs already use authenticated `profiles.biller_id` for BILLER scope.

## Android changes

1. Biller login now performs a complete paginated customer synchronization after profile hydration.
2. Pagination uses 100 rows per request (the existing RPC maximum) and continues until the final page.
3. Full remote results are accumulated before replacing the current Biller's Room customer cache.
4. The current Biller's existing cache is replaced only after the full remote dataset is retrieved successfully.
5. `allCustomers` is now derived from the existing Room Flow but scoped by the authenticated `currentUser` for BILLER role.
6. This prevents Room rows from another Biller from appearing in the logged-in Biller UI.
7. Manual customer refresh uses the same complete pagination path.
8. Restored authenticated Biller sessions also rehydrate and perform a complete customer sync.
9. A Mutex prevents overlapping complete customer syncs.
10. Admin/Supervisor existing Room behavior is not globally replaced; the change is specifically scoped to BILLER completeness/isolation.

## Existing structures preserved

- Database tables/columns preserved.
- Supabase Auth preserved.
- RLS preserved.
- Existing RPC signatures preserved.
- Repository architecture preserved.
- ViewModel/navigation structure preserved.
- No new database architecture created.
- No production data changed/deleted.
- No dummy data introduced.
- No secrets introduced.

## Expected Biller flow

Auth UID
→ profiles
→ authenticated biller_id
→ search_operational_customers pages
→ complete customer dataset
→ current Biller Room cache
→ existing ViewModels/UI

## Verification target

For `53511.wildan`:
- customer scope target: 1,285
- billing scope target: 252

The Android customer cache is no longer intentionally limited to the first 50 rows.

## Build note

Full Gradle compilation was not executed in this environment because the source package does not include `gradle/wrapper/gradle-wrapper.jar` and an Android SDK/system Gradle toolchain is unavailable.
