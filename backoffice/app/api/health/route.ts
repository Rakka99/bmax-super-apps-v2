export const dynamic = "force-dynamic";

export async function GET() {
  const configured = Boolean(
    process.env.NEXT_PUBLIC_SUPABASE_URL &&
      process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY,
  );

  return Response.json(
    {
      status: configured ? "ok" : "degraded",
      service: "bmax-backoffice",
      release: process.env.APP_RELEASE ?? "unknown",
      supabase: configured ? "configured" : "missing",
      time: new Date().toISOString(),
    },
    {
      status: configured ? 200 : 503,
      headers: { "cache-control": "no-store" },
    },
  );
}
