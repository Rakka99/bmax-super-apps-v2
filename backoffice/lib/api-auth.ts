import { createSupabaseServerClient } from "./supabase/server";
import { isStaffRole, type StaffRole } from "./roles";

export type ApiStaffProfile = {
  id: string;
  role: StaffRole;
  active: boolean;
  ulp_id: string | null;
  biller_id: string | null;
};

/**
 * Guard untuk route handler. Berbeda dari requireStaff(), fungsi ini tidak
 * melakukan redirect HTML; request tanpa sesi/staff aktif mendapat 401/403.
 */
export async function getApiStaff() {
  const supabase = await createSupabaseServerClient();
  const {
    data: { user },
  } = await supabase.auth.getUser();

  if (!user) {
    return null;
  }

  const { data } = await supabase
    .from("profiles")
    .select("id,role,active,ulp_id,biller_id")
    .eq("id", user.id)
    .maybeSingle();

  const role = String(data?.role ?? "").toUpperCase();

  if (!data || data.active !== true || !isStaffRole(role)) {
    return null;
  }

  return {
    supabase,
    profile: {
      id: data.id,
      role,
      active: data.active,
      ulp_id: data.ulp_id ?? null,
      biller_id: data.biller_id ?? null,
    } satisfies ApiStaffProfile,
  };
}
