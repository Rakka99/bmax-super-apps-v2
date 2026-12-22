"use client";

import * as React from "react";
import { AnimatePresence, motion } from "motion/react";
import { Zap } from "lucide-react";

export function Splash() {
  const [visible, setVisible] = React.useState(true);

  React.useEffect(() => {
    if (window.sessionStorage.getItem("bmax-splash-seen") === "1") {
      setVisible(false);
      return;
    }
    const timer = window.setTimeout(() => {
      window.sessionStorage.setItem("bmax-splash-seen", "1");
      setVisible(false);
    }, 900);
    return () => window.clearTimeout(timer);
  }, []);

  return (
    <AnimatePresence>
      {visible ? (
        <motion.div
          className="fixed inset-0 z-[100] flex items-center justify-center overflow-hidden bg-[var(--navy-deep)]"
          initial={{ opacity: 1 }}
          exit={{ opacity: 0, transition: { duration: 0.35 } }}
        >
          <div className="absolute inset-0 bg-[radial-gradient(600px_300px_at_30%_20%,rgba(8,169,232,0.3),transparent_60%),radial-gradient(500px_280px_at_75%_70%,rgba(29,111,242,0.35),transparent_60%)]" />
          <motion.div
            className="relative flex flex-col items-center"
            initial={{ scale: 0.94, opacity: 0 }}
            animate={{ scale: 1, opacity: 1 }}
            transition={{ duration: 0.4, ease: [0.22, 1, 0.36, 1] }}
          >
            <div className="relative flex h-20 w-20 items-center justify-center rounded-3xl bg-gradient-to-br from-[var(--primary-bright)] to-[var(--primary)] shadow-[0_24px_70px_-20px_rgba(55,182,255,0.9)]">
              <Zap className="h-10 w-10 text-white" fill="currentColor" />
              <span className="absolute -right-1 -top-1 h-4 w-4 rounded-full border-[3px] border-[color:var(--navy-deep)] bg-[var(--success-bright)]" />
            </div>
            <p className="mt-5 text-sm font-bold tracking-[0.28em] text-white">BMAX</p>
            <p className="mt-1 text-[10px] font-medium uppercase tracking-[0.3em] text-[color:var(--sidebar-accent)]">Enterprise Control Center</p>
            <div className="mt-6 h-1 w-36 overflow-hidden rounded-full bg-white/10">
              <motion.div className="h-full rounded-full bg-gradient-to-r from-[var(--primary-bright)] to-[var(--success-bright)]" initial={{ width: "0%" }} animate={{ width: "100%" }} transition={{ duration: 0.8, ease: "easeInOut" }} />
            </div>
          </motion.div>
        </motion.div>
      ) : null}
    </AnimatePresence>
  );
}
