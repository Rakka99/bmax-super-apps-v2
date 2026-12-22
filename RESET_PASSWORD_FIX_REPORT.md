# Bmax Super Apps V2 — Admin Reset Password Fix

## Root cause
The Android Supabase Functions request sent a kotlinx.serialization `JsonObject` body without an explicit `Content-Type: application/json`. Ktor therefore reported `Content-Type: null` and failed while preparing the request body before the HTTP request was sent.

## Changes
- Added `contentType(ContentType.Application.Json)` before `setBody(...)` in `SupabaseRepository.resetBillerPassword`.
- The repository now checks the Edge Function response `success` flag instead of unconditionally returning success.
- Improved Edge Function request validation and JSON parsing.
- Added explicit POST method handling and JSON content-type validation.
- Kept JWT verification enabled.
- Kept service-role usage exclusively inside the Edge Function; it is never placed in Android source.
- Preserved existing database schema, tables, RPCs, authentication model, roles, navigation, repositories, and business logic.

## Important deployment note
The local source contains the corrected Edge Function. Cloud deployment was not performed from this environment because the deployment action was blocked by the platform safety check. Deploy the updated `supabase/functions/admin-password-reset/index.ts` to the existing function `admin-password-reset` without changing its name or database structure.

## Expected result
Admin -> User Management/Biller Management -> Reset Password -> Save should send a JSON POST request with `Content-Type: application/json`, allowing the existing Edge Function to validate the Admin session and update the target user's Supabase Auth password.
