import { requireStaff } from "@/lib/auth";
import { CustomerForm, type CustomerValues } from "../customer-form";
import { saveCustomer } from "../actions";

const EMPTY: CustomerValues = {
  id_pelanggan: "",
  nama: "",
  alamat: "",
  tarif: "",
  daya: "",
  no_hp: "",
  no_meter: "",
  rbm_code: "",
  biller_id: "",
  status: "ACTIVE",
  wilayah: "",
  ulp_id: "",
};

export default async function NewCustomerPage({
  searchParams,
}: {
  searchParams: Promise<{ error?: string }>;
}) {
  const params = await searchParams;
  const { supabase, profile } = await requireStaff();
  const canChooseUlp = profile.role === "ADMIN" && !profile.ulp_id;

  const { data: ulps } = canChooseUlp
    ? await supabase.from("ulps").select("id,name,code").order("name")
    : { data: [] };

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">Pelanggan · Tambah</p>
          <h2>Daftarkan pelanggan baru.</h2>
          <p>
            Data langsung masuk ke tabel pelanggan sesuai cakupan akun. IDPEL
            harus unik; biller yang diisi wajib terdaftar.
          </p>
        </div>
      </section>

      <CustomerForm
        action={saveCustomer}
        values={EMPTY}
        ulps={ulps ?? []}
        canChooseUlp={canChooseUlp}
        scopeLabel={profile.ulp_id ?? "Belum ada ULP"}
        error={params.error}
        submitLabel="Simpan pelanggan"
      />
    </main>
  );
}
