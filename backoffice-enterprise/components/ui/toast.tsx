"use client";

import * as React from "react";
import { AnimatePresence, motion } from "motion/react";
import { AlertTriangle, CheckCircle2, Info, X, XCircle } from "lucide-react";
import { cn } from "@/lib/utils";

type ToastTone = "success" | "warning" | "danger" | "info";
type ToastInput = {
  title: string;
  description?: string;
  tone?: ToastTone;
};
type ToastItem = ToastInput & { id: number; tone: ToastTone };

const ToastContext = React.createContext<((input: ToastInput) => void) | null>(null);

export function ToastProvider({ children }: { children: React.ReactNode }) {
  const [items, setItems] = React.useState<ToastItem[]>([]);
  const counter = React.useRef(0);

  const dismiss = React.useCallback((id: number) => {
    setItems((current) => current.filter((item) => item.id !== id));
  }, []);

  const toast = React.useCallback(
    (input: ToastInput) => {
      const id = ++counter.current;
      const item: ToastItem = { ...input, id, tone: input.tone ?? "info" };
      setItems((current) => [...current.slice(-3), item]);
      window.setTimeout(() => dismiss(id), 4200);
    },
    [dismiss],
  );

  return (
    <ToastContext.Provider value={toast}>
      {children}
      <div className="pointer-events-none fixed bottom-5 right-5 z-[80] flex w-[calc(100%-2.5rem)] max-w-sm flex-col gap-2">
        <AnimatePresence initial={false}>
          {items.map((item) => (
            <motion.div
              key={item.id}
              initial={{ opacity: 0, y: 14, scale: 0.98 }}
              animate={{ opacity: 1, y: 0, scale: 1 }}
              exit={{ opacity: 0, x: 24, scale: 0.98 }}
              transition={{ duration: 0.22 }}
              className="glass-strong pointer-events-auto flex items-start gap-3 rounded-xl p-3.5 shadow-[0_16px_40px_-16px_rgba(4,28,60,0.45)]"
            >
              <ToastIcon tone={item.tone} />
              <div className="min-w-0 flex-1">
                <p className="text-xs font-semibold text-[color:var(--text)]">{item.title}</p>
                {item.description ? <p className="mt-0.5 text-[11px] leading-relaxed text-[color:var(--muted)]">{item.description}</p> : null}
              </div>
              <button type="button" onClick={() => dismiss(item.id)} className="rounded-md p-1 text-[color:var(--muted-2)] hover:bg-[var(--primary-soft)] hover:text-[color:var(--primary-strong)]">
                <X className="h-3.5 w-3.5" />
              </button>
            </motion.div>
          ))}
        </AnimatePresence>
      </div>
    </ToastContext.Provider>
  );
}

function ToastIcon({ tone }: { tone: ToastTone }) {
  const className = cn(
    "mt-0.5 h-4 w-4 shrink-0",
    tone === "success" && "text-[color:var(--success)]",
    tone === "warning" && "text-[color:var(--warning-strong)]",
    tone === "danger" && "text-[color:var(--danger)]",
    tone === "info" && "text-[color:var(--primary)]",
  );
  if (tone === "success") return <CheckCircle2 className={className} />;
  if (tone === "warning") return <AlertTriangle className={className} />;
  if (tone === "danger") return <XCircle className={className} />;
  return <Info className={className} />;
}

export function useToast() {
  const context = React.useContext(ToastContext);
  if (!context) throw new Error("useToast harus dipakai di dalam ToastProvider");
  return context;
}
