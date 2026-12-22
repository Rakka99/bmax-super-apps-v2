import Link from "next/link";
import { notFound } from "next/navigation";
import { requireStaff } from "@/lib/auth";
import { ConfirmSubmit } from "../../../confirm-submit";
import { CustomerForm, type CustomerValues } from "../../customer-form";
import { deleteCustomer, saveCustomer } from "../../actions";

export default async function EditCustomerPage({
  params,
  searchParams,
}: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ error?: string }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const { supabase, profile } = await requireStaff();

  const { data: customer } = await supabase
    .from("customers")
    .select(
      "id,id_pelanggan,nama,alamat,tarif,daya,no_hp,no_meter,rbm_code,biller_id,status,wilayah,ulp_id",
    )
    .eq("id", id)
    .maybeSingle();

  if (!customer) {
    notFound();
  }

  const canChooseUlp = profile.role === "ADMIN" && !profile.ulp_id;
  const { data: ulps } = canChooseUlp
    ? await supabase.from("ulps").select("id,name,code").order("name")
    : { data: [] };

  const values: CustomerValues = {
    id: customer.id,
    id_pelanggan: customer.id_pelanggan ?? "",
    nama: customer.nama ?? "",
    alamat: customer.alamat ?? "",
    tarif: customer.tarif ?? "",
    daya: customer.daya != null ? String(customer.daya) : "",
    no_hp: customer.no_hp ?? "",
    no_meter: customer.no_meter ?? "",
    rbm_code: customer.rbm_code ?? "",
    biller_id: customer.biller_id ?? "",
    status: customer.status ?? "ACTIVE",
    wilayah: customer.wilayah ?? "",
    ulp_id: customer.ulp_id ?? "",
  };

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">Pelanggan · Ubah</p>
          <h2>{customer.nama}</h2>
          <p>
            IDPEL <span className="mono">{customer.id_pelanggan}</span>. Perubahan
            tunduk pada RLS cakupan ULP akun.
          </p>
        </div>
      </section>

      <CustomerForm
        action={saveCustomer}
        values={values}
        ulps={ulps ?? []}
        canChooseUlp={canChooseUlp}
        scopeLabel={customer.ulp_id ?? "Belum ada ULP"}
        error={query.error}
        submitLabel="Simpan perubahan"
      />

      {profile.role === "ADMIN" ? (
        <section className="panel form-panel" style={{ marginTop: "1rem" }}>
          <h3>Hapus pelanggan</h3>
          <p className="form-note">
            Hapus permanen. Tagihan yang masih terhubung akan menolak penghapusan
            karena foreign key.
          </p>
          <form action={deleteCustomer} className="form-actions">
            <input type="hidden" name="id" value={customer.id} />
            <ConfirmSubmit
              message={`Hapus pelanggan ${customer.id_pelanggan}? Tindakan ini permanen.`}
            >
              Hapus pelanggan
            </ConfirmSubmit>
            <Link className="button button-ghost" href="/dashboard/customers">
              Kembali
            </Link>
          </form>
        </section>
      ) : null}
    </main>
  );
}
