import { getApiStaff } from "@/lib/api-auth";
import { GPS_TRAIL_POINT_LIMIT, type GpsTrailPoint } from "@/lib/live-gps";

export const dynamic = "force-dynamic";

const UUID_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Jejak posisi satu biller untuk peta trail. Rentang dibatasi 30 hari (retensi
 * server) dan jumlah titik dibatasi 2.000 oleh RPC. Bila batas itu tercapai,
 * response menandai `truncated` supaya UI menyebut titik terbaru, bukan seluruh
 * rentang. Scope ULP ditegakkan server.
 */
export async function GET(request: Request) {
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
      { points: [], fetchedAt: new Date().toISOString() },
      { headers: { "cache-control": "no-store" } },
    );
  }

  const url = new URL(request.url);
  const profileId = (url.searchParams.get("profile_id") ?? "").trim();

  if (!UUID_RE.test(profileId)) {
    return Response.json(
      { error: "INVALID_PROFILE" },
      { status: 400, headers: { "cache-control": "no-store" } },
    );
  }

  const hoursRaw = Number(url.searchParams.get("hours") ?? "6");
  const hours = Number.isFinite(hoursRaw)
    ? Math.min(Math.max(Math.round(hoursRaw), 1), 24 * 30)
    : 6;

  const now = new Date();
  const from = new Date(now.getTime() - hours * 60 * 60 * 1000);

  const result = await supabase.rpc("admin_biller_location_history", {
    p_profile_id: profileId,
    p_from: from.toISOString(),
    p_to: now.toISOString(),
    p_limit: GPS_TRAIL_POINT_LIMIT,
  });

  if (result.error) {
    console.error("Gagal memuat jejak GPS:", result.error.message);
    return Response.json(
      { error: "TRAIL_UNAVAILABLE" },
      { status: 502, headers: { "cache-control": "no-store" } },
    );
  }

  const rawPoints = (result.data ?? []) as GpsTrailPoint[];
  const points = rawPoints
    .filter(
      (point) =>
        typeof point.latitude === "number" &&
        typeof point.longitude === "number" &&
        Number.isFinite(point.latitude) &&
        Number.isFinite(point.longitude) &&
        !(point.latitude === 0 && point.longitude === 0),
    )
    // Server mengirim terbaru lebih dulu; polyline butuh urutan kronologis.
    .reverse();

  return Response.json(
    {
      points,
      hours,
      limit: GPS_TRAIL_POINT_LIMIT,
      // RPC hanya mengembalikan N titik terbaru. Tandai agar UI tidak
      // mengklaim bahwa seluruh rentang 30 hari sudah digambar.
      truncated: rawPoints.length >= GPS_TRAIL_POINT_LIMIT,
      fetchedAt: now.toISOString(),
    },
    { headers: { "cache-control": "no-store" } },
  );
}
