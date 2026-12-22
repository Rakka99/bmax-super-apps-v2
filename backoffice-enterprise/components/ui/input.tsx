import * as React from "react";
import { cn } from "@/lib/utils";

export const Input = React.forwardRef<HTMLInputElement, React.InputHTMLAttributes<HTMLInputElement>>(
  ({ className, type, ...props }, ref) => (
    <input
      type={type}
      ref={ref}
      className={cn(
        "h-10 w-full rounded-xl border border-[color:var(--border-strong)] bg-white/80 px-3.5 text-sm text-[color:var(--text)] shadow-[inset_0_1px_2px_rgba(15,43,80,0.04)] outline-none transition placeholder:text-[color:var(--muted-2)] focus:border-[color:var(--primary-border-strong)] focus:ring-4 focus:ring-[color:var(--primary-border)]/60 disabled:cursor-not-allowed disabled:opacity-50",
        className,
      )}
      {...props}
    />
  ),
);
Input.displayName = "Input";

export const Textarea = React.forwardRef<HTMLTextAreaElement, React.TextareaHTMLAttributes<HTMLTextAreaElement>>(
  ({ className, ...props }, ref) => (
    <textarea
      ref={ref}
      className={cn(
        "min-h-24 w-full rounded-xl border border-[color:var(--border-strong)] bg-white/80 px-3.5 py-2.5 text-sm text-[color:var(--text)] outline-none transition placeholder:text-[color:var(--muted-2)] focus:border-[color:var(--primary-border-strong)] focus:ring-4 focus:ring-[color:var(--primary-border)]/60",
        className,
      )}
      {...props}
    />
  ),
);
Textarea.displayName = "Textarea";

export const Select = React.forwardRef<HTMLSelectElement, React.SelectHTMLAttributes<HTMLSelectElement>>(
  ({ className, children, ...props }, ref) => (
    <select
      ref={ref}
      className={cn(
        "h-10 w-full appearance-none rounded-xl border border-[color:var(--border-strong)] bg-white/80 px-3.5 text-sm text-[color:var(--text)] outline-none transition focus:border-[color:var(--primary-border-strong)] focus:ring-4 focus:ring-[color:var(--primary-border)]/60",
        className,
      )}
      {...props}
    >
      {children}
    </select>
  ),
);
Select.displayName = "Select";

export function Label({ className, ...props }: React.LabelHTMLAttributes<HTMLLabelElement>) {
  return <label className={cn("text-xs font-semibold text-[color:var(--text-soft)]", className)} {...props} />;
}

export function Field({ className, ...props }: React.HTMLAttributes<HTMLDivElement>) {
  return <div className={cn("space-y-1.5", className)} {...props} />;
}

export function FieldError({ children }: { children?: React.ReactNode }) {
  if (!children) return null;
  return <p className="text-[11px] font-medium text-[color:var(--danger-strong)]">{children}</p>;
}
