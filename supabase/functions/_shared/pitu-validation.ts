/**
 * =====================================================================================
 * VALIDATOR IDPEL + PERIODE PITUCODE — INVOICE BMAX
 * -------------------------------------------------------------------------------------
 * Implementasi aturan §1–§26: "IDPEL menentukan milik siapa, periode menentukan untuk
 * tagihan kapan, status validasi menentukan boleh/tidak data provider dipakai".
 *
 * SIFAT MODUL INI:
 *   * MURNI — tanpa dependensi runtime (bukan Deno/Supabase/Node API), sehingga bisa
 *     dipanggil edge function DAN diuji dengan `node --test`.
 *   * READ-ONLY DECISION LAYER — tidak pernah menulis apa pun. Pemanggil (edge function /
 *     RPC) hanya boleh menulis setelah [PituValidationResult] menyatakan izin.
 *   * FAIL-CLOSED — semua kondisi yang tidak terpenuhi mengembalikan status INVALID
 *     (§26): data provider tidak boleh menjadi sumber invoice dan tidak boleh
 *     meng-overwrite billing.
 *
 * Aturan yang ditegakkan di sini:
 *   §2–§5   IDPEL exact match (trim + buang whitespace; TANPA LIKE/ILIKE/contains).
 *   §7–§12  Normalisasi periode (JAN..DES), month window 1/2/3 bulan, count consistency.
 *   §13     Kategori: invoice MEMBACA billings.category (tidak dihitung ulang di sini).
 *   §14–§15 Stand Meter hanya IDPEL + periode SAMA dan auditVALID.
 *   §16–§17 RPTAG presisi tanpa toleransi; mismatch -> reconciliation, bukan overwrite.
 *   §18–§20 Response SUCCESS + rescode "00" + IDPEL + periode + audit VALID (semua wajib).
 *   §21     Prioritas fallback (billing -> audit VALID -> "Belum tersedia").
 *   §22–§23 Anti cross-period & anti cross-customer.
 *   §24     Urutan validasi 11 langkah sebelum update billing.
 *   §25     Acceptance criteria AC-IDPEL/PERIOD/STAND/AMOUNT/FALLBACK/SAFETY.
 * =====================================================================================
 */

/** Status validasi kanonik (§19) + status pembayaran hasil validasi yang sah. */
export const PITU_VALIDATION_STATUS = {
  /** Lolos semua gate: IDPEL + periode + count + response SUCCESS/00 (audit VALID). */
  VALID: "VALID",
  /** IDPEL provider ≠ IDPEL invoice (§2, §3, §23). */
  INVALID_IDPEL: "INVALID_IDPEL",
  /** IDPEL salah DAN periode tidak mencakup target. */
  INVALID_IDPEL_PERIOD: "INVALID_IDPEL_PERIOD",
  /** Periode provider tidak mencakup periode target invoice (§9, §10, §22). */
  INVALID_PERIOD: "INVALID_PERIOD",
  /** Teks "(n Bulan)" tidak konsisten dengan rentang bulan (§12). */
  PERIOD_COUNT_MISMATCH: "PERIOD_COUNT_MISMATCH",
  /** Nominal provider ≠ billings.amount (§16, §17) -> reconciliation. */
  AMOUNT_MISMATCH: "AMOUNT_MISMATCH",
  /** status ≠ SUCCESS atau rescode ≠ "00" (§18). */
  PROVIDER_ERROR: "PROVIDER_ERROR",
  /** Provider tidak menjawab dalam batas waktu. */
  TIMEOUT: "TIMEOUT",
  /** Respons kosong / tidak punya objek data. */
  EMPTY_RESPONSE: "EMPTY_RESPONSE",
  /** Relasi customers.id ↔ billings.customer_id tidak konsisten (§6). */
  INVALID_CUSTOMER_MAPPING: "INVALID_CUSTOMER_MAPPING",
  /**
   * Audit lunas dengan bukti nominal (nol pembayaran palsu). Nilai ini adalah KONTRAK
   * PRODUKSI yang sudah berjalan (bukti: `pitu_inquiry_audit` validation=PAID, dan
   * validation=PAID_NO_AMOUNT pada feed Realtime) — selalu berarti IDPEL + periode LULUS.
   */
  PAID: "PAID",
  /** Audit lunas TANPA nominal: ditandai, tidak pernah diisi angka karangan. */
  PAID_NO_AMOUNT: "PAID_NO_AMOUNT",
} as const;

export type PituValidationStatus =
  typeof PITU_VALIDATION_STATUS[keyof typeof PITU_VALIDATION_STATUS];

/** Hasil pencocokan nominal (§16–§17) — tanpa toleransi otomatis. */
export type AmountMatch = "AMOUNT_MATCH" | "AMOUNT_MISMATCH" | "AMOUNT_UNKNOWN";

/** Sumber nilai fallback yang dipakai invoice (§21). */
export type FallbackSource = "BILLING" | "AUDIT" | "NONE";

/** Pemetaan bulan Bmax (Indonesia) — §8. Tidak ada alias lain: yang tak dikenal REJECT. */
const MONTH_CODES: Record<string, number> = {
  JAN: 1,
  FEB: 2,
  MAR: 3,
  APR: 4,
  MEI: 5,
  JUN: 6,
  JUL: 7,
  AGU: 8,
  SEP: 9,
  OKT: 10,
  NOV: 11,
  DES: 12,
};

/** Jumlah bulan yang punya aturan window eksplisit (§11): 1, 2, 3 bulan. */
export const CONTRACTED_MONTH_COUNTS = [1, 2, 3] as const;

/**
 * Alias field respons provider. PituCode memakai `nomor_id_pelanggan` / `periode_tagihan`
 * / `jumlah_tagihan_excl_fee` (§2, §7, §16); alias lain hanya untuk toleransi bentuk
 * payload tanpa mengubah aturan mana pun.
 */
export const PITU_FIELD_ALIASES = {
  idpel: ["nomor_id_pelanggan", "idpel", "nomor_pelanggan"],
  period: ["periode_tagihan", "periode", "period"],
  amountExclFee: ["jumlah_tagihan_excl_fee", "jumlah_tagihan", "amount", "rptag"],
  adminFee: ["jumlah_admin", "admin", "biaya_admin"],
  penalty: ["jumlah_denda", "denda", "penalty"],
  total: ["jumlah_tagihan_total", "total_tagihan", "total"],
  // Stand Meter: nama field bervariasi antar respons provider (spec Stand Meter §3).
  standMeter: ["stand_meter", "standmeter", "standMeter", "meter_stand", "meter_awal_akhir"],
  paidFlag: ["lunas", "is_paid", "sudah_bayar"],
  paymentStatus: ["status_bayar", "status_pembayaran", "payment_status"],
} as const;

// -------------------------------------------------------------------------------------
// Normalisasi (§2, §3, §8)
// -------------------------------------------------------------------------------------

/**
 * Normalisasi IDPEL: `trim()` lalu buang seluruh whitespace. DIGIT TIDAK DIUBAH (§2) —
 * jadi IDPEL dengan karakter aneh tetap TIDAK cocok (fail-closed) alih-alih "dibersihkan"
 * menjadi IDPEL pelanggan lain.
 */
export function normalizeIdpel(value: unknown): string {
  if (value === null || value === undefined) return "";
  return String(value).trim().replace(/\s+/g, "");
}

/** Normalisasi IDPEL sisi database (regexp_replace) — dipakai migrasi SQL & pengujian. */
export function normalizeIdpelSqlEquivalent(value: unknown): string {
  return normalizeIdpel(value).replace(/\u00a0/g, "");
}

/** Periode Bmax: "YYYYMM" kontrak tunggal. Menerima angka/string; selain itu -> null. */
export function normalizeBillingPeriod(value: unknown): string | null {
  if (value === null || value === undefined) return null;
  const digits = String(value).trim().replace(/\s+/g, "");
  if (!/^\d{6}$/.test(digits)) return null;
  const year = Number(digits.slice(0, 4));
  const month = Number(digits.slice(4, 6));
  if (year < 1900 || year > 2100) return null;
  if (month < 1 || month > 12) return null;
  return digits;
}

/** Indeks bulan absolut (untuk aritmetika periode lintas tahun). */
function monthIndex(period: string): number {
  return Number(period.slice(0, 4)) * 12 + (Number(period.slice(4, 6)) - 1);
}

function periodFromIndex(index: number): string {
  const year = Math.floor(index / 12);
  const month = (index % 12) + 1;
  return `${String(year).padStart(4, "0")}${String(month).padStart(2, "0")}`;
}

/** Daftar periode inklusif dari `start` sampai `end`; null bila rentang tidak sah. */
export function periodsBetween(start: string | null, end: string | null): string[] | null {
  if (!start || !end) return null;
  const from = monthIndex(start);
  const to = monthIndex(end);
  if (to < from) return null;
  const months: string[] = [];
  for (let i = from; i <= to; i += 1) months.push(periodFromIndex(i));
  return months;
}

/** Window periode yang WAJIB diberikan provider untuk jumlah bulan tertentu (§11). */
export function expectedMonthsFor(targetPeriod: string, monthCount: number): string[] | null {
  if (!Number.isInteger(monthCount) || monthCount < 1) return null;
  const target = monthIndex(targetPeriod);
  const months: string[] = [];
  for (let i = target - (monthCount - 1); i <= target; i += 1) months.push(periodFromIndex(i));
  return months;
}

/** Hasil parsing `periode_tagihan` provider. */
export interface ParsedProviderPeriod {
  /** True bila teks dikenali DAN rentangnya sah (dari ≤ sampai). */
  ok: boolean;
  /** Periode individual hasil normalisasi, mis. ["202608","202609","202610"]. */
  months: string[];
  /** Jumlah bulan yang DIKATAKAN provider "(n Bulan)" — null bila tidak disebut. */
  declaredCount: number | null;
  /** Jumlah bulan hasil hitung rentang (§12). */
  computedCount: number | null;
  /** Label asli setelah trim (untuk audit). */
  label: string | null;
  /** Alasan teknis saat `ok = false` (bukan status validasi). */
  reason: string | null;
}

const EMPTY_PARSED: ParsedProviderPeriod = {
  ok: false,
  months: [],
  declaredCount: null,
  computedCount: null,
  label: null,
  reason: null,
};

/**
 * Parse `periode_tagihan` PituCode (§7–§12):
 *   "OKT 2026 (1 Bulan)"            -> ["202610"]                        , 1
 *   "SEP 2026 - OKT 2026 (2 Bulan)" -> ["202609","202610"]               , 2
 *   "AGU 2026 - OKT 2026 (3 Bulan)" -> ["202608","202609","202610"]       , 3
 * Periode mentah "YYYYMM" juga diterima (bentuk yang sama dengan billings.period).
 */
export function parseProviderPeriod(raw: unknown): ParsedProviderPeriod {
  if (raw === null || raw === undefined) return { ...EMPTY_PARSED, reason: "periode_tagihan kosong" };
  const label = String(raw).trim();
  if (!label) return { ...EMPTY_PARSED, reason: "periode_tagihan kosong" };

  // Bentuk langsung YYYYMM (sudah normal) — tanpa teks "(n Bulan)".
  const direct = normalizeBillingPeriod(label);
  if (direct) {
    return { ok: true, months: [direct], declaredCount: null, computedCount: 1, label, reason: null };
  }

  const declaredMatch = label.match(/\(\s*(\d{1,2})\s*bulan\s*\)/i);
  const declaredCount = declaredMatch ? Number(declaredMatch[1]) : null;
  const body = label.replace(/\([^)]*\)/g, " ").replace(/\s+/g, " ").trim().toUpperCase();

  const single = body.match(/^([A-Z]{3})\s+(\d{4})$/);
  const range = body.match(/^([A-Z]{3})\s+(\d{4})\s*[-–]\s*([A-Z]{3})\s+(\d{4})$/);

  if (single) {
    const month = MONTH_CODES[single[1]];
    if (!month) return { ...EMPTY_PARSED, label, declaredCount, reason: `bulan tak dikenal: ${single[1]}` };
    const period = `${single[2]}${String(month).padStart(2, "0")}`;
    return { ok: true, months: [period], declaredCount, computedCount: 1, label, reason: null };
  }

  if (range) {
    const startMonth = MONTH_CODES[range[1]];
    const endMonth = MONTH_CODES[range[3]];
    if (!startMonth) return { ...EMPTY_PARSED, label, declaredCount, reason: `bulan tak dikenal: ${range[1]}` };
    if (!endMonth) return { ...EMPTY_PARSED, label, declaredCount, reason: `bulan tak dikenal: ${range[3]}` };
    const months = periodsBetween(
      `${range[2]}${String(startMonth).padStart(2, "0")}`,
      `${range[4]}${String(endMonth).padStart(2, "0")}`,
    );
    if (!months || months.length === 0 || months.length > 12) {
      return { ...EMPTY_PARSED, label, declaredCount, reason: "rentang periode tidak sah" };
    }
    return { ok: true, months, declaredCount, computedCount: months.length, label, reason: null };
  }

  return { ...EMPTY_PARSED, label, declaredCount, reason: `format periode tidak dikenali: ${label}` };
}

// -------------------------------------------------------------------------------------
// Status & izin pakai (§14–§21, §26)
// -------------------------------------------------------------------------------------

/**
 * True bila baris audit berarti "validasi IDPEL + periode LULUS".
 *
 * Kompatibilitas kontrak produksi: pipeline yang sudah berjalan menulis `PAID` dan
 * `PAID_NO_AMOUNT` (bukti feed Realtime `pitu_inquiry_audit`), yang keduanya juga
 * mensyaratkan IDPEL + periode cocok. Semua status REJECT §19 tetap TIDAK pernah lolos.
 */
export function isValidatedInquiry(status: string | null | undefined): boolean {
  const s = (status ?? "").trim().toUpperCase();
  return s === PITU_VALIDATION_STATUS.VALID
    || s === PITU_VALIDATION_STATUS.PAID
    || s === PITU_VALIDATION_STATUS.PAID_NO_AMOUNT;
}

/** True bila baris audit boleh menjadi SUMBER FALLBACK invoice (§20, §21, §26). */
export function isUsableAsFallback(status: string | null | undefined): boolean {
  return isValidatedInquiry(status);
}

/** True bila baris audit adalah bukti LUNAS tervalidasi (§15 REALTIME: PAID/PAID_NO_AMOUNT). */
export function isValidatedPaid(status: string | null | undefined): boolean {
  const s = (status ?? "").trim().toUpperCase();
  return s === PITU_VALIDATION_STATUS.PAID || s === PITU_VALIDATION_STATUS.PAID_NO_AMOUNT;
}

// -------------------------------------------------------------------------------------
// Tipe masukan keluaran validasi
// -------------------------------------------------------------------------------------

/** Payload respons provider (bentuk longgar; field diambil lewat alias). */
export interface PituProviderResponse {
  status?: unknown;
  rescode?: unknown;
  message?: unknown;
  data?: Record<string, unknown> | null;
}

/** Baris `billings` yang relevan untuk validasi & fallback. */
export interface BillingContext {
  id?: string | null;
  customerId?: string | null;
  /** `billings.period` (YYYYMM). */
  period?: string | null;
  /** `billings.amount` = RP TAG PLN (tanpa admin / denda). */
  amount?: number | string | null;
  /** `billings.stand_meter` bila sudah tersimpan untuk periode target (§15). */
  standMeter?: string | null;
  category?: string | null;
  status?: string | null;
  source?: string | null;
}

/** Baris `customers` hasil pencarian IDPEL (exact match). */
export interface CustomerContext {
  id?: string | null;
  idpel?: string | null;
  nama?: string | null;
  tarif?: string | null;
  daya?: number | string | null;
}

/** Masukan lengkap satu inquiry. */
export interface PituValidationInput {
  /** IDPEL invoice Bmax (sumber kebenaran target). */
  idpel: string;
  /** Periode billing Bmax target, "YYYYMM". */
  period: string | number;
  /** Respons provider; null = tidak ada respons. */
  response?: PituProviderResponse | null;
  /** Kondisi transport (timeout / error jaringan / HTTP status). */
  transport?: { error?: "TIMEOUT" | "PROVIDER_ERROR" | null; httpStatus?: number | null } | null;
  /** Baris billing untuk customer + periode target (opsional, untuk cek amount & mapping). */
  billing?: BillingContext | null;
  /** Hasil pencarian customers (opsional, untuk cek mapping & fallback profil). */
  customer?: CustomerContext | null;
  /**
   * Hasil pencarian IDPEL di `customers` (§4: cari customers SEBELUM update). `false` =
   * IDPEL tidak ada di Bmax -> audit INVALID_IDPEL tanpa menyentuh billing. Null/undefined
   * = belum diperiksa (tidak dianggap gagal).
   */
  customerFound?: boolean | null;
  /**
   * Bila true, periode >3 bulan yang tetap berurutan & mencakup target diterima sebagai
   * IRISAN. Default false = hanya 1–3 bulan sesuai §11 (fail-closed).
   */
  allowExtendedMonthWindow?: boolean;
  /** Waktu query (ISO) untuk kolom audit `last_queried_at`. */
  queriedAt?: string | null;
}

/** Hasil validasi lengkap (dipakai untuk audit + keputusan tulis). */
export interface PituValidationResult {
  /** Nilai untuk `pitu_inquiry_audit.validation_status` (§19 + PAID/PAID_NO_AMOUNT). */
  validationStatus: PituValidationStatus;
  /** True hanya bila data provider BOLEH menjadi sumber fallback invoice (§20, §26). */
  usableAsFallback: boolean;
  /** True bila worker boleh menulis field FINANSIAL/STATUS ke `billings`. */
  allowFinancialUpdate: boolean;
  /** True bila worker boleh menulis `billings.stand_meter` (§14). */
  allowStandMeterUpdate: boolean;
  /** True bila inquiry ini wajib masuk jalur reconciliation (amount mismatch §16). */
  needsReconciliation: boolean;
  idpel: string;
  providerIdpel: string | null;
  idpelMatch: boolean;
  targetPeriod: string | null;
  providerMonths: string[];
  providerPeriodLabel: string | null;
  declaredMonthCount: number | null;
  computedMonthCount: number | null;
  periodCoversTarget: boolean;
  amountMatch: AmountMatch;
  providerAmount: number | null;
  billingAmount: number | null;
  providerPaid: boolean | null;
  providerHttpStatus: number | null;
  providerRescode: string | null;
  providerStatus: string | null;
  standMeter: string | null;
  standMeterEligible: boolean;
  reasons: string[];
}

/**
 * Nominal -> number. PRESISI, tanpa pembulatan/toleransi (§17). Bentuk yang diterima:
 * number, "17848", "17.848" dan "17,848" (pemisah ribuan) — sisanya null (fail-closed),
 * bukan ditebak dari angka yang tidak jelas.
 */
function toNumber(value: unknown): number | null {
  if (value === null || value === undefined || value === "") return null;
  if (typeof value === "number") return Number.isFinite(value) ? value : null;
  const text = String(value).trim().replace(/^(rp|idr)\.?\s*/i, "");
  if (!text) return null;
  // Ribuan bergaya Indonesia/Inggris: 1.234.567 / 1,234,567 (kelompok 3 digit).
  if (/^-?\d{1,3}(\.\d{3})+$/.test(text) || /^-?\d{1,3}(,\d{3})+$/.test(text)) {
    const plain = text.replace(/[.,]/g, "");
    const n = Number(plain);
    return Number.isFinite(n) ? n : null;
  }
  // Desimal (satu pemisah) atau bilangan bulat biasa.
  const normalized = /^-?\d+,\d{1,2}$/.test(text) ? text.replace(",", ".") : text;
  if (!/^-?\d+(\.\d+)?$/.test(normalized)) return null;
  const n = Number(normalized);
  return Number.isFinite(n) ? n : null;
}

/**
 * Ambil field dari payload provider, termasuk objek bersarang (`detail` / `data`) karena bentuk
 * respons PLN Postpaid sering menaruh rincian di dalam sub-objek (spec Stand Meter §3).
 * Pencarian bersarang hanya menambah toleransi BENTUK — semua aturan validasi tetap berlaku.
 */
function pickField(data: Record<string, unknown>, aliases: readonly string[]): unknown {
  const containers: Array<Record<string, unknown>> = [data];
  for (const nestedKey of ["detail", "data"]) {
    const nested = data[nestedKey];
    if (nested && typeof nested === "object" && !Array.isArray(nested)) {
      containers.push(nested as Record<string, unknown>);
    }
  }
  for (const container of containers) {
    for (const key of aliases) {
      if (container[key] !== undefined && container[key] !== null && container[key] !== "") {
        return container[key];
      }
    }
  }
  return null;
}

function toPaidFlag(value: unknown): boolean | null {
  if (value === null || value === undefined || value === "") return null;
  if (typeof value === "boolean") return value;
  const s = String(value).trim().toUpperCase();
  if (["TRUE", "1", "YES", "YA", "LUNAS", "PAID", "SUDAH BAYAR", "SUDAH_BAYAR"].includes(s)) return true;
  if (["FALSE", "0", "NO", "TIDAK", "BELUM LUNAS", "BELUM_LUNAS", "UNPAID", "UN_PAID"].includes(s)) return false;
  return null;
}

/**
 * VALIDASI UTAMA (§24, urutan 11 langkah). Tidak menulis apa pun; hanya memutuskan.
 *
 * Urutan penegakan: transport -> kosong -> SUCCESS/00 -> normalize IDPEL -> normalize
 * periode target -> exact IDPEL match -> kecakupan periode -> window jumlah bulan ->
 * konsistensi jumlah bulan -> amount -> mapping customer -> status akhir.
 */
export function validatePituInquiry(input: PituValidationInput): PituValidationResult {
  const reasons: string[] = [];
  const transport = input.transport ?? null;
  const httpStatus = transport?.httpStatus ?? null;
  const response = input.response ?? null;
  const data = (response?.data ?? null) as Record<string, unknown> | null;

  const base: Omit<PituValidationResult, "validationStatus"> = {
    usableAsFallback: false,
    allowFinancialUpdate: false,
    allowStandMeterUpdate: false,
    needsReconciliation: false,
    idpel: normalizeIdpel(input.idpel),
    providerIdpel: null,
    idpelMatch: false,
    targetPeriod: normalizeBillingPeriod(input.period),
    providerMonths: [],
    providerPeriodLabel: null,
    declaredMonthCount: null,
    computedMonthCount: null,
    periodCoversTarget: false,
    amountMatch: "AMOUNT_UNKNOWN",
    providerAmount: null,
    billingAmount: toNumber(input.billing?.amount ?? null),
    providerPaid: null,
    providerHttpStatus: httpStatus,
    providerRescode: null,
    providerStatus: null,
    standMeter: null,
    standMeterEligible: false,
    reasons,
  };

  const reject = (status: PituValidationStatus, extra: Partial<PituValidationResult> = {}) => {
    const result: PituValidationResult = {
      ...base,
      ...extra,
      validationStatus: status,
      reasons,
    };
    return result;
  };

  // (1) Transport: timeout / error jaringan TIDAK PERNAH menghapus data billing (§25 AC-SAFETY-01).
  if (transport?.error === "TIMEOUT") {
    reasons.push("provider timeout");
    return reject(PITU_VALIDATION_STATUS.TIMEOUT);
  }
  if (transport?.error === "PROVIDER_ERROR") {
    reasons.push("provider error jaringan/HTTP");
    return reject(PITU_VALIDATION_STATUS.PROVIDER_ERROR);
  }

  // (2) Respons kosong.
  if (!response || !data || typeof data !== "object" || Object.keys(data).length === 0) {
    reasons.push("respons provider kosong / tanpa objek data");
    return reject(PITU_VALIDATION_STATUS.EMPTY_RESPONSE);
  }

  const providerStatus = response.status === null || response.status === undefined
    ? null
    : String(response.status).trim();
  const providerRescode = response.rescode === null || response.rescode === undefined
    ? null
    : String(response.rescode).trim();

  // (3) status = SUCCESS dan rescode = "00" (§18).
  if ((providerStatus ?? "").toUpperCase() !== "SUCCESS" || providerRescode !== "00") {
    reasons.push(`provider status=${providerStatus ?? "-"} rescode=${providerRescode ?? "-"} (wajib SUCCESS/00)`);
    return reject(PITU_VALIDATION_STATUS.PROVIDER_ERROR, { providerStatus, providerRescode });
  }

  // (4) Normalisasi IDPEL + exact match (§2–§5, §23).
  const providerIdpelRaw = pickField(data, PITU_FIELD_ALIASES.idpel);
  const providerIdpel = normalizeIdpel(providerIdpelRaw);
  const idpelMatch = providerIdpel.length > 0 && providerIdpel === base.idpel;

  // (5) Normalisasi periode provider + kecakupan target (§7–§12).
  const parsed = parseProviderPeriod(pickField(data, PITU_FIELD_ALIASES.period));
  const targetPeriod = base.targetPeriod;
  const periodCoversTarget = parsed.ok && targetPeriod !== null && parsed.months.includes(targetPeriod);

  const periodFields = {
    providerIdpel: providerIdpel || null,
    idpelMatch,
    providerMonths: parsed.months,
    providerPeriodLabel: parsed.label,
    declaredMonthCount: parsed.declaredCount,
    computedMonthCount: parsed.computedCount,
    periodCoversTarget,
  };

  // (6) IDPEL & periode sama-sama gagal -> INVALID_IDPEL_PERIOD (§19).
  if (!idpelMatch && !periodCoversTarget) {
    reasons.push(`IDPEL provider (${providerIdpel || "kosong"}) ≠ invoice (${base.idpel || "kosong"})`);
    reasons.push(`periode provider (${parsed.label ?? "kosong"}) tidak mencakup ${targetPeriod ?? "periode target"}`);
    return reject(PITU_VALIDATION_STATUS.INVALID_IDPEL_PERIOD, periodFields);
  }
  if (!idpelMatch) {
    reasons.push(`IDPEL provider (${providerIdpel || "kosong"}) ≠ invoice (${base.idpel || "kosong"}) — tidak boleh lintas pelanggan`);
    return reject(PITU_VALIDATION_STATUS.INVALID_IDPEL, periodFields);
  }
  if (input.customerFound === false) {
    reasons.push(`IDPEL ${base.idpel} tidak ditemukan di customers Bmax — data provider tidak boleh dipakai`);
    return reject(PITU_VALIDATION_STATUS.INVALID_IDPEL, periodFields);
  }
  if (!periodCoversTarget) {
    if (targetPeriod === null) {
      reasons.push(`periode target invoice tidak sah: ${String(input.period)}`);
    } else if (!parsed.ok) {
      reasons.push(parsed.reason ?? "periode provider tidak dikenali");
    } else {
      reasons.push(`periode provider [${parsed.months.join(", ")}] tidak mencakup ${targetPeriod}`);
    }
    return reject(PITU_VALIDATION_STATUS.INVALID_PERIOD, periodFields);
  }

  // (7) Window jumlah bulan: 1->[target], 2->[target-1,target], 3->[target-2..target] (§11).
  const computedCount = parsed.computedCount ?? parsed.months.length;
  const contracted = (CONTRACTED_MONTH_COUNTS as readonly number[]).includes(computedCount);
  if (!contracted && !input.allowExtendedMonthWindow) {
    reasons.push(`jumlah bulan ${computedCount} di luar kontrak 1–3 bulan (§11)`);
    return reject(PITU_VALIDATION_STATUS.INVALID_PERIOD, periodFields);
  }
  const expectedMonths = expectedMonthsFor(targetPeriod as string, computedCount);
  if (!expectedMonths || expectedMonths.join(",") !== parsed.months.join(",")) {
    reasons.push(
      `window periode provider [${parsed.months.join(", ")}] ≠ window wajib [${(expectedMonths ?? []).join(", ")}] untuk ${computedCount} bulan`,
    );
    return reject(PITU_VALIDATION_STATUS.INVALID_PERIOD, periodFields);
  }

  // (8) Konsistensi "(n Bulan)" vs rentang nyata (§12).
  if (parsed.declaredCount !== null && parsed.declaredCount !== computedCount) {
    reasons.push(`teks "${parsed.declaredCount} Bulan" ≠ rentang nyata ${computedCount} bulan`);
    return reject(PITU_VALIDATION_STATUS.PERIOD_COUNT_MISMATCH, periodFields);
  }

  // (9) Nominal RPTAG: presisi, tanpa toleransi (§16, §17).
  const providerAmount = toNumber(pickField(data, PITU_FIELD_ALIASES.amountExclFee));
  const billingAmount = base.billingAmount;
  let amountMatch: AmountMatch = "AMOUNT_UNKNOWN";
  if (providerAmount !== null && billingAmount !== null) {
    amountMatch = providerAmount === billingAmount ? "AMOUNT_MATCH" : "AMOUNT_MISMATCH";
  }
  const providerPaid = toPaidFlag(pickField(data, PITU_FIELD_ALIASES.paidFlag))
    ?? toPaidFlag(pickField(data, PITU_FIELD_ALIASES.paymentStatus));
  const standMeterRaw = pickField(data, PITU_FIELD_ALIASES.standMeter);
  const standMeter = standMeterRaw === null ? null : String(standMeterRaw).trim() || null;

  const financialFields = {
    providerAmount,
    providerPaid,
    amountMatch,
    standMeter,
    providerStatus,
    providerRescode,
  };

  // (10) Mapping internal: customers.id ↔ billings.customer_id (§6).
  const customer = input.customer ?? null;
  const billing = input.billing ?? null;
  if (customer?.idpel && normalizeIdpel(customer.idpel) !== base.idpel) {
    reasons.push(`customers.id_pelanggan (${normalizeIdpel(customer.idpel)}) ≠ IDPEL invoice (${base.idpel})`);
    return reject(PITU_VALIDATION_STATUS.INVALID_IDPEL, { ...periodFields, ...financialFields });
  }
  if (customer?.id && billing?.customerId && customer.id !== billing.customerId) {
    reasons.push(`customers.id (${customer.id}) ≠ billings.customer_id (${billing.customerId})`);
    return reject(PITU_VALIDATION_STATUS.INVALID_CUSTOMER_MAPPING, { ...periodFields, ...financialFields });
  }

  // (10b) Amount mismatch -> audit + reconciliation; TIDAK meng-overwrite nominal (§16, §19).
  if (amountMatch === "AMOUNT_MISMATCH") {
    reasons.push(
      `nominal provider ${providerAmount} ≠ billings.amount ${billingAmount} — reconciliation, bukan overwrite`,
    );
    return reject(PITU_VALIDATION_STATUS.AMOUNT_MISMATCH, {
      ...periodFields,
      ...financialFields,
      needsReconciliation: true,
      // §14 tetap berlaku: baris audit yang bukan VALID tidak menjadi sumber Stand Meter.
      // Seluruh penulisan ditahan sampai reconciliation menyelesaikan selisih nominal.
      allowStandMeterUpdate: false,
      standMeterEligible: false,
    });
  }

  // (11) VALID: semua gate lolos -> boleh menjadi sumber fallback & menulis stand meter.
  reasons.push("IDPEL exact match; periode target tercakup; jumlah bulan konsisten; provider SUCCESS/00");
  const validationStatus: PituValidationStatus = providerPaid === true
    ? (providerAmount === null ? PITU_VALIDATION_STATUS.PAID_NO_AMOUNT : PITU_VALIDATION_STATUS.PAID)
    : PITU_VALIDATION_STATUS.VALID;

  return {
    ...base,
    ...periodFields,
    ...financialFields,
    validationStatus,
    usableAsFallback: true,
    allowFinancialUpdate: true,
    allowStandMeterUpdate: standMeter !== null,
    standMeterEligible: standMeter !== null,
    needsReconciliation: false,
    reasons,
  };
}

// -------------------------------------------------------------------------------------
// Fallback invoice (§21) — prioritas, bukan tebakan
// -------------------------------------------------------------------------------------

/** Baris audit minimal untuk fallback (bentuk `pitu_inquiry_audit` yang dipakai app). */
export interface AuditRowForFallback {
  idpel?: string | null;
  period?: string | null;
  validation_status?: string | null;
  validationStatus?: string | null;
  stand_meter?: string | null;
  standMeter?: string | null;
  provider_amount?: number | string | null;
  providerAmount?: number | string | null;
  last_queried_at?: string | null;
  lastQueriedAt?: string | null;
}

export interface StandMeterResolution {
  /** Nilai yang boleh ditampilkan; null = "Belum tersedia" (§15). */
  value: string | null;
  source: FallbackSource;
  /** Baris audit yang dipakai (bila ada) — untuk jejak/bukti di UI. */
  auditIdpel: string | null;
  auditPeriod: string | null;
}

/**
 * Stand Meter (§14, §15, §21):
 *   1. `billings.stand_meter` (periode target, sudah tersimpan)
 *   2. audit VALID dengan IDPEL + PERIODE SAMA dan stand_meter terisi
 *   3. "Belum tersedia" (null) — periode lain / IDPEL lain TIDAK PERNAH dipakai (§22, §23).
 */
export function resolveStandMeter(input: {
  idpel: string;
  period: string | number;
  billingStandMeter?: string | null;
  audits?: readonly AuditRowForFallback[] | null;
}): StandMeterResolution {
  const idpel = normalizeIdpel(input.idpel);
  const period = normalizeBillingPeriod(input.period);

  const stored = (input.billingStandMeter ?? "").trim();
  if (stored) return { value: stored, source: "BILLING", auditIdpel: null, auditPeriod: null };

  const candidates = (input.audits ?? [])
    .filter((row) => normalizeIdpel(row.idpel) === idpel)
    .filter((row) => normalizeBillingPeriod(row.period) === period)
    .filter((row) => isValidatedInquiry(row.validation_status ?? row.validationStatus))
    .filter((row) => ((row.stand_meter ?? row.standMeter ?? "").trim()).length > 0)
    .sort((a, b) => String(b.last_queried_at ?? b.lastQueriedAt ?? "").localeCompare(String(a.last_queried_at ?? a.lastQueriedAt ?? "")));

  const latest = candidates[0];
  if (!latest) return { value: null, source: "NONE", auditIdpel: null, auditPeriod: null };
  const value = (latest.stand_meter ?? latest.standMeter ?? "").trim();
  return {
    value: value || null,
    source: value ? "AUDIT" : "NONE",
    auditIdpel: normalizeIdpel(latest.idpel) || null,
    auditPeriod: normalizeBillingPeriod(latest.period),
  };
}

/** Keputusan Reconciliation nominal (§16, §17, §21). */
export interface AmountResolution {
  /** Nominal yang DIPAKAI invoice: hanya `billings.amount` (§21). */
  value: number | null;
  source: FallbackSource;
  providerAmount: number | null;
  match: AmountMatch;
  /** True bila selisih wajib masuk reconciliation (tidak auto-overwrite). */
  needsReconciliation: boolean;
}

/**
 * RPTAG (§16, §17, §21): invoice memakai `billings.amount`; nominal provider hanya
 * INFORMASI/reconciliation. Tidak pernah mengganti nominal Bmax dari jalur tampilan.
 */
export function resolveAmount(input: {
  billingAmount?: number | string | null;
  providerAmount?: number | string | null;
}): AmountResolution {
  const billing = toNumber(input.billingAmount);
  const provider = toNumber(input.providerAmount);
  const match: AmountMatch = provider === null || billing === null
    ? "AMOUNT_UNKNOWN"
    : provider === billing ? "AMOUNT_MATCH" : "AMOUNT_MISMATCH";
  return {
    value: billing,
    source: billing === null ? "NONE" : "BILLING",
    providerAmount: provider,
    match,
    needsReconciliation: match === "AMOUNT_MISMATCH",
  };
}

export interface ProfileFallback {
  value: string | null;
  source: FallbackSource;
}

/**
 * Nama/Tarif/Daya (§21): customers dulu, lalu audit VALID dengan IDPEL + periode sama,
 * lalu "-"/belum tersedia. Audit periode lain tidak boleh dipakai (§22).
 */
export function resolveProfileFallback(input: {
  customerValue?: string | number | null;
  idpel: string;
  period: string | number;
  audits?: readonly AuditRowForFallback[] | null;
  auditValueOf?: (row: AuditRowForFallback) => string | number | null | undefined;
}): ProfileFallback {
  const direct = input.customerValue === null || input.customerValue === undefined
    ? ""
    : String(input.customerValue).trim();
  if (direct) return { value: direct, source: "BILLING" };

  const idpel = normalizeIdpel(input.idpel);
  const period = normalizeBillingPeriod(input.period);
  const reader = input.auditValueOf ?? (() => null);
  const candidates = (input.audits ?? [])
    .filter((row) => normalizeIdpel(row.idpel) === idpel)
    .filter((row) => normalizeBillingPeriod(row.period) === period)
    .filter((row) => isValidatedInquiry(row.validation_status ?? row.validationStatus))
    .filter((row) => isUsableAsFallback(row.validation_status ?? row.validationStatus));

  for (const row of candidates) {
    const value = reader(row);
    const text = value === null || value === undefined ? "" : String(value).trim();
    if (text) return { value: text, source: "AUDIT" };
  }
  return { value: null, source: "NONE" };
}

/** Kategori (§13): invoice MEMBACA `billings.category`; helper ini hanya saran untuk worker. */
export function suggestedCategory(monthCount: number): string | null {
  if (!Number.isInteger(monthCount) || monthCount < 1) return null;
  return monthCount === 1 ? null : "IRISAN";
}

// -------------------------------------------------------------------------------------
// Baris audit + keputusan tulis (§24 langkah 10–11)
// -------------------------------------------------------------------------------------

/** Baris `pitu_inquiry_audit` yang SIAP ditulis (kolom riil yang sudah dipakai produksi). */
export interface PituAuditRow {
  idpel: string;
  period: string | null;
  provider_status: string | null;
  provider_http_status: number | null;
  provider_rescode: string | null;
  provider_amount: number | null;
  provider_admin: number | null;
  provider_penalty: number | null;
  provider_total: number | null;
  validation_status: PituValidationStatus;
  stand_meter: string | null;
  /** Label periode mentah provider (audit), mis. "SEP 2026 - OKT 2026 (2 Bulan)". */
  provider_period_text: string | null;
  /** Bukti bayar dari provider; null = provider tidak menyatakan apa pun. */
  provider_paid: boolean | null;
  /** Periode individual hasil normalisasi (jejak validasi §11). */
  provider_months: string[];
  last_queried_at: string;
}

/** Bangun baris audit dari hasil validasi + payload provider (§19: yang INVALID pun tetap diaudit). */
export function buildAuditRow(
  result: PituValidationResult,
  extras: {
    response?: PituProviderResponse | null;
    queriedAt?: string | null;
    /** Bila true (default) provider_total dihitung amount+admin+denda — tidak mengarang bila kosong. */
  } = {},
): PituAuditRow {
  const data = (extras.response?.data ?? null) as Record<string, unknown> | null;
  const providerAmount = result.providerAmount
    ?? toNumber(data ? pickField(data, PITU_FIELD_ALIASES.amountExclFee) : null);
  const providerAdmin = toNumber(data ? pickField(data, PITU_FIELD_ALIASES.adminFee) : null);
  const providerPenalty = toNumber(data ? pickField(data, PITU_FIELD_ALIASES.penalty) : null);
  const providerTotal = toNumber(data ? pickField(data, PITU_FIELD_ALIASES.total) : null)
    ?? (providerAmount !== null
      ? providerAmount + (providerAdmin ?? 0) + (providerPenalty ?? 0)
      : null);

  return {
    idpel: result.idpel || normalizeIdpel(data ? pickField(data, PITU_FIELD_ALIASES.idpel) : null),
    period: result.targetPeriod
      ?? (result.providerMonths.length === 1 ? result.providerMonths[0] : null),
    provider_status: result.providerStatus,
    provider_http_status: result.providerHttpStatus,
    provider_rescode: result.providerRescode,
    provider_amount: providerAmount,
    provider_admin: providerAdmin,
    provider_penalty: providerPenalty,
    provider_total: providerTotal,
    validation_status: result.validationStatus,
    // Stand meter hanya dijejak ke audit bila validator mengizinkan (§14).
    stand_meter: result.allowStandMeterUpdate ? result.standMeter : null,
    provider_period_text: result.providerPeriodLabel,
    provider_paid: result.providerPaid,
    provider_months: result.providerMonths,
    last_queried_at: extras.queriedAt ?? new Date().toISOString(),
  };
}

/** Perubahan `billings` yang BOLEH dilakukan worker untuk satu inquiry. */
export interface BillingUpdateDecision {
  /** Field yang akan ditulis; objek kosong = tidak ada penulisan sama sekali. */
  update: Record<string, string>;
  /** Nama kolom finansial yang sengaja DITOLAK (§16, §17). */
  blockedFinancialFields: string[];
  reason: string;
}

/**
 * Keputusan tulis billing (§24 langkah 10–11).
 *
 * * `allowFinancialUpdate` true  -> status boleh mengikuti `is_paid` provider
 *   (true→PAID, false→UNPAID, null→tidak diubah) — pola aman yang sama dengan jalur DDTN.
 * * amount/admin/denda TIDAK PERNAH ditulis dari sini: nominal Bmax hanya berubah lewat
 *   reconciliation (§16, §17, AC-AMOUNT-01).
 * * Stand meter ditulis hanya bila `allowStandMeterUpdate` (§14).
 * * Tidak ada status yang dihapus: kegagalan provider tidak menyentuh baris billing
 *   (§25 AC-SAFETY-01).
 */
export function decideBillingUpdate(result: PituValidationResult, options: { syncedAt?: string | null } = {}): BillingUpdateDecision {
  const blocked = ["amount", "admin_bank", "penalty", "total_amount"];
  const update: Record<string, string> = {};

  // Stand meter hanya bila izinnya diberikan validator (§14: IDPEL + periode + audit VALID).
  if (result.allowStandMeterUpdate && result.standMeter) update.stand_meter = result.standMeter;

  // Status hanya bila inquiry valid DAN buktinya cukup: UNPAID aman; PAID wajib ada nominal
  // (mencegah baris "PAID tanpa nominal" yang justru harus ditandai anomaly — §16, §17).
  if (result.allowFinancialUpdate && result.providerPaid !== null) {
    if (result.providerPaid === false || result.providerAmount !== null) {
      update.status = result.providerPaid ? "PAID" : "UNPAID";
    } else {
      result.reasons.push("PAID tanpa nominal: status tagihan TIDAK diubah (tunggu nominal/reconciliation)");
    }
  }

  if (Object.keys(update).length === 0) {
    return {
      update,
      blockedFinancialFields: blocked,
      reason: result.usableAsFallback
        ? "VALID tetapi tidak ada field aman untuk ditulis"
        : `status ${result.validationStatus}: audit saja, tidak menyentuh billings`,
    };
  }

  update.source = "PITUCODE";
  update.synced_at = options.syncedAt ?? new Date().toISOString();
  return {
    update,
    blockedFinancialFields: blocked,
    reason: `menulis ${Object.keys(update).sort().join(", ")} (tanpa nominal Bmax)`,
  };
}
