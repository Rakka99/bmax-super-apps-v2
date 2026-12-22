"use server";

import { revalidatePath } from "next/cache";
import { redirect } from "next/navigation";
import { requireStaff } from "@/lib/auth";

function text(formData: FormData, key: string) {
  return String(formData.get(key) ?? "").trim();
}

export async function saveBillerProfile(formData: FormData) {
  const { supabase, profile } = await requireStaff();
  const id = text(formData, "id");

  if (profile.role !== "ADMIN") {
    redirect(
      `/dashboard/billers?error=${encodeURIComponent(
        "Hanya ADMIN yang boleh mengubah profil biller.",
      )}`,
    );
  }
  if (!id) {
    redirect("/dashboard/billers?error=ID%20profil%20tidak%20valid.");
  }

  const { data: target } = await supabase
    .from("profiles")
    .select("id,role")
    .eq("id", id)
    .maybeSingle();

  if (!target || String(target.role).toUpperCase() !== "BILLER") {
    redirect(
      `/dashboard/billers?error=${encodeURIComponent(
        "Profil bukan biller atau di luar cakupan akun.",
      )}`,
    );
  }

  const fullName = text(formData, "full_name");
  if (!fullName) {
    redirect(
      `/dashboard/billers/${id}/edit?error=${encodeURIComponent(
        "Nama lengkap wajib diisi.",
      )}`,
    );
  }

  const { data, error } = await supabase
    .from("profiles")
    .update({
      full_name: fullName,
      username: text(formData, "username") || null,
      biller_id: text(formData, "biller_id") || null,
      ulp_id: text(formData, "ulp_id") || null,
      active: formData.get("active") === "on",
    })
    .eq("id", id)
    .select("id")
    .maybeSingle();

  if (error || !data) {
    console.error("saveBillerProfile:", error?.message);
    redirect(
      `/dashboard/billers/${id}/edit?error=${encodeURIComponent(
        error?.code === "23505"
          ? "Username atau kode biller sudah dipakai."
          : "Profil biller tidak dapat diubah.",
      )}`,
    );
  }

  revalidatePath("/dashboard/billers");
  redirect(`/dashboard/billers?ok=${encodeURIComponent("Profil biller diperbarui.")}`);
}
