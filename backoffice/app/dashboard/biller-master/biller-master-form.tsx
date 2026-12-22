import Link from "next/link";

export interface BillerMasterValues {
  id?: string;
  username: string;
  full_name: string;
  kode_petugas: string;
  active: boolean;
}

export function BillerMasterForm({
  action,
  values,
  error,
  submitLabel,
}: {
  action: (formData: FormData) => Promise<void>;
  values: BillerMasterValues;
  error?: string;
  submitLabel: string;
}) {
  return (
    <>
      {error ? (
        <p className="error-banner" role="alert">
          {error}
        </p>
      ) : null}

      <section className="panel form-panel">
        <form action={action} className="form-grid">
          {values.id ? <input type="hidden" name="id" value={values.id} /> : null}

          <label className="field">
            <span>Nama lengkap</span>
            <input name="full_name" defaultValue={values.full_name} required maxLength={160} />
          </label>

          <label className="field">
            <span>Username</span>
            <input name="username" defaultValue={values.username} maxLength={60} />
          </label>

          <label className="field">
            <span>Kode petugas</span>
            <input
              name="kode_petugas"
              defaultValue={values.kode_petugas}
              required
              maxLength={40}
            />
          </label>

          <label className="field">
            <span>Status</span>
            <span className="form-note">
              <input
                type="checkbox"
                name="active"
                defaultChecked={values.active}
                style={{ marginRight: "0.5rem" }}
              />
              Aktif
            </span>
          </label>

          <div className="form-actions field-full">
            <button className="button button-primary" type="submit">
              {submitLabel}
            </button>
            <Link className="button button-ghost" href="/dashboard/biller-master">
              Batal
            </Link>
          </div>
        </form>
      </section>
    </>
  );
}
