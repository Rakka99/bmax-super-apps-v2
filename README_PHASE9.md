# BMAX Super Apps — Phase 9

## Field Operations & Task Activity

This phase adds server-authoritative field-task status transitions and activity events while preserving the existing UI theme, colors, components, navigation and layout.

### Added
- `update_field_task_status()` RPC with authenticated role/assignment checks.
- Task lifecycle: `ASSIGNED -> IN_PROGRESS -> COMPLETED/CANCELLED`.
- Automatic check-in/check-out timestamps on the server.
- GPS metadata captured in `field_task_events` when supplied.
- Operational summary RPC for total/assigned/in-progress/completed/cancelled and completion rate.
- Anonymous RPC execution explicitly revoked.

### UI constraint
No visual redesign was performed. Existing screens remain the presentation layer; the new logic is exposed through the repository for existing actions to consume.
