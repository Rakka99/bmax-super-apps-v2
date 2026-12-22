"use server";

import { revalidatePath } from "next/cache";
import { redirect } from "next/navigation";
import { requireStaff } from "@/lib/auth";
import { crudTestDataAllowed, isCrudTestIdpel } from "@/lib/test-data-guard";

const CUSTOMER_STATUS = new Set(["ACTIVE", "INACTIVE"]);

function text(formData: FormData, key: string) {
  return String(formData.get(key) ?? "").trim();
}

function fail(path: string, message: string): never {
  redirect(`${path}?error=${encodeURIComponent(message)}`);
}

function done(message: string): never {
  revalidatePath("/dashboard");
  revalidatePath("/dashboard/customers");
  redirect(`/dashboard/customers?ok=${encodeURIComponent(message)}`);
}

function parseDaya(raw: string) {
  const digits = raw.replace(/[^\d]/g, "");
  const value = digits ? Number(digits) : NaN;
  return Number.isInteger(value) && value >= 0 ? value : null;
}

export async function saveCustomer(formData: FormData) {
  const { supabase, profile } = await requireStaff();
  const id = text(formData, "id");
  const basePath = id
    ? `/dashboard/customers/${id}/edit`
    : "/dashboard/customers/new";

  const idPelanggan = text(formData, "id_pelanggan");
  const nama = text(formData, "nama");
  const alamat = text(formData, "alamat");
  const tarif = text(formData, "tarif");
  const daya = parseDaya(text(formData, "daya"));
  const status = text(formData, "status").toUpperCase();

  if (!idPelanggan || !nama || !alamat || !tarif) {
    fail(basePath, "IDPEL, nama, alamat, dan tarif wajib diisi.");
  }
  if (isCrudTestIdpel(idPelanggan) && !crudTestDataAllowed()) {
    fail(
      basePath,
      "IDPEL berawalan UJI hanya untuk pengujian dan tidak boleh dibuat di produksi.",
    );
  }
  if (daya === null) {
    fail(basePath, "Daya harus berupa angka VA yang valid.");
  }
  if (!CUSTOMER_STATUS.has(status)) {
    fail(basePath, "Status pelanggan tidak valid.");
  }

  const canChooseUlp = profile.role === "ADMIN" && !profile.ulp_id;
  const ulpId = canChooseUlp
    ? text(formData, "ulp_id") || null
    : profile.ulp_id;

  const payload = {
    id_pelanggan: idPelanggan,
    nama,
    alamat,
    tarif,
    daya,
    status,
    no_hp: text(formData, "no_hp") || null,
    no_meter: text(formData, "no_meter") || null,
    rbm_code: text(formData, "rbm_code") || null,
    biller_id: text(formData, "biller_id") || null,
    wilayah: text(formData, "wilayah") || null,
    ulp_id: ulpId,
  };

  if (id) {
    const { data, error } = await supabase
      .from("customers")
      .update(payload)
      .eq("id", id)
      .select("id")
      .maybeSingle();

    if (error || !data) {
      console.error("saveCustomer update:", error?.message);
      fail(
        basePath,
        error?.code === "23505"
          ? "IDPEL sudah dipakai pelanggan lain."
          : "Pelanggan tidak dapat diubah. Pastikan data berada dalam cakupan akun.",
      );
    }

    done(`Pelanggan ${idPelanggan} diperbarui.`);
  }

  const { data, error } = await supabase
    .from("customers")
    .insert(payload)
    .select("id")
    .maybeSingle();

  if (error || !data) {
    console.error("saveCustomer insert:", error?.message);
    fail(
      basePath,
      error?.code === "23505"
        ? "IDPEL sudah dipakai pelanggan lain."
        : "Pelanggan tidak dapat ditambahkan. Periksa ULP dan data wajib.",
    );
  }

  done(`Pelanggan ${idPelanggan} ditambahkan.`);
}

export async function deleteCustomer(formData: FormData) {
  const { supabase, profile } = await requireStaff();
  const id = text(formData, "id");

  if (profile.role !== "ADMIN") {
    fail(
      `/dashboard/customers/${id}/edit`,
      "Hanya ADMIN yang boleh menghapus pelanggan.",
    );
  }
  if (!id) {
    fail("/dashboard/customers", "ID pelanggan tidak valid.");
  }

  const { data, error } = await supabase
    .from("customers")
    .delete()
    .eq("id", id)
    .select("id")
    .maybeSingle();

  if (error || !data) {
    console.error("deleteCustomer:", error?.message);
    fail(
      `/dashboard/customers/${id}/edit`,
      "Pelanggan tidak dapat dihapus. Pastikan berada dalam cakupan dan tidak dipakai tagihan.",
    );
  }

  done("Pelanggan dihapus.");
}
