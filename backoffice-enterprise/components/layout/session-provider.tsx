"use client";

import * as React from "react";
import type { Session } from "@/lib/types";

const SessionContext = React.createContext<Session | null>(null);

export function SessionProvider({ session, children }: { session: Session; children: React.ReactNode }) {
  return <SessionContext.Provider value={session}>{children}</SessionContext.Provider>;
}

export function useSession() {
  const session = React.useContext(SessionContext);
  if (!session) throw new Error("useSession harus dipakai di dalam SessionProvider");
  return session;
}
