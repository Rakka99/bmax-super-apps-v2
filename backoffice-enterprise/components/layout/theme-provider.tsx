"use client";

import * as React from "react";
import { DEFAULT_THEME, isTheme, type Theme } from "@/lib/theme";

const STORAGE_KEY = "bmax-theme";

type ThemeContextValue = {
  theme: Theme;
  setTheme: (theme: Theme) => void;
};

const ThemeContext = React.createContext<ThemeContextValue | null>(null);

export function ThemeProvider({ children }: { children: React.ReactNode }) {
  const [theme, setThemeState] = React.useState<Theme>(DEFAULT_THEME);

  React.useEffect(() => {
    const stored = window.localStorage.getItem(STORAGE_KEY);
    const root = document.documentElement.dataset.theme;
    const next = isTheme(stored) ? stored : isTheme(root) ? root : DEFAULT_THEME;
    setThemeState(next);
    document.documentElement.dataset.theme = next;
  }, []);

  const setTheme = React.useCallback((next: Theme) => {
    setThemeState(next);
    document.documentElement.dataset.theme = next;
    window.localStorage.setItem(STORAGE_KEY, next);
  }, []);

  return <ThemeContext.Provider value={{ theme, setTheme }}>{children}</ThemeContext.Provider>;
}

export function useTheme() {
  const context = React.useContext(ThemeContext);
  if (!context) throw new Error("useTheme harus dipakai di dalam ThemeProvider");
  return context;
}
