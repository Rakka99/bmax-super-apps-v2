import Link from "next/link";

export interface BillingValues {
  id?: string;
  customer_id?: string;
  id_pelanggan: string;
  period: string;
  amount: string;
  admin_bank: string;
  penalty: string;
  status: string;
  category: string;
  due_date: string;
  biller_id: string;
  rbm_code: string;
}

export function BillingForm({
  action,
  values,
  error,
  submitLabel,
  isEdit,
}: {
  action: (formData: FormData) => Promise<void>;
  values: BillingValues;
  error?: string;
  submitLabel: string;
  isEdit: boolean;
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
          {values.customer_id ? (
            <input type="hidden" name="customer_id" value={values.customer_id} />
          ) : null}

          <label className="field field-full">
            <span>IDPEL pelanggan</span>
            <input
              name="id_pelanggan"
              defaultValue={values.id_pelanggan}
              readOnly={isEdit}
              maxLength={40}
              required
            />
            {isEdit ? (
              <span className="form-note">
                Pelanggan tagihan tidak dapat dipindah. Hapus lalu buat tagihan
                baru bila perlu.
              </span>
            ) : null}
          </label>

          <label className="field">
            <span>Periode</span>
            <input
              name="period"
              type="month"
              defaultValue={values.period}
              required
            />
          </label>

          <label className="field">
            <span>Status</span>
            <select name="status" defaultValue={values.status || "UNPAID"}>
              <option value="UNPAID">Belum bayar</option>
              <option value="PAID">Lunas</option>
            </select>
          </label>

          <label className="field">
            <span>Kategori</span>
            <select name="category" defaultValue={values.category || "PREVENTIF"}>
              <option value="PREVENTIF">Preventif</option>
              <option value="KOREKTIF">Korektif</option>
              <option value="IRISAN">Irisan</option>
            </select>
          </label>

          <label className="field">
            <span>Jatuh tempo</span>
            <input name="due_date" type="date" defaultValue={values.due_date} />
          </label>

          <label className="field">
            <span>RPTAG (Rp)</span>
            <input
              name="amount"
              type="number"
              min={0}
              step={1}
              defaultValue={values.amount}
              required
            />
          </label>

          <label className="field">
            <span>Admin bank (Rp)</span>
            <input
              name="admin_bank"
              type="number"
              min={0}
              step={1}
              defaultValue={values.admin_bank || "0"}
            />
          </label>

          <label className="field">
            <span>Denda (Rp)</span>
            <input
              name="penalty"
              type="number"
              min={0}
              step={1}
              defaultValue={values.penalty || "0"}
            />
          </label>

          <label className="field">
            <span>RBM</span>
            <input name="rbm_code" defaultValue={values.rbm_code} maxLength={20} />
          </label>

          <div className="form-actions field-full">
            <button className="button button-primary" type="submit">
              {submitLabel}
            </button>
            <Link className="button button-ghost" href="/dashboard/billings">
              Batal
            </Link>
          </div>
        </form>
      </section>
    </>
  );
}
