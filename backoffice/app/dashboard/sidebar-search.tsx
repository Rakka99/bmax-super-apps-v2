"use client";

import { useEffect, useRef } from "react";

/**
 * Pencarian katalog menu sidebar. Nilai dikendalikan oleh SidebarMenu agar
 * daftar navigasi bisa difilter tanpa memanggil query pelanggan.
 */
export function SidebarSearch({
  value,
  onChange,
}: {
  value: string;
  onChange: (value: string) => void;
}) {
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    function handleKeyDown(event: KeyboardEvent) {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
        const input = inputRef.current;
        if (!input || input.offsetParent === null) return;

        event.preventDefault();
        input.focus();
        input.select();
      }
    }

    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, []);

  return (
    <div className="sidebar-search" role="search">
      <svg
        className="sidebar-search-icon"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.8"
        strokeLinecap="round"
        aria-hidden="true"
      >
        <circle cx="11" cy="11" r="6.5" />
        <path d="M16 16l4 4" />
      </svg>
      <input
        ref={inputRef}
        type="search"
        value={value}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === "Escape") {
            onChange("");
            event.currentTarget.blur();
          }
        }}
        placeholder="Cari menu…"
        aria-label="Cari menu"
        autoComplete="off"
      />
      {value ? (
        <button
          type="button"
          className="sidebar-search-clear"
          aria-label="Bersihkan pencarian menu"
          onClick={() => {
            onChange("");
            inputRef.current?.focus();
          }}
        >
          ×
        </button>
      ) : null}
    </div>
  );
}
