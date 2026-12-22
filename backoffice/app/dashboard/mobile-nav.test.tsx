import type { ReactNode } from "react";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { NavGroup } from "@/lib/features";
import { MobileNav } from "./mobile-nav";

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

const groups: NavGroup[] = [
  {
    title: "UTAMA",
    items: [
      { href: "/dashboard", label: "Ringkasan" },
      { href: "/dashboard/operations", label: "Pusat Operasional" },
    ],
  },
  {
    title: "DATA",
    items: [{ href: "/dashboard/customers", label: "Pelanggan" }],
  },
];

function renderDrawer() {
  return render(
    <MobileNav
      groups={groups}
      scopeName="Sumedang Kota"
      roleLabel="Admin ULP"
      email="admin@example.test"
    />,
  );
}

describe("MobileNav focus trap", () => {
  it("keeps Tab and Shift+Tab inside the open drawer", async () => {
    const user = userEvent.setup();
    renderDrawer();

    await user.click(screen.getByRole("button", { name: "Buka menu navigasi" }));

    const drawer = screen.getByRole("dialog", { name: "Menu navigasi" });
    const closeButton = screen.getByRole("button", {
      name: "Tutup menu navigasi",
    });

    expect(document.activeElement).toBe(closeButton);

    const search = screen.getByRole("searchbox", {
      name: "Cari menu",
    });

    await user.tab();
    expect(document.activeElement).toBe(search);

    await user.tab();
    expect(document.activeElement).toBe(
      screen.getByRole("link", { name: "Ringkasan" }),
    );

    await user.tab({ shift: true });
    expect(document.activeElement).toBe(search);

    await user.tab({ shift: true });
    expect(document.activeElement).toBe(closeButton);

    await user.tab({ shift: true });
    expect(document.activeElement).toBe(
      screen.getByRole("link", { name: "Pusat Operasional" }),
    );

    await user.tab();
    expect(document.activeElement).toBe(closeButton);
    expect(drawer.contains(document.activeElement)).toBe(true);
  });

  it("closes on Escape, restores focus, and unlocks page scrolling", async () => {
    const user = userEvent.setup();
    renderDrawer();

    const trigger = screen.getByRole("button", { name: "Buka menu navigasi" });
    await user.click(trigger);

    expect(document.body.style.overflow).toBe("hidden");

    await user.keyboard("{Escape}");

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
    });
    await waitFor(() => {
      expect(document.activeElement).toBe(trigger);
    });
    expect(document.body.style.overflow).toBe("");
  });
});
