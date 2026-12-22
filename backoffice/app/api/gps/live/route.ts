import { getApiStaff } from "@/lib/api-auth";

export const dynamic = "force-dynamic";

export async function GET() {
  const staff = await getApiStaff();

  if (!staff) {
    return Response.json(
      { error: "UNAUTHORIZED" },
      { status: 401, headers: { "cache-control": "no-store" } },
    );
  }

  const { supabase, profile } = staff;

  if (profile.role === "SUPERVISOR" && !profile.ulp_id) {
    return Response.json(
      { rows: [], fetchedAt: new Date().toISOString() },
      { headers: { "cache-control": "no-store" } },
    );
  }

  const result = await supabase.rpc("admin_live_biller_locations");

  if (result.error) {
    console.error("Gagal memuat GPS live:", result.error.message);
    return Response.json(
      { error: "GPS_UNAVAILABLE" },
      { status: 502, headers: { "cache-control": "no-store" } },
    );
  }

  return Response.json(
    {
      rows: result.data ?? [],
      fetchedAt: new Date().toISOString(),
    },
    { headers: { "cache-control": "no-store" } },
  );
}
