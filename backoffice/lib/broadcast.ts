export type BroadcastScope = "ULP_BILLERS" | "ALL_BILLERS";

export type BroadcastAudience = {
  scope: BroadcastScope;
  recipientCount: number;
  canSendAll: boolean;
  ulpName: string;
  senderRole: string;
};

export type BroadcastRow = {
  id: string;
  title: string;
  message: string;
  scope: BroadcastScope;
  targetUlpName: string;
  senderName: string;
  senderRole: string;
  recipientCount: number;
  readCount: number;
  createdAt: string;
  totalCount: number;
};

function asNumber(value: unknown) {
  const number = typeof value === "number" ? value : Number(value);
  return Number.isFinite(number) ? number : 0;
}

function asText(value: unknown) {
  return typeof value === "string" ? value : "";
}

export function mapBroadcastAudience(
  raw: unknown,
): BroadcastAudience | null {
  if (!raw || typeof raw !== "object") {
    return null;
  }

  const value = raw as Record<string, unknown>;
  const scope = value.scope === "ALL_BILLERS" ? "ALL_BILLERS" : "ULP_BILLERS";

  return {
    scope,
    recipientCount: asNumber(value.recipient_count),
    canSendAll: value.can_send_all === true,
    ulpName: asText(value.ulp_name),
    senderRole: asText(value.sender_role).toUpperCase(),
  };
}

export function mapBroadcastRows(raw: unknown): BroadcastRow[] {
  if (!Array.isArray(raw)) {
    return [];
  }

  return raw.map((item) => {
    const row =
      item && typeof item === "object"
        ? (item as Record<string, unknown>)
        : {};

    return {
      id: asText(row.id),
      title: asText(row.title),
      message: asText(row.message),
      scope:
        row.scope === "ALL_BILLERS" ? "ALL_BILLERS" : "ULP_BILLERS",
      targetUlpName: asText(row.target_ulp_name),
      senderName: asText(row.sender_name) || "Admin",
      senderRole: asText(row.sender_role).toUpperCase(),
      recipientCount: asNumber(row.recipient_count),
      readCount: asNumber(row.read_count),
      createdAt: asText(row.created_at),
      totalCount: asNumber(row.total_count),
    };
  });
}

export function broadcastScopeLabel(row: BroadcastRow) {
  return row.scope === "ALL_BILLERS"
    ? "Semua ULP"
    : row.targetUlpName || "ULP";
}

export function broadcastReadPercent(row: BroadcastRow) {
  if (row.recipientCount <= 0) {
    return 0;
  }

  return Math.max(
    0,
    Math.min(100, Math.round((row.readCount / row.recipientCount) * 100)),
  );
}
