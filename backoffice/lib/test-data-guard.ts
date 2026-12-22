/**
 * Penanda data uji CRUD yang tidak boleh masuk produksi:
 * - IDPEL berawalan `UJI`
 * - periode sintetis `209912`
 *
 * Pembuatan data ini hanya diizinkan bila ALLOW_CRUD_TEST_DATA=1 (lingkungan
 * pengujian lokal). Produksi tidak boleh menyetel flag tersebut.
 */
export const CRUD_TEST_PERIOD = "209912";

const CRUD_TEST_IDPEL = /^UJI/i;

export function isCrudTestIdpel(value: string | null | undefined) {
  return CRUD_TEST_IDPEL.test(String(value ?? "").trim());
}

export function isCrudTestPeriod(value: string | null | undefined) {
  return String(value ?? "").trim() === CRUD_TEST_PERIOD;
}

export function crudTestDataAllowed() {
  return process.env.ALLOW_CRUD_TEST_DATA === "1";
}

export function assertCrudTestCustomerAllowed(idpel: string) {
  if (isCrudTestIdpel(idpel) && !crudTestDataAllowed()) {
    throw new Error(
      "IDPEL berawalan UJI hanya untuk pengujian dan tidak boleh dibuat di produksi.",
    );
  }
}

export function assertCrudTestBillingAllowed(idpel: string, period: string) {
  if (
    (isCrudTestIdpel(idpel) || isCrudTestPeriod(period)) &&
    !crudTestDataAllowed()
  ) {
    throw new Error(
      "Tagihan data uji (IDPEL UJI/209912) tidak boleh dibuat di produksi.",
    );
  }
}
