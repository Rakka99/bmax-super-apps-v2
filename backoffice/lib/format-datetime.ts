export const JAKARTA_TIME_ZONE = "Asia/Jakarta";

function parseDate(value: string | Date | null | undefined) {
  if (value === null || value === undefined) {
    return null;
  }

  const date = value instanceof Date ? value : new Date(value);
  return Number.isNaN(date.getTime()) ? null : date;
}

export function formatDateTime(value: string | null | undefined) {
  const date = parseDate(value);

  if (!date) {
    return "—";
  }

  return `${new Intl.DateTimeFormat("id-ID", {
    day: "2-digit",
    month: "short",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    timeZone: JAKARTA_TIME_ZONE,
  }).format(date)} WIB`;
}

export function formatJakartaTime(
  value: string | null | undefined,
  options: { seconds?: boolean } = {},
) {
  const date = parseDate(value);

  if (!date) {
    return "—";
  }

  return `${new Intl.DateTimeFormat("id-ID", {
    day: "2-digit",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
    second: options.seconds ? "2-digit" : undefined,
    hour12: false,
    timeZone: JAKARTA_TIME_ZONE,
  }).format(date)} WIB`;
}

export function formatJakartaDate(value: string | Date | null | undefined) {
  const date = parseDate(value);

  if (!date) {
    return "—";
  }

  return new Intl.DateTimeFormat("id-ID", {
    weekday: "long",
    day: "numeric",
    month: "long",
    year: "numeric",
    timeZone: JAKARTA_TIME_ZONE,
  }).format(date);
}
