export const STAFF_ROLES = ["ADMIN", "SUPERVISOR"] as const;

export type StaffRole = (typeof STAFF_ROLES)[number];

export function isStaffRole(role: unknown): role is StaffRole {
  return (
    typeof role === "string" &&
    (STAFF_ROLES as readonly string[]).includes(role.toUpperCase())
  );
}
