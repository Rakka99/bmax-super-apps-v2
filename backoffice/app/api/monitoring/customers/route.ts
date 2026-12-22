import { getApiStaff } from "@/lib/api-auth";
import {
  hasMonitoringCustomerFilter,
  loadMonitoringCustomerPage,
  MONITORING_CUSTOMER_MAX_PAGE_SIZE,
  MONITORING_CUSTOMER_PAGE_SIZE,
  type MonitoringCustomerFilters,
} from "@/lib/monitoring-customers";

export const dynamic = "force-dynamic";

function cleanText(value: string | null, maxLength: number) {
  return (value ?? "")
    .replace(/[%(),*\\"]/g, " ")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, maxLength);
}

function parseInteger(value: string | null, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) ? Math.trunc(parsed) : fallback;
}

export async function GET(request: Request) {
  const staff = await getApiStaff();

  if (!staff) {
    return Response.json(
      { error: "UNAUTHORIZED" },
      { status: 401, headers: { "cache-control": "no-store" } },
    );
  }

  if (staff.profile.role === "SUPERVISOR" && !staff.profile.ulp_id) {
    return Response.json(
      { rows: [], total: 0, hasMore: false },
      { headers: { "cache-control": "no-store" } },
    );
  }

  const { searchParams } = new URL(request.url);
  const wilayah = cleanText(searchParams.get("wilayah"), 60);

  const filters: MonitoringCustomerFilters = {
    period: (searchParams.get("period") ?? "").replace(/\D/g, "").slice(0, 6),
    q: cleanText(searchParams.get("q"), 60),
    wilayah,
    biller: cleanText(searchParams.get("biller"), 80),
    rbm: cleanText(searchParams.get("rbm"), 30),
  };

  if (!hasMonitoringCustomerFilter(filters)) {
    return Response.json(
      { rows: [], total: 0, hasMore: false },
      { headers: { "cache-control": "no-store" } },
    );
  }

  const offset = Math.max(0, parseInteger(searchParams.get("offset"), 0));
  const limit = Math.min(
    MONITORING_CUSTOMER_MAX_PAGE_SIZE,
    Math.max(
      1,
      parseInteger(searchParams.get("limit"), MONITORING_CUSTOMER_PAGE_SIZE),
    ),
  );

  const { page, error } = await loadMonitoringCustomerPage(
    staff.supabase,
    filters,
    offset,
    limit,
  );

  if (error) {
    return Response.json(
      { error },
      { status: 502, headers: { "cache-control": "no-store" } },
    );
  }

  return Response.json(
    {
      rows: page.rows,
      total: page.total,
      hasMore: page.hasMore,
    },
    { headers: { "cache-control": "no-store" } },
  );
}
