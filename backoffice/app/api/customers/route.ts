import { getApiStaff } from "@/lib/api-auth";
import {
  cleanDirectoryText,
  DIRECTORY_PAGE_SIZE,
  loadCustomerDirectoryPage,
} from "@/lib/directory-pages";

export const dynamic = "force-dynamic";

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
  const statusRaw = (searchParams.get("status") ?? "").toUpperCase();

  const filters = {
    q: cleanDirectoryText(searchParams.get("q") ?? "", 60),
    status: statusRaw === "ACTIVE" || statusRaw === "INACTIVE" ? statusRaw : "",
    biller: cleanDirectoryText(searchParams.get("biller") ?? "", 80),
    rbm: cleanDirectoryText(searchParams.get("rbm") ?? "", 30),
  };

  const offset = Math.max(0, parseInteger(searchParams.get("offset"), 0));
  const limit = Math.max(
    1,
    parseInteger(searchParams.get("limit"), DIRECTORY_PAGE_SIZE),
  );

  const { page, error } = await loadCustomerDirectoryPage(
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
    { rows: page.rows, total: page.total, hasMore: page.hasMore },
    { headers: { "cache-control": "no-store" } },
  );
}
