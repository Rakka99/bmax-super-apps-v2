"use server";

import { revalidatePath } from "next/cache";
import { redirect } from "next/navigation";
import { requireStaff } from "@/lib/auth";
import {
  crudTestDataAllowed,
  isCrudTestIdpel,
  isCrudTestPeriod,
} from "@/lib/test-data-guard";

const STATUSES = new Set(["PAID", "UNPAID"]);
const CATEGORIES = new Set(["PREVENTIF", "KOREKTIF", "IRISAN"]);

function text(formData: FormData, key: string) {
  return String(formData.get(key) ?? "").trim();
}

function fail(path: string, message: string): never {
  redirect(`${path}?error=${encodeURIComponent(message)}`);
}

function done(message: string): never {
  revalidatePath("/dashboard");
  revalidatePath("/dashboard/billings");
  redirect(`/dashboard/billings?ok=${encodeURIComponent(message)}`);
}

function money(raw: string, fallback: number | null = null) {
  const digits = raw.replace(/[^\d]/g, "");
  if (!digits) return fallback;
  const value = Number(digits);
  return Number.isFinite(value) ? value : fallback;
}

export async function saveBilling(formData: FormData) {
  const { supabase, profile } = await requireStaff();
  const id = text(formData, "id");
  const basePath = id
    ? `/dashboard/billings/${id}/edit`
    : "/dashboard/billings/new";

  const customerId = text(formData, "customer_id");
  const idPelanggan = text(formData, "id_pelanggan");
  if (!customerId && !idPelanggan) {
    fail(basePath, "IDPEL pelanggan wajib diisi.");
  }

  let customerQuery = supabase
    .from("customers")
    .select("id,id_pelanggan,biller_id,rbm_code,ulp_id");

  customerQuery = customerId
    ? customerQuery.eq("id", customerId)
    : customerQuery.eq("id_pelanggan", idPelanggan);

  const { data: customer, error: customerError } =
    await customerQuery.maybeSingle();

  if (customerError || !customer) {
    fail(basePath, "Pelanggan tidak ditemukan dalam cakupan akun.");
  }
  if (!customer.biller_id) {
    fail(
      basePath,
      "Pelanggan belum memiliki biller. Lengkapi biller pada data pelanggan terlebih dahulu.",
    );
  }

  const period = text(formData, "period").replace("-", "");
  if (!/^\d{6}$/.test(period)) {
    fail(basePath, "Periode harus berupa bulan yang valid (YYYY-MM).");
  }
  if (
    (isCrudTestIdpel(customer.id_pelanggan) || isCrudTestPeriod(period)) &&
    !crudTestDataAllowed()
  ) {
    fail(
      basePath,
      "Tagihan data uji (IDPEL UJI/209912) tidak boleh dibuat di produksi.",
    );
  }

  const status = text(formData, "status").toUpperCase();
  const category = text(formData, "category").toUpperCase();
  if (!STATUSES.has(status)) fail(basePath, "Status tagihan tidak valid.");
  if (!CATEGORIES.has(category)) fail(basePath, "Kategori tagihan tidak valid.");

  const amount = money(text(formData, "amount"));
  const adminBank = money(text(formData, "admin_bank"), 0) ?? 0;
  const penalty = money(text(formData, "penalty"), 0) ?? 0;
  if (amount === null || amount < 0) {
    fail(basePath, "RPTAG wajib diisi dengan angka yang valid.");
  }

  const dueDate = text(formData, "due_date");
  if (dueDate && !/^\d{4}-\d{2}-\d{2}$/.test(dueDate)) {
    fail(basePath, "Tanggal jatuh tempo tidak valid.");
  }

  const payload = {
    customer_id: customer.id,
    period,
    amount,
    admin_bank: adminBank,
    penalty,
    status,
    category,
    due_date: dueDate || null,
    // Trigger database mewajibkan biller tagihan sama dengan biller pelanggan.
    biller_id: customer.biller_id,
    rbm_code: text(formData, "rbm_code") || customer.rbm_code || null,
    ulp_id: profile.ulp_id ?? customer.ulp_id ?? null,
    source: "MANUAL",
  };

  if (id) {
    const { data, error } = await supabase
      .from("billings")
      .update(payload)
      .eq("id", id)
      .select("id")
      .maybeSingle();

    if (error || !data) {
      console.error("saveBilling update:", error?.message);
      fail(
        basePath,
        error?.code === "23505"
          ? "Tagihan untuk pelanggan dan periode ini sudah ada."
          : "Tagihan tidak dapat diubah. Pastikan berada dalam cakupan akun.",
      );
    }

    done(`Tagihan ${customer.id_pelanggan} periode ${period} diperbarui.`);
  }

  const { data, error } = await supabase
    .from("billings")
    .insert(payload)
    .select("id")
    .maybeSingle();

  if (error || !data) {
    console.error("saveBilling insert:", error?.message);
    fail(
      basePath,
      error?.code === "23505"
        ? "Tagihan untuk pelanggan dan periode ini sudah ada."
        : "Tagihan tidak dapat ditambahkan. Periksa ULP dan data wajib.",
    );
  }

  done(`Tagihan ${customer.id_pelanggan} periode ${period} ditambahkan.`);
}

export async function deleteBilling(formData: FormData) {
  const { supabase, profile } = await requireStaff();
  const id = text(formData, "id");

  if (profile.role !== "ADMIN") {
    fail(
      `/dashboard/billings/${id}/edit`,
      "Hanya ADMIN yang boleh menghapus tagihan.",
    );
  }
  if (!id) {
    fail("/dashboard/billings", "ID tagihan tidak valid.");
  }

  const { data, error } = await supabase
    .from("billings")
    .delete()
    .eq("id", id)
    .select("id")
    .maybeSingle();

  if (error || !data) {
    console.error("deleteBilling:", error?.message);
    fail(
      `/dashboard/billings/${id}/edit`,
      "Tagihan tidak dapat dihapus. Pastikan berada dalam cakupan akun.",
    );
  }

  done("Tagihan dihapus.");
}
