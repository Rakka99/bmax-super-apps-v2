import { getApiStaff } from "@/lib/api-auth";

export const dynamic = "force-dynamic";

function coordinate(value: string | null, limit: number) {
  if (!value) {
    return null;
  }

  const parsed = Number(value);
  return Number.isFinite(parsed) && Math.abs(parsed) <= limit ? parsed : null;
}

/**
 * Alamat tidak disimpan pada heartbeat biller. Reverse geocoding dilakukan di
 * server agar tidak membebani browser dan tidak membocorkan sesi ke layanan
 * luar. Jika OSM tidak menjawab, UI tetap menampilkan koordinat tanpa mengarang
 * alamat.
 */
export async function GET(request: Request) {
  const staff = await getApiStaff();

  if (!staff) {
    return Response.json({ address: null }, { status: 401 });
  }

  const url = new URL(request.url);
  const lat = coordinate(url.searchParams.get("lat"), 90);
  const lon = coordinate(url.searchParams.get("lon"), 180);

  if (lat === null || lon === null || (lat === 0 && lon === 0)) {
    return Response.json({ address: null }, { status: 400 });
  }

  const reverse = new URL("https://nominatim.openstreetmap.org/reverse");
  reverse.searchParams.set("format", "jsonv2");
  reverse.searchParams.set("lat", String(lat));
  reverse.searchParams.set("lon", String(lon));
  reverse.searchParams.set("zoom", "18");
  reverse.searchParams.set("addressdetails", "1");
  reverse.searchParams.set("accept-language", "id");

  try {
    const response = await fetch(reverse, {
      headers: {
        "User-Agent":
          "BMAX-SuperApps-Backoffice/1.0 (https://backoffice.bmax.web.id)",
        Accept: "application/json",
      },
      next: { revalidate: 86_400 },
    });

    if (!response.ok) {
      return Response.json(
        { address: null, source: "OpenStreetMap" },
        { headers: { "cache-control": "no-store" } },
      );
    }

    const data = (await response.json()) as {
      display_name?: unknown;
    };
    const address =
      typeof data.display_name === "string" && data.display_name.trim()
        ? data.display_name.trim()
        : null;

    return Response.json(
      { address, source: "OpenStreetMap" },
      { headers: { "cache-control": "no-store" } },
    );
  } catch {
    return Response.json(
      { address: null, source: "OpenStreetMap" },
      { headers: { "cache-control": "no-store" } },
    );
  }
}
