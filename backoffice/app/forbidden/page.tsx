import Link from "next/link";
import { redirect } from "next/navigation";
import { logoutAction } from "../actions";
import { createSupabaseServerClient } from "@/lib/supabase/server";
import { isStaffRole } from "@/lib/roles";

export default async function ForbiddenPage({
  searchParams,
}: {
  searchParams: Promise<{ reason?: string }>;
}) {
  const params = await searchParams;
  const adminOnly = params.reason === "admin";
  const supabase = await createSupabaseServerClient();
  const {
    data: { user },
  } = await supabase.auth.getUser();

  if (!user) {
    redirect("/login");
  }

  const { data: profile } = await supabase
    .from("profiles")
    .select("full_name,email,role,active")
    .eq("id", user.id)
    .maybeSingle();

  const role = String(profile?.role ?? "").toUpperCase();

  if (profile?.active === true && isStaffRole(role) && !adminOnly) {
    redirect("/dashboard");
  }

  return (
    <main className="center-shell">
      <section className="denied-card">
        <div className="denied-icon" aria-hidden="true">
          !
        </div>
        <p className="eyebrow">Akses ditolak</p>
        <h1>
          {adminOnly
            ? "Halaman ini hanya untuk ADMIN."
            : "Akun ini bukan staff backoffice."}
        </h1>
        <p>
          {adminOnly ? (
            <>
              Akun <strong>{profile?.email || user.email}</strong> memiliki role{" "}
              <strong>{role || "TIDAK DIKETAHUI"}</strong>. Modul ini termasuk
              infrastruktur/master data yang tidak dibuka untuk SUPERVISOR.
            </>
          ) : (
            <>
              Akun <strong>{profile?.email || user.email}</strong> tidak memiliki
              role <strong>ADMIN</strong> atau <strong>SUPERVISOR</strong>, atau
              statusnya tidak aktif. Hubungi administrator jika akses ini
              seharusnya diberikan.
            </>
          )}
        </p>

        {adminOnly ? (
          <Link className="button button-primary" href="/dashboard">
            Kembali ke ringkasan
          </Link>
        ) : (
          <form action={logoutAction}>
            <button className="button button-primary" type="submit">
              Keluar dan kembali ke login
            </button>
          </form>
        )}

        <p className="login-footer">Bmax SuperApps · Backoffice</p>
      </section>
    </main>
  );
}
