import { requireRole } from "@/lib/session";

export default async function SupervisorLayout({ children }: { children: React.ReactNode }) {
  await requireRole(["ADMIN", "SUPERVISOR"]);
  return children;
}
