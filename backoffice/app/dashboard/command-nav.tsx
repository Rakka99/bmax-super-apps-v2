"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";

export type CommandGroup = {
  label: string;
  href: string;
  hrefs: string[];
};

export function CommandNav({ groups }: { groups: CommandGroup[] }) {
  const pathname = usePathname();

  return (
    <nav className="command-nav" aria-label="Kategori backoffice">
      {groups.map((group) => {
        const active = group.hrefs.some((href) => {
          const path = href.split("#")[0];
          return path === "/dashboard"
            ? pathname === "/dashboard"
            : pathname.startsWith(path);
        });

        return (
          <Link
            key={group.label}
            className={`command-pill${active ? " is-active" : ""}`}
            href={group.href}
            aria-current={active ? "page" : undefined}
          >
            {group.label}
          </Link>
        );
      })}
    </nav>
  );
}
