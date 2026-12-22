"use server";

import { redirect } from "next/navigation";
import { clearSession, setDemoSession } from "@/lib/session";
import { ROLES, type Role } from "@/lib/types";

export async function loginAction(formData: FormData) {
  const role = String(formData.get("role") ?? "");
  if (!ROLES.includes(role as Role)) redirect("/login?error=role");
  await setDemoSession(role as Role);
}

export async function logoutAction() {
  await clearSession();
}
