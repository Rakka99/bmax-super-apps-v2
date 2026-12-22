"use server";

import { revalidatePath } from "next/cache";
import { redirect } from "next/navigation";
import { requireStaff } from "@/lib/auth";

function fail(code: string): never {
  redirect(`/dashboard/broadcast?error=${code}`);
}

function mapRpcError(message: string) {
  const value = message.toUpperCase();

  if (value.includes("FORBIDDEN_GLOBAL_OPERATION")) return "forbidden_global";
  if (value.includes("FORBIDDEN_ALL")) return "forbidden_all";
  if (value.includes("NO_ULP_SCOPE")) return "no_ulp_scope";
  if (value.includes("NO_PRIORITY_RECIPIENTS")) return "no_priority_recipients";
  if (value.includes("RATE_LIMITED")) return "rate_limited";
  if (value.includes("INVALID_TITLE")) return "invalid_title";
  if (value.includes("INVALID_MESSAGE")) return "invalid_message";
  if (value.includes("INVALID_SCOPE")) return "invalid_scope";
  if (value.includes("FORBIDDEN")) return "forbidden";
  if (value.includes("AUTH_REQUIRED")) return "auth_required";

  return "send_failed";
}

export async function sendBroadcastAction(formData: FormData) {
  const { supabase } = await requireStaff();

  const title = String(formData.get("title") ?? "").trim();
  const message = String(formData.get("message") ?? "").trim();
  const scope = String(formData.get("scope") ?? "").trim();

  if (!title) fail("invalid_title");
  if (!message) fail("invalid_message");
  if (scope !== "ULP_BILLERS" && scope !== "ALL_BILLERS") {
    fail("invalid_scope");
  }

  const { data, error } = await supabase.rpc("backoffice_send_broadcast", {
    p_title: title,
    p_message: message,
    p_scope: scope,
  });

  if (error) {
    fail(mapRpcError(error.message));
  }

  const result =
    data && typeof data === "object"
      ? (data as Record<string, unknown>)
      : {};
  const count = Number(result.recipient_count ?? 0);
  const safeCount = Number.isFinite(count) ? count : 0;

  revalidatePath("/dashboard/broadcast");
  redirect(`/dashboard/broadcast?ok=sent&count=${safeCount}`);
}
