"use client";

import * as React from "react";
import { Slot } from "@radix-ui/react-slot";
import { cva, type VariantProps } from "class-variance-authority";
import { Loader2 } from "lucide-react";
import { cn } from "@/lib/utils";

const buttonVariants = cva(
  "inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-xl text-sm font-semibold transition-all duration-200 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[color:var(--ring)] focus-visible:ring-offset-2 disabled:pointer-events-none disabled:opacity-50 active:scale-[0.98]",
  {
    variants: {
      variant: {
        default:
          "bg-gradient-to-r from-[var(--primary)] to-[var(--cyan)] text-white shadow-[0_10px_24px_-10px_rgba(29,111,242,0.8)] hover:brightness-110",
        secondary:
          "border border-white/70 bg-white/75 text-[color:var(--text)] shadow-sm backdrop-blur hover:bg-white",
        outline:
          "border border-[color:var(--border-strong)] bg-transparent text-[color:var(--text-soft)] hover:border-[color:var(--primary-border-strong)] hover:bg-[var(--primary-soft)]",
        ghost: "text-[color:var(--text-soft)] hover:bg-[var(--primary-soft)] hover:text-[color:var(--primary-strong)]",
        danger:
          "bg-gradient-to-r from-[var(--danger)] to-[var(--danger)] text-white shadow-[0_10px_24px_-12px_rgba(229,72,77,0.9)] hover:brightness-110",
        success:
          "bg-gradient-to-r from-[var(--success)] to-[var(--success-bright)] text-white shadow-[0_10px_24px_-12px_rgba(15,159,110,0.8)] hover:brightness-110",
      },
      size: {
        default: "h-10 px-4",
        sm: "h-8 rounded-lg px-3 text-xs",
        lg: "h-11 px-5",
        icon: "h-9 w-9 p-0",
      },
    },
    defaultVariants: { variant: "default", size: "default" },
  },
);

export interface ButtonProps
  extends React.ButtonHTMLAttributes<HTMLButtonElement>,
    VariantProps<typeof buttonVariants> {
  asChild?: boolean;
  loading?: boolean;
}

const Button = React.forwardRef<HTMLButtonElement, ButtonProps>(
  ({ className, variant, size, asChild = false, loading, children, disabled, ...props }, ref) => {
    if (asChild) {
      return (
        <Slot className={cn(buttonVariants({ variant, size, className }))} ref={ref} {...props}>
          {children}
        </Slot>
      );
    }
    return (
      <button
        className={cn(buttonVariants({ variant, size, className }))}
        ref={ref}
        disabled={disabled || loading}
        {...props}
      >
        {loading ? <Loader2 className="h-4 w-4 animate-spin" /> : null}
        {children}
      </button>
    );
  },
);
Button.displayName = "Button";

export { Button, buttonVariants };
