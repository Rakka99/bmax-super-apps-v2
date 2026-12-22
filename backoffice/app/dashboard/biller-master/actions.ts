"use server";

import { revalidatePath } from "next/cache";
import { redirect } from "next/navigation";
import { requireAdmin } from "@/lib/auth";

function text(formData: FormData, key: string) {
  return String(formData.get(key) ?? "").trim();
}

function fail(path: string, message: string): never {
  redirect(`${path}?error=${encodeURIComponent(message)}`);
}

function done(message: string): never {
  revalidatePath("/dashboard/biller-master");
  redirect(`/dashboard/biller-master?ok=${encodeURIComponent(message)}`);
}

export async function saveBillerMaster(formData: FormData) {
  const { supabase } = await requireAdmin();
  const id = text(formData, "id");
  const basePath = id
    ? `/dashboard/biller-master/${id}/edit`
    : "/dashboard/biller-master/new";

  const fullName = text(formData, "full_name");
  const kodePetugas = text(formData, "kode_petugas");
  if (!fullName || !kodePetugas) {
    fail(basePath, "Nama lengkap dan kode petugas wajib diisi.");
  }

  const payload = {
    full_name: fullName,
    username: text(formData, "username") || null,
    kode_petugas: kodePetugas,
    active: formData.get("active") === "on",
  };

  if (id) {
    const { data, error } = await supabase
      .from("biller_master")
      .update(payload)
      .eq("id", id)
      .select("id")
      .maybeSingle();

    if (error || !data) {
      console.error("saveBillerMaster update:", error?.message);
      fail(
        basePath,
        error?.code === "23505"
          ? "Username biller master sudah dipakai."
          : "Biller master tidak dapat diubah.",
      );
    }
    done(`Biller master ${fullName} diperbarui.`);
  }

  const { data, error } = await supabase
    .from("biller_master")
    .insert(payload)
    .select("id")
    .maybeSingle();

  if (error || !data) {
    console.error("saveBillerMaster insert:", error?.message);
    fail(
      basePath,
      error?.code === "23505"
        ? "Username biller master sudah dipakai."
        : "Biller master tidak dapat ditambahkan.",
    );
  }
  done(`Biller master ${fullName} ditambahkan.`);
}

export async function deleteBillerMaster(formData: FormData) {
  const { supabase } = await requireAdmin();
  const id = text(formData, "id");

  const { data, error } = await supabase
    .from("biller_master")
    .delete()
    .eq("id", id)
    .select("id")
    .maybeSingle();

  if (error || !data) {
    console.error("deleteBillerMaster:", error?.message);
    fail(
      `/dashboard/biller-master/${id}/edit`,
      "Biller master tidak dapat dihapus.",
    );
  }
  done("Biller master dihapus.");
}
