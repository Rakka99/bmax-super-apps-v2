/**
 * =====================================================================================
 * DIGIPRO PPOB - CEK SALDO DEPOSIT PROVIDER
 * -------------------------------------------------------------------------------------
 * Endpoint resmi:
 *   POST https://digiprosb.api.digiswitch.id/v1/user/api/cek-saldo
 *   body JSON: { "username": username, "sign": md5(username + apiKey + "depo") }
 *   respons : { "data": { "deposit": number } }
 *
 * Modul ini hanya membaca saldo deposit agregat akun DigiPro. Kredensial tidak
 * pernah dikembalikan, ditulis ke log, atau dimasukkan ke pesan error.
 * =====================================================================================
 */

import { md5Hex } from "./md5.ts";

export const DEFAULT_DIGIPRO_BALANCE_URL =
  "https://digiprosb.api.digiswitch.id/v1/user/api/cek-saldo";

export const DIGIPRO_BALANCE_CODES = {
  NOT_CONFIGURED: "DIGIPRO_NOT_CONFIGURED",
  TIMEOUT: "DIGIPRO_TIMEOUT",
  NETWORK_ERROR: "DIGIPRO_NETWORK_ERROR",
  HTTP_ERROR: "DIGIPRO_BALANCE_HTTP_ERROR",
  INVALID: "DIGIPRO_BALANCE_INVALID",
} as const;

const DEFAULT_TIMEOUT_MS = 15_000;
const MIN_TIMEOUT_MS = 1_000;
const MAX_TIMEOUT_MS = 30_000;
const BALANCE_SIGN_SUFFIX = "depo";

export type DigiProBalancePayload = {
  username: string;
  sign: string;
};

export type DigiProBalanceResult = {
  provider: "DIGIPRO";
  ok: boolean;
  balance: number | null;
  code: string | null;
  message: string | null;
  httpStatus: number | null;
  timeout: boolean;
  networkError: string | null;
  parseError: boolean;
  latencyMs: number;
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function clampTimeout(value: unknown): number {
  const n = Number(value);
  if (!Number.isFinite(n) || n <= 0) return DEFAULT_TIMEOUT_MS;
  return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, Math.floor(n)));
}

/** Tanda tangan resmi cek-saldo: md5(username + apiKey + "depo"). */
export function buildDigiProBalanceSign(input: {
  username: string;
  apiKey: string;
}): string {
  return md5Hex(
    `${String(input.username ?? "").trim()}${String(input.apiKey ?? "")}${BALANCE_SIGN_SUFFIX}`,
  );
}

export function buildDigiProBalancePayload(input: {
  username: string;
  apiKey: string;
}): DigiProBalancePayload {
  return {
    username: String(input.username ?? "").trim(),
    sign: buildDigiProBalanceSign(input),
  };
}

/**
 * Ambil `data.deposit` sebagai integer rupiah non-negatif yang aman untuk JS.
 * Number atau string digit diterima; pecahan/negatif/field hilang ditolak.
 */
export function parseDigiProDeposit(raw: unknown): number | null {
  if (!isRecord(raw)) return null;
  const data = raw.data;
  if (!isRecord(data)) return null;
  const deposit = data.deposit;
  if (typeof deposit === "number") {
    if (!Number.isFinite(deposit) || !Number.isInteger(deposit) || deposit < 0) return null;
    if (!Number.isSafeInteger(deposit)) return null;
    return deposit;
  }
  if (typeof deposit === "string") {
    const text = deposit.trim();
    if (!/^\d+$/.test(text)) return null;
    const parsed = Number(text);
    if (!Number.isFinite(parsed) || !Number.isSafeInteger(parsed) || parsed < 0) return null;
    return parsed;
  }
  return null;
}

function failure(
  code: string,
  message: string,
  input: {
    httpStatus?: number | null;
    timeout?: boolean;
    networkError?: string | null;
    parseError?: boolean;
    latencyMs?: number;
  } = {},
): DigiProBalanceResult {
  return {
    provider: "DIGIPRO",
    ok: false,
    balance: null,
    code,
    message,
    httpStatus: input.httpStatus ?? null,
    timeout: input.timeout === true,
    networkError: input.networkError ?? null,
    parseError: input.parseError === true,
    latencyMs: input.latencyMs ?? 0,
  };
}

/** Baca saldo DigiPro lewat POST cek-saldo. Tidak melakukan retry/DB/log kredensial. */
export async function callDigiProBalance(input: {
  username: string;
  apiKey: string;
  url?: string | null;
  timeoutMs?: number | null;
  fetchImpl?: typeof fetch;
}): Promise<DigiProBalanceResult> {
  const username = String(input.username ?? "").trim();
  const apiKey = String(input.apiKey ?? "");
  if (!username || !apiKey) {
    return failure(
      DIGIPRO_BALANCE_CODES.NOT_CONFIGURED,
      "Konfigurasi provider DigiPro belum lengkap.",
    );
  }

  const url = String(input.url ?? "").trim() || DEFAULT_DIGIPRO_BALANCE_URL;
  const timeoutMs = clampTimeout(input.timeoutMs);
  const payload = buildDigiProBalancePayload({ username, apiKey });
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort("digipro_balance_timeout"), timeoutMs);
  const startedAt = Date.now();
  const fetchImpl = input.fetchImpl ?? fetch;

  try {
    const res = await fetchImpl(url, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json",
      },
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
    const text = await res.text();
    const latencyMs = Date.now() - startedAt;
    let raw: unknown = null;
    let parseError = false;
    if (text.trim()) {
      try {
        raw = JSON.parse(text);
      } catch {
        parseError = true;
      }
    } else {
      parseError = true;
    }

    if (!res.ok) {
      return failure(
        DIGIPRO_BALANCE_CODES.HTTP_ERROR,
        "Saldo DigiPro belum dapat dibaca. Coba lagi.",
        { httpStatus: res.status, parseError, latencyMs },
      );
    }
    if (parseError || raw === null) {
      return failure(
        DIGIPRO_BALANCE_CODES.INVALID,
        "Respons saldo DigiPro tidak valid.",
        { httpStatus: res.status, parseError: true, latencyMs },
      );
    }

    const balance = parseDigiProDeposit(raw);
    if (balance === null) {
      return failure(
        DIGIPRO_BALANCE_CODES.INVALID,
        "Respons saldo DigiPro tidak valid.",
        { httpStatus: res.status, latencyMs },
      );
    }
    return {
      provider: "DIGIPRO",
      ok: true,
      balance,
      code: null,
      message: null,
      httpStatus: res.status,
      timeout: false,
      networkError: null,
      parseError: false,
      latencyMs,
    };
  } catch (error) {
    const latencyMs = Date.now() - startedAt;
    const aborted = controller.signal.aborted
      || (error instanceof Error && error.name === "AbortError");
    if (aborted) {
      return failure(
        DIGIPRO_BALANCE_CODES.TIMEOUT,
        "Provider DigiPro tidak merespons. Coba lagi.",
        { timeout: true, latencyMs },
      );
    }
    const name = error instanceof Error ? error.name.slice(0, 40) : "network_error";
    return failure(
      DIGIPRO_BALANCE_CODES.NETWORK_ERROR,
      "Provider DigiPro tidak dapat dihubungi. Coba lagi.",
      { networkError: name, latencyMs },
    );
  } finally {
    clearTimeout(timer);
  }
}
