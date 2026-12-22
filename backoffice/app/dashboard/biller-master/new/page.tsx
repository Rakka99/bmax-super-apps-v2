import { requireAdmin } from "@/lib/auth";
import { BillerMasterForm } from "../biller-master-form";
import { saveBillerMaster } from "../actions";

export default async function NewBillerMasterPage({
  searchParams,
}: {
  searchParams: Promise<{ error?: string }>;
}) {
  const params = await searchParams;
  await requireAdmin();

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">Biller Master · Tambah</p>
          <h2>Daftarkan petugas biller.</h2>
          <p>
            Username harus unik. Modul master data ini hanya dapat dibuka dan
            diubah oleh ADMIN.
          </p>
        </div>
      </section>

      <BillerMasterForm
        action={saveBillerMaster}
        values={{ username: "", full_name: "", kode_petugas: "", active: true }}
        error={params.error}
        submitLabel="Simpan biller master"
      />
    </main>
  );
}
