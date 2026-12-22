"use client";

import { useState } from "react";
import type { NavItem } from "@/lib/features";
import { SidebarNav } from "./sidebar-nav";
import { SidebarSearch } from "./sidebar-search";

function matchesMenu(item: NavItem, query: string) {
  if (!query) return true;

  return (
    item.label.toLocaleLowerCase("id-ID").includes(query) ||
    item.href.toLocaleLowerCase("id-ID").includes(query)
  );
}

/** Search + navigasi sidebar dalam satu state, dipakai desktop dan drawer. */
export function SidebarMenu({
  main,
  other,
  onNavigate,
}: {
  main: NavItem[];
  other: NavItem[];
  onNavigate?: () => void;
}) {
  const [query, setQuery] = useState("");
  const normalizedQuery = query.trim().toLocaleLowerCase("id-ID");
  const filteredMain = main.filter((item) => matchesMenu(item, normalizedQuery));
  const filteredOther = other.filter((item) =>
    matchesMenu(item, normalizedQuery),
  );
  const resultCount = filteredMain.length + filteredOther.length;

  return (
    <>
      <SidebarSearch value={query} onChange={setQuery} />
      <SidebarNav
        main={filteredMain}
        other={filteredOther}
        onNavigate={() => {
          setQuery("");
          onNavigate?.();
        }}
      />
      {normalizedQuery && resultCount === 0 ? (
        <p className="sidebar-menu-empty" role="status">
          Menu “{query.trim()}” tidak ditemukan.
        </p>
      ) : null}
    </>
  );
}
