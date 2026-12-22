import type { ReactNode } from "react";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { NavItem } from "@/lib/features";
import { SidebarMenu } from "./sidebar-menu";

vi.mock("next/navigation", () => ({
  usePathname: () => "/dashboard",
}));

vi.mock("next/link", async () => {
  const React = await import("react");
  return {
    default: ({
      href,
      children,
      ...props
    }: {
      href: string;
      children: ReactNode;
    } & Record<string, unknown>) =>
      React.createElement("a", { href, ...props }, children),
  };
});

const main: NavItem[] = [
  { href: "/dashboard", label: "Ringkasan" },
  { href: "/dashboard/monitoring", label: "Monitoring" },
  { href: "/dashboard/customers", label: "Pelanggan" },
];
const other: NavItem[] = [
  { href: "/dashboard/audit", label: "Audit Aktivitas" },
];

describe("SidebarMenu", () => {
  it("filters navigation by menu name instead of customer data", async () => {
    const user = userEvent.setup();
    render(<SidebarMenu main={main} other={other} />);

    const search = screen.getByRole("searchbox", { name: "Cari menu" });
    await user.type(search, "monitor");

    expect(screen.getByRole("link", { name: "Monitoring" })).toBeTruthy();
    expect(screen.queryByRole("link", { name: "Pelanggan" })).toBeNull();
    expect(screen.queryByRole("link", { name: "Audit Aktivitas" })).toBeNull();
  });

  it("shows an empty state and clears the query with Escape", async () => {
    const user = userEvent.setup();
    render(<SidebarMenu main={main} other={other} />);

    const search = screen.getByRole("searchbox", { name: "Cari menu" });
    await user.type(search, "tidak-ada-menu");

    expect(screen.getByRole("status").textContent).toContain(
      "tidak ditemukan",
    );
    expect(screen.queryByRole("link", { name: "Ringkasan" })).toBeNull();

    await user.keyboard("{Escape}");

    expect((search as HTMLInputElement).value).toBe("");
    expect(screen.getByRole("link", { name: "Ringkasan" })).toBeTruthy();
  });
});
