import { requireStaff } from "@/lib/auth";
import { BillingForm, type BillingValues } from "../billing-form";
import { saveBilling } from "../actions";

function monthValue() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}`;
}

const EMPTY: BillingValues = {
  id_pelanggan: "",
  period: monthValue(),
  amount: "",
  admin_bank: "0",
  penalty: "0",
  status: "UNPAID",
  category: "PREVENTIF",
  due_date: "",
  biller_id: "",
  rbm_code: "",
};

export default async function NewBillingPage({
  searchParams,
}: {
  searchParams: Promise<{ error?: string; id_pelanggan?: string }>;
}) {
  const params = await searchParams;
  await requireStaff();

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">Tagihan · Tambah</p>
          <h2>Buat tagihan periode baru.</h2>
          <p>
            Masukkan IDPEL yang berada dalam cakupan akun. Kombinasi pelanggan
            dan periode harus unik; total invoice dihitung dari RPTAG + admin
            bank + denda.
          </p>
        </div>
      </section>

      <BillingForm
        action={saveBilling}
        values={{ ...EMPTY, id_pelanggan: params.id_pelanggan ?? "" }}
        error={params.error}
        submitLabel="Simpan tagihan"
        isEdit={false}
      />
    </main>
  );
}
