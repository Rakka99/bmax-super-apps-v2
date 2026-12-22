import { redirect } from "next/navigation";
import { cache } from "react";
import { createSupabaseServerClient } from "./supabase/server";
import { isStaffRole, type StaffRole } from "./roles";

export interface StaffProfile {
  id: string;
  email: string;
  full_name: string;
  role: StaffRole;
  active: boolean | null;
  ulp_id: string | null;
  biller_id: string | null;
  region_id: string | null;
  username: string | null;
}

/**
 * Authoritative staff guard for protected Server Components and Actions.
 * Proxy only checks whether a session exists; this function checks the
 * profile row so a BILLER or inactive account cannot open the dashboard.
 */
export const requireStaff = cache(async () => {
  const supabase = await createSupabaseServerClient();
  const {
    data: { user },
    error: authError,
  } = await supabase.auth.getUser();

  if (authError || !user) {
    redirect("/login");
  }

  const { data, error: profileError } = await supabase
    .from("profiles")
    .select(
      "id,email,full_name,role,active,ulp_id,biller_id,region_id,username",
    )
    .eq("id", user.id)
    .maybeSingle();

  const role = String(data?.role ?? "").toUpperCase();

  if (
    profileError ||
    !data ||
    data.active !== true ||
    !isStaffRole(role)
  ) {
    redirect("/forbidden");
  }

  const profile: StaffProfile = {
    ...(data as Omit<StaffProfile, "role">),
    role,
  };

  return { supabase, user, profile };
});

/**
 * Guard untuk halaman/aksi yang hanya boleh dibuka ADMIN. Menolak akses langsung,
 * bukan hanya menyembunyikan menu. RPC/RLS tetap menjadi kontrol otoritatif.
 */
export async function requireAdmin() {
  const context = await requireStaff();

  if (context.profile.role !== "ADMIN") {
    redirect("/forbidden?reason=admin");
  }

  return context;
}

/**
 * Cached per request so layout and page share one query for the same ULP.
 */
export const getUlpById = cache(async (ulpId: string) => {
  const supabase = await createSupabaseServerClient();
  const { data } = await supabase
    .from("ulps")
    .select("name,code")
    .eq("id", ulpId)
    .maybeSingle();

  return data ?? null;
});
