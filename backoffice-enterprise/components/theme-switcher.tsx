"use client";

import { Check, Palette } from "lucide-react";
import { THEMES, THEME_IDS } from "@/lib/theme";
import { useTheme } from "@/components/layout/theme-provider";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { cn } from "@/lib/utils";

export function ThemeSwitcher({ compact = false }: { compact?: boolean }) {
  const { theme, setTheme } = useTheme();

  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <button
          type="button"
          className={cn(
            "relative flex items-center gap-2 rounded-xl border border-white/80 bg-white/70 text-[color:var(--text-soft)] shadow-sm transition hover:bg-white",
            compact ? "h-9 w-9 justify-center p-0" : "px-3 py-2",
          )}
          aria-label="Ganti tema"
          title="Ganti tema"
        >
          <Palette className="h-4 w-4" />
          {!compact ? <span className="text-[10px] font-semibold uppercase tracking-wide">{THEMES[theme].short}</span> : null}
        </button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-72">
        <DropdownMenuLabel>Tema Visual</DropdownMenuLabel>
        {THEME_IDS.map((id) => {
          const item = THEMES[id];
          const active = theme === id;
          return (
            <DropdownMenuItem key={id} onSelect={() => setTheme(id)} className="items-start gap-2.5 py-2.5">
              <span className="mt-0.5 flex shrink-0 gap-1">
                {item.swatches.map((color) => <span key={color} className="h-3 w-3 rounded-full border border-white/80" style={{ background: color }} />)}
              </span>
              <span className="min-w-0 flex-1">
                <span className="flex items-center gap-1.5 text-[11px] font-semibold text-[color:var(--text)]">
                  {item.name}
                  {active ? <Check className="h-3 w-3 text-[color:var(--primary)]" /> : null}
                </span>
                <span className="mt-0.5 block text-[9px] leading-4 text-[color:var(--muted)]">{item.description}</span>
              </span>
            </DropdownMenuItem>
          );
        })}
        <DropdownMenuSeparator />
        <p className="px-3 py-2 text-[9px] leading-4 text-[color:var(--muted)]">Preferensi tema disimpan lokal di browser demo.</p>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

export function ThemeCards() {
  const { theme, setTheme } = useTheme();
  return (
    <div className="grid gap-3 sm:grid-cols-3">
      {THEME_IDS.map((id) => {
        const item = THEMES[id];
        const active = theme === id;
        return (
          <button
            key={id}
            type="button"
            onClick={() => setTheme(id)}
            className={cn(
              "rounded-2xl border p-3 text-left transition duration-200 hover:-translate-y-0.5",
              active ? "border-[color:var(--primary-border-strong)] bg-[var(--primary-soft)] shadow-[0_18px_40px_-26px_var(--shadow-color)]" : "border-[color:var(--border)] bg-[var(--surface)]",
            )}
          >
            <div className="flex items-center justify-between">
              <span className="flex gap-1">
                {item.swatches.map((color) => <span key={color} className="h-5 w-5 rounded-full border border-white/80 shadow-sm" style={{ background: color }} />)}
              </span>
              {active ? <Check className="h-4 w-4 text-[color:var(--primary)]" /> : null}
            </div>
            <p className="mt-3 text-[11px] font-semibold text-[color:var(--text)]">{item.name}</p>
            <p className="mt-1 text-[9px] leading-4 text-[color:var(--muted)]">{item.description}</p>
          </button>
        );
      })}
    </div>
  );
}
