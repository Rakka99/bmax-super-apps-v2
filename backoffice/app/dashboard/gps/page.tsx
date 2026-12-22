import { requireStaff } from "@/lib/auth";
import type { LiveBillerLocation } from "@/lib/live-gps";
import { PageHeader } from "../ui";
import { GpsLive } from "./gps-live";

const UUID_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export default async function GpsPage({
  searchParams,
}: {
  searchParams: Promise<{ profile?: string | string[] }>;
}) {
  const params = await searchParams;
  const profileParam = Array.isArray(params.profile)
    ? params.profile[0]
    : params.profile;
  const requestedProfile =
    typeof profileParam === "string" && UUID_RE.test(profileParam)
      ? profileParam
      : null;

  const { supabase, profile } = await requireStaff();
  const noScope = profile.role === "SUPERVISOR" && !profile.ulp_id;
  let rows: LiveBillerLocation[] = [];
  let error: string | null = null;

  if (!noScope) {
    const result = await supabase.rpc("admin_live_biller_locations");

    if (result.error) {
      console.error("Gagal memuat GPS biller:", result.error.message);
      error = "Posisi biller belum dapat dimuat.";
    } else {
      rows = (result.data ?? []) as LiveBillerLocation[];
    }
  }

  return (
    <main className="content">
      <PageHeader
        title="Monitoring GPS"
        description="Peta lokasi terakhir, detail perangkat, dan jejak posisi biller hingga 30 hari. Alamat memakai OpenStreetMap; umur posisi dan scope ULP dihitung server."
        total={rows.length}
        unit="Posisi"
      />

      {noScope ? (
        <p className="empty-state" role="status">
          Akun supervisor ini belum memiliki ULP, sehingga tidak ada posisi
          biller yang dapat ditampilkan.
        </p>
      ) : (
        <GpsLive
          initialRows={rows}
          initialError={error}
          initialUpdatedAt={new Date().toISOString()}
          initialSelectedId={requestedProfile}
        />
      )}

    </main>
  );
}
