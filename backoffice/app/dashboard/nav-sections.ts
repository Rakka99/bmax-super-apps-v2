import type { NavItem } from "@/lib/features";

/** Menu inti yang tampil di grup "Main menu" sidebar. */
export const MAIN_HREFS = new Set([
  "/dashboard",
  "/dashboard/monitoring",
  "/dashboard/billings",
  "/dashboard/customers",
  "/dashboard/billers",
  "/dashboard/reports",
]);

export function splitNavItems(items: NavItem[]) {
  return {
    main: items.filter((item) => MAIN_HREFS.has(item.href)),
    other: items.filter((item) => !MAIN_HREFS.has(item.href)),
  };
}
