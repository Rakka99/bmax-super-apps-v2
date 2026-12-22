# BMAX Super Apps — Phase 11

## Notification & Approval Center

Preserves the existing UI/theme/layout/navigation. This phase adds only operational data and business logic.

### Supabase
- `user_notifications` table with RLS: each authenticated user can read/update only their notifications.
- Realtime enabled on `user_notifications`.
- `pdil_records.submitted_by` records the Biller who submitted the PDIL.
- PDIL submission now stores `submitted_by` and leaves `verified_by` empty until review.
- New PDIL submission notifies active Supervisor/Admin accounts.
- Approval/rejection notifies the original submitter.
- PDIL approval transaction updates master customer data atomically.
- Review rejects double-processing and restricts approval/rejection to active Supervisor/Admin.
- Client cannot directly insert notifications.

### Android
- Room database upgraded to version 4.
- New `NotificationEntity` + `NotificationDao`.
- `BmaxRepository.unreadNotificationCount`, `notifications`, and `unreadNotifications` expose notification state for existing UI components/future wiring.
- Notifications are warmed from Supabase after session restore.
- Realtime notification changes refresh the local cache.
- `markNotificationRead()` updates server and local state.
- Logout clears local notifications.

### Important
No visual redesign was introduced in Phase 11.
