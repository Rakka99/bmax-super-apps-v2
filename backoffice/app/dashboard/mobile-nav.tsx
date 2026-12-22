"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { usePathname } from "next/navigation";
import type { NavGroup } from "@/lib/features";
import { BrandLogo } from "./brand-logo";
import { splitNavItems } from "./nav-sections";
import { SidebarMenu } from "./sidebar-menu";

interface MobileNavProps {
  groups: NavGroup[];
  scopeName: string;
  roleLabel: string;
  email: string;
}

const FOCUSABLE_SELECTOR = [
  "a[href]",
  "button:not([disabled])",
  "input:not([disabled])",
  "select:not([disabled])",
  "textarea:not([disabled])",
  "[tabindex]:not([tabindex='-1'])",
].join(",");

export function MobileNav({ groups, scopeName, roleLabel, email }: MobileNavProps) {
  const [open, setOpen] = useState(false);
  const pathname = usePathname();
  const { main: mainItems, other: otherItems } = splitNavItems(
    groups.flatMap((group) => group.items),
  );
  const triggerRef = useRef<HTMLButtonElement>(null);
  const closeRef = useRef<HTMLButtonElement>(null);
  const drawerRef = useRef<HTMLElement>(null);

  const closeMenu = useCallback(() => {
    setOpen(false);
    requestAnimationFrame(() => triggerRef.current?.focus());
  }, []);

  useEffect(() => {
    setOpen(false);
  }, [pathname]);

  useEffect(() => {
    const desktopQuery = window.matchMedia("(min-width: 961px)");
    const handleDesktopChange = (event: MediaQueryListEvent) => {
      if (event.matches) setOpen(false);
    };

    desktopQuery.addEventListener("change", handleDesktopChange);
    return () => desktopQuery.removeEventListener("change", handleDesktopChange);
  }, []);

  useEffect(() => {
    if (!open) return;

    const previousOverflow = document.body.style.overflow;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.preventDefault();
        closeMenu();
        return;
      }

      if (event.key !== "Tab") return;

      const drawer = drawerRef.current;
      if (!drawer) return;

      const focusableElements = Array.from(
        drawer.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR),
      ).filter(
        (element) =>
          !element.hasAttribute("disabled") &&
          element.getAttribute("aria-hidden") !== "true" &&
          element.getClientRects().length > 0,
      );

      if (focusableElements.length === 0) {
        event.preventDefault();
        return;
      }

      const first = focusableElements[0];
      const last = focusableElements[focusableElements.length - 1];
      const activeElement = document.activeElement;

      if (!drawer.contains(activeElement)) {
        event.preventDefault();
        (event.shiftKey ? last : first).focus();
        return;
      }

      if (event.shiftKey && activeElement === first) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && activeElement === last) {
        event.preventDefault();
        first.focus();
      }
    };

    document.body.style.overflow = "hidden";
    document.addEventListener("keydown", handleKeyDown);
    closeRef.current?.focus();

    return () => {
      document.removeEventListener("keydown", handleKeyDown);
      document.body.style.overflow = previousOverflow;
    };
  }, [open, closeMenu]);

  return (
    <>
      <button
        ref={triggerRef}
        className="mobile-menu-button"
        type="button"
        aria-label="Buka menu navigasi"
        aria-haspopup="dialog"
        aria-controls="mobile-nav-drawer"
        aria-expanded={open}
        onClick={() => setOpen(true)}
      >
        <span className="mobile-menu-bars" aria-hidden="true">
          <span />
          <span />
          <span />
        </span>
      </button>

      {open
        ? createPortal(
            <div className="mobile-drawer-backdrop" onClick={closeMenu}>
              <aside
                ref={drawerRef}
                id="mobile-nav-drawer"
                className="mobile-drawer"
                role="dialog"
                aria-modal="true"
                aria-label="Menu navigasi"
                onClick={(event) => event.stopPropagation()}
              >
                <div className="mobile-drawer-head">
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
                  <button
                    ref={closeRef}
                    className="mobile-drawer-close"
                    type="button"
                    aria-label="Tutup menu navigasi"
                    onClick={closeMenu}
                  >
                    <span aria-hidden="true">×</span>
                  </button>
                </div>

                <div className="mobile-drawer-nav">
                  <SidebarMenu
                    main={mainItems}
                    other={otherItems}
                    onNavigate={closeMenu}
                  />
                </div>

                <div className="sidebar-plan">
                  <div className="sidebar-plan-head">
                    <span className="sidebar-plan-badge">LIVE</span>
                    <span className="status-dot" aria-hidden="true" />
                    <span>Online</span>
                  </div>
                  <p className="sidebar-plan-title">{scopeName}</p>
                  <div className="sidebar-plan-meta">
                    <span>{roleLabel}</span>
                    <span title={email}>{email}</span>
                  </div>
                </div>

                <div className="sidebar-foot">
                  <span className="status-dot" aria-hidden="true" />
                  <span>bmax.web.id · live</span>
                </div>
              </aside>
            </div>,
            document.body,
          )
        : null}
    </>
  );
}
