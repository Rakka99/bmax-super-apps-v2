import { redirect } from "next/navigation";
import { getSession } from "@/lib/session";
import { roleHome } from "@/lib/nav";

export default async function HomePage() {
  const session = await getSession();
  redirect(session ? roleHome(session.role) : "/login");
}
