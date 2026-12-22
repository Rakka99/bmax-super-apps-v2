import { logoutAction } from "../actions";
import { getUlpById, requireStaff } from "@/lib/auth";
import { navGroupsFor } from "@/lib/features";
import { BrandLogo } from "./brand-logo";
import { MobileNav } from "./mobile-nav";
import { splitNavItems } from "./nav-sections";
import { SidebarMenu } from "./sidebar-menu";
import { TopbarBreadcrumb } from "./topbar-breadcrumb";


export default async function DashboardLayout({
  children,
}: Readonly<{ children: React.ReactNode }>) {
  const { profile } = await requireStaff();

  const roleLabel =
    profile.role === "ADMIN"
      ? profile.ulp_id
        ? "Admin ULP"
        : "Admin global"
      : "Supervisor";

  const ulp = profile.ulp_id ? await getUlpById(profile.ulp_id) : null;
  const scopeName =
    profile.role === "ADMIN" && !profile.ulp_id
      ? "Semua ULP"
      : ulp?.name ?? "ULP belum ditetapkan";
  const navGroups = navGroupsFor(profile.role);
  const { main: mainItems, other: otherItems } = splitNavItems(
    navGroups.flatMap((group) => group.items),
  );
  const displayName = profile.full_name || profile.email || "Admin";
  const firstName = displayName.split(/[ @]/)[0] || "Admin";

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="sidebar-brand">
          <BrandLogo />
          <div>
            <p className="brand-name">BMAX</p>
            <p className="brand-subtitle">
              PLN Electricity Services
              <br />
              Backoffice
            </p>
          </div>
        </div>

        <SidebarMenu main={mainItems} other={otherItems} />

        <div className="sidebar-plan">
          <div className="sidebar-plan-head">
            <span className="sidebar-plan-badge">LIVE</span>
            <span className="status-dot" aria-hidden="true" />
            <span>Online</span>
          </div>
          <p className="sidebar-plan-title">{scopeName}</p>
          <div className="sidebar-plan-meta">
            <span>{roleLabel}</span>
            <span>v0.2</span>
          </div>
        </div>

        <div className="sidebar-foot">
          <span className="status-dot" aria-hidden="true" />
          <span>bmax.web.id · live</span>
        </div>
      </aside>

      <div className="workspace">
        <header className="topbar">
          <div className="topbar-main">
            <MobileNav
              groups={navGroups}
              scopeName={scopeName}
              roleLabel={roleLabel}
              email={profile.email}
            />
            <div className="topbar-title-wrap">
              <TopbarBreadcrumb />
              <p className="topbar-title">Welcome back, {firstName}</p>
              <p className="topbar-subtitle">
                Ringkasan operasional Bmax hari ini.
              </p>
            </div>
          </div>

          <div className="topbar-actions">
            <span className="topbar-live-pill">
              <span className="live-dot" aria-hidden="true" />
              LIVE
            </span>
            <div className="account">
              <div className="account-avatar" aria-hidden="true">
                {displayName.slice(0, 1).toUpperCase()}
              </div>
              <div className="account-copy">
                <strong>{displayName}</strong>
                <span>
                  {roleLabel} · {profile.email}
                </span>
              </div>
              <form action={logoutAction}>
                <button className="button button-ghost button-small" type="submit">
                  Keluar
                </button>
              </form>
            </div>
          </div>
        </header>

        {children}
      </div>
    </div>
  );
}
