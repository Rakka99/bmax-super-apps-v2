import Link from "next/link";

type UlpOption = { id: string; name: string; code: string | null };

export interface CustomerValues {
  id?: string;
  id_pelanggan: string;
  nama: string;
  alamat: string;
  tarif: string;
  daya: string;
  no_hp: string;
  no_meter: string;
  rbm_code: string;
  biller_id: string;
  status: string;
  wilayah: string;
  ulp_id: string;
}

export function CustomerForm({
  action,
  values,
  ulps,
  canChooseUlp,
  scopeLabel,
  error,
  submitLabel,
}: {
  action: (formData: FormData) => Promise<void>;
  values: CustomerValues;
  ulps: UlpOption[];
  canChooseUlp: boolean;
  scopeLabel: string;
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
            <span>IDPEL</span>
            <input
              name="id_pelanggan"
              defaultValue={values.id_pelanggan}
              maxLength={40}
              required
            />
          </label>

          <label className="field">
            <span>Nama pelanggan</span>
            <input name="nama" defaultValue={values.nama} maxLength={160} required />
          </label>

          <label className="field field-full">
            <span>Alamat</span>
            <input name="alamat" defaultValue={values.alamat} maxLength={300} required />
          </label>

          <label className="field">
            <span>Tarif</span>
            <input name="tarif" defaultValue={values.tarif} maxLength={20} required />
          </label>

          <label className="field">
            <span>Daya (VA)</span>
            <input
              name="daya"
              type="number"
              min={0}
              step={1}
              defaultValue={values.daya}
              required
            />
          </label>

          <label className="field">
            <span>No. HP</span>
            <input name="no_hp" defaultValue={values.no_hp} maxLength={30} />
          </label>

          <label className="field">
            <span>No. meter</span>
            <input name="no_meter" defaultValue={values.no_meter} maxLength={40} />
          </label>

          <label className="field">
            <span>RBM</span>
            <input name="rbm_code" defaultValue={values.rbm_code} maxLength={20} />
          </label>

          <label className="field">
            <span>Biller (username)</span>
            <input name="biller_id" defaultValue={values.biller_id} maxLength={60} />
          </label>

          <label className="field">
            <span>Wilayah</span>
            <input name="wilayah" defaultValue={values.wilayah} maxLength={80} />
          </label>

          <label className="field">
            <span>Status</span>
            <select name="status" defaultValue={values.status || "ACTIVE"}>
              <option value="ACTIVE">Aktif</option>
              <option value="INACTIVE">Nonaktif</option>
            </select>
          </label>

          {canChooseUlp ? (
            <label className="field">
              <span>ULP</span>
              <select name="ulp_id" defaultValue={values.ulp_id}>
                <option value="">Tanpa ULP (legacy)</option>
                {ulps.map((ulp) => (
                  <option key={ulp.id} value={ulp.id}>
                    {ulp.name} {ulp.code ? `(${ulp.code})` : ""}
                  </option>
                ))}
              </select>
            </label>
          ) : (
            <div className="field">
              <span>Cakupan ULP</span>
              <p className="form-note">{scopeLabel}</p>
            </div>
          )}

          <div className="form-actions field-full">
            <button className="button button-primary" type="submit">
              {submitLabel}
            </button>
            <Link className="button button-ghost" href="/dashboard/customers">
              Batal
            </Link>
          </div>
        </form>
      </section>
    </>
  );
}
