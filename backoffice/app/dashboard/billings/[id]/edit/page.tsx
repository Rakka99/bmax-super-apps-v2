import Link from "next/link";
import { notFound } from "next/navigation";
import { requireStaff } from "@/lib/auth";
import { ConfirmSubmit } from "../../../confirm-submit";
import { BillingForm, type BillingValues } from "../../billing-form";
import { deleteBilling, saveBilling } from "../../actions";

export default async function EditBillingPage({
  params,
  searchParams,
}: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ error?: string }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const { supabase, profile } = await requireStaff();

  const { data: billing } = await supabase
    .from("billings")
    .select(
      "id,customer_id,period,amount,admin_bank,penalty,status,category,due_date,biller_id,rbm_code,customers!inner(id_pelanggan)",
    )
    .eq("id", id)
    .maybeSingle();

  if (!billing) notFound();

  const related = Array.isArray(billing.customers)
    ? billing.customers[0]
    : billing.customers;

  const period = String(billing.period ?? "");
  const values: BillingValues = {
    id: billing.id,
    customer_id: billing.customer_id,
    id_pelanggan: related?.id_pelanggan ?? "",
    period: period.length === 6 ? `${period.slice(0, 4)}-${period.slice(4)}` : "",
    amount: billing.amount != null ? String(billing.amount) : "",
    admin_bank: billing.admin_bank != null ? String(billing.admin_bank) : "0",
    penalty: billing.penalty != null ? String(billing.penalty) : "0",
    status: billing.status ?? "UNPAID",
    category: billing.category ?? "PREVENTIF",
    due_date: billing.due_date ?? "",
    biller_id: billing.biller_id ?? "",
    rbm_code: billing.rbm_code ?? "",
  };

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">Tagihan · Ubah</p>
          <h2>
            {related?.id_pelanggan ?? "Tagihan"} · {period}
          </h2>
          <p>Perubahan tunduk pada RLS cakupan ULP akun.</p>
        </div>
      </section>

      <BillingForm
        action={saveBilling}
        values={values}
        error={query.error}
        submitLabel="Simpan perubahan"
        isEdit
      />

      {profile.role === "ADMIN" ? (
        <section className="panel form-panel" style={{ marginTop: "1rem" }}>
          <h3>Hapus tagihan</h3>
          <p className="form-note">
            Hapus permanen tagihan pelanggan ini pada periode tersebut.
          </p>
          <form action={deleteBilling} className="form-actions">
            <input type="hidden" name="id" value={billing.id} />
            <ConfirmSubmit message="Hapus tagihan ini? Tindakan permanen.">
              Hapus tagihan
            </ConfirmSubmit>
            <Link className="button button-ghost" href="/dashboard/billings">
              Kembali
            </Link>
          </form>
        </section>
      ) : null}
    </main>
  );
}
