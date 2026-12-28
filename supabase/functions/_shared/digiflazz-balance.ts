import { md5Hex } from "./md5.ts";

export const DEFAULT_DIGIFLAZZ_BALANCE_URL = "https://api.digiflazz.com/v1/cek-saldo";

export const DIGIFLAZZ_BALANCE_CODES = {
  NOT_CONFIGURED: "DIGIFLAZZ_NOT_CONFIGURED",
  TIMEOUT: "DIGIFLAZZ_TIMEOUT",
  NETWORK_ERROR: "DIGIFLAZZ_NETWORK_ERROR",
  HTTP_ERROR: "DIGIFLAZZ_BALANCE_HTTP_ERROR",
  INVALID: "DIGIFLAZZ_BALANCE_INVALID",
} as const;

const DEFAULT_TIMEOUT_MS = 15_000;
const MIN_TIMEOUT_MS = 1_000;
const MAX_TIMEOUT_MS = 30_000;

export type DigiflazzBalancePayload = {
  cmd: string;
  username: string;
  sign: string;
};

export type DigiflazzBalanceResult = {
  provider: "DIGIFLAZZ";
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

export function buildDigiflazzBalanceSign(input: { username: string; apiKey: string }): string {
  return md5Hex(`${String(input.username ?? "").trim()}${String(input.apiKey ?? "")}depo`);
}

export function buildDigiflazzBalancePayload(input: { username: string; apiKey: string }): DigiflazzBalancePayload {
  return {
    cmd: "deposit",
    username: String(input.username ?? "").trim(),
    sign: buildDigiflazzBalanceSign(input),
  };
}

export function parseDigiflazzDeposit(raw: unknown): number | null {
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

function failure(code: string, message: string, input: { httpStatus?: number | null; timeout?: boolean; networkError?: string | null; parseError?: boolean; latencyMs?: number } = {}): DigiflazzBalanceResult {
  return {
    provider: "DIGIFLAZZ",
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

export async function callDigiflazzBalance(input: { username: string; apiKey: string; url?: string | null; timeoutMs?: number | null; fetchImpl?: typeof fetch; }): Promise<DigiflazzBalanceResult> {
  const username = String(input.username ?? "").trim();
  const apiKey = String(input.apiKey ?? "");
  if (!username || !apiKey) {
    return failure(DIGIFLAZZ_BALANCE_CODES.NOT_CONFIGURED, "Konfigurasi provider Digiflazz belum lengkap.");
  }
  const url = String(input.url ?? "").trim() || DEFAULT_DIGIFLAZZ_BALANCE_URL;
  const timeoutMs = clampTimeout(input.timeoutMs);
  const payload = buildDigiflazzBalancePayload({ username, apiKey });
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort("digiflazz_balance_timeout"), timeoutMs);
  const startedAt = Date.now();
  const fetchImpl = input.fetchImpl ?? fetch;
  try {
    const res = await fetchImpl(url, {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/json" },
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
    const text = await res.text();
    const latencyMs = Date.now() - startedAt;
    let raw: unknown = null;
    let parseError = false;
    if (text.trim()) {
      try { raw = JSON.parse(text); } catch { parseError = true; }
    } else {
      parseError = true;
    }
    if (!res.ok) {
      return failure(DIGIFLAZZ_BALANCE_CODES.HTTP_ERROR, "Saldo Digiflazz belum dapat dibaca. Coba lagi.", { httpStatus: res.status, parseError, latencyMs });
    }
    if (parseError || raw === null) {
      return failure(DIGIFLAZZ_BALANCE_CODES.INVALID, "Respons saldo Digiflazz tidak valid.", { httpStatus: res.status, parseError: true, latencyMs });
    }
    const balance = parseDigiflazzDeposit(raw);
    if (balance === null) {
      return failure(DIGIFLAZZ_BALANCE_CODES.INVALID, "Respons saldo Digiflazz tidak valid.", { httpStatus: res.status, latencyMs });
    }
    return { provider: "DIGIFLAZZ", ok: true, balance, code: null, message: null, httpStatus: res.status, timeout: false, networkError: null, parseError: false, latencyMs };
  } catch (error) {
    const latencyMs = Date.now() - startedAt;
    const aborted = controller.signal.aborted || (error instanceof Error && error.name === "AbortError");
    if (aborted) {
      return failure(DIGIFLAZZ_BALANCE_CODES.TIMEOUT, "Provider Digiflazz tidak merespons. Coba lagi.", { timeout: true, latencyMs });
    }
    const name = error instanceof Error ? error.name.slice(0, 40) : "network_error";
    return failure(DIGIFLAZZ_BALANCE_CODES.NETWORK_ERROR, "Provider Digiflazz tidak dapat dihubungi. Coba lagi.", { networkError: name, latencyMs });
  } finally {
    clearTimeout(timer);
  }
}
