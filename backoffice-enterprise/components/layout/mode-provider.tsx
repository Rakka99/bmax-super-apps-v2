"use client";

import * as React from "react";

type Mode = "demo" | "live";

const ModeContext = React.createContext<{
  mode: Mode;
  setMode: (mode: Mode) => void;
} | null>(null);

export function ModeProvider({ children }: { children: React.ReactNode }) {
  const [mode, setModeState] = React.useState<Mode>("demo");

  React.useEffect(() => {
    const stored = window.localStorage.getItem("bmax-mode");
    if (stored === "live" || stored === "demo") setModeState(stored);
  }, []);

  const setMode = React.useCallback((next: Mode) => {
    setModeState(next);
    window.localStorage.setItem("bmax-mode", next);
  }, []);

  return <ModeContext.Provider value={{ mode, setMode }}>{children}</ModeContext.Provider>;
}

export function useMode() {
  const context = React.useContext(ModeContext);
  if (!context) throw new Error("useMode harus dipakai di dalam ModeProvider");
  return context;
}
