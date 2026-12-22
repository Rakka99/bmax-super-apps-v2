import Link from "next/link";
import { notFound } from "next/navigation";
import { requireAdmin } from "@/lib/auth";
import { saveBillerProfile } from "../../actions";

export default async function EditBillerPage({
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
    .from("profiles")
    .select("id,email,full_name,username,biller_id,ulp_id,active,role")
    .eq("id", id)
    .eq("role", "BILLER")
    .maybeSingle();

  if (!biller) notFound();

  const { data: ulps } = await supabase
    .from("ulps")
    .select("id,name,code")
    .order("name");

  return (
    <main className="content">
      <section className="page-hero">
        <div className="hero-copy">
          <p className="eyebrow">Biller · Ubah profil</p>
          <h2>{biller.full_name || biller.email}</h2>
          <p>Mengubah profil biller. Pembuatan akun auth baru belum tersedia dari backoffice.</p>
        </div>
      </section>

      {query.error ? (
        <p className="error-banner" role="alert">
          {query.error}
        </p>
      ) : null}

      <section className="panel form-panel">
        <form action={saveBillerProfile} className="form-grid">
          <input type="hidden" name="id" value={biller.id} />

          <label className="field">
            <span>Email</span>
            <input value={biller.email ?? ""} readOnly />
          </label>

          <label className="field">
            <span>Nama lengkap</span>
            <input name="full_name" defaultValue={biller.full_name ?? ""} required />
          </label>

          <label className="field">
            <span>Username</span>
            <input name="username" defaultValue={biller.username ?? ""} />
          </label>

          <label className="field">
            <span>Kode biller</span>
            <input name="biller_id" defaultValue={biller.biller_id ?? ""} />
          </label>

          <label className="field">
            <span>ULP</span>
            <select name="ulp_id" defaultValue={biller.ulp_id ?? ""}>
              <option value="">Tanpa ULP</option>
              {(ulps ?? []).map((ulp) => (
                <option key={ulp.id} value={ulp.id}>
                  {ulp.name} {ulp.code ? `(${ulp.code})` : ""}
                </option>
              ))}
            </select>
          </label>

          <label className="field">
            <span>Status</span>
            <span className="form-note">
              <input
                type="checkbox"
                name="active"
                defaultChecked={biller.active === true}
                style={{ marginRight: "0.5rem" }}
              />
              Aktif
            </span>
          </label>

          <div className="form-actions field-full">
            <button className="button button-primary" type="submit">
              Simpan perubahan
            </button>
            <Link className="button button-ghost" href="/dashboard/billers">
              Batal
            </Link>
          </div>
        </form>
      </section>
    </main>
  );
}
