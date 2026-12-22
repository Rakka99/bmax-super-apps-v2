import Link from "next/link";
import { notFound } from "next/navigation";
import { requireAdmin } from "@/lib/auth";
import { ConfirmSubmit } from "../../../confirm-submit";
import { BillerMasterForm } from "../../biller-master-form";
import { deleteBillerMaster, saveBillerMaster } from "../../actions";

export default async function EditBillerMasterPage({
  params,
  searchParams,
}: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ error?: string }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const { supabase } = await requireAdmin();

  const { data: biller } = await supabase
    .from("biller_master")
    .select("id,username,full_name,kode_petugas,active")
    .eq("id", id)
    .maybeSingle();

  if (!biller) notFound();

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">Biller Master · Ubah</p>
          <h2>{biller.full_name}</h2>
          <p>Kode petugas {biller.kode_petugas}.</p>
        </div>
      </section>

      <BillerMasterForm
        action={saveBillerMaster}
        values={{
          id: biller.id,
          username: biller.username ?? "",
          full_name: biller.full_name,
          kode_petugas: biller.kode_petugas,
          active: biller.active,
        }}
        error={query.error}
        submitLabel="Simpan perubahan"
      />

      <section className="panel form-panel" style={{ marginTop: "1rem" }}>
        <h3>Hapus biller master</h3>
        <form action={deleteBillerMaster} className="form-actions">
          <input type="hidden" name="id" value={biller.id} />
          <ConfirmSubmit message="Hapus biller master ini? Tindakan permanen.">
            Hapus biller master
          </ConfirmSubmit>
          <Link className="button button-ghost" href="/dashboard/biller-master">
            Kembali
          </Link>
        </form>
      </section>
    </main>
  );
}
