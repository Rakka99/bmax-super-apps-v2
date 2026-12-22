import type { ReactNode } from "react";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { cn } from "@/lib/utils";

export function PageHeader({
  eyebrow,
  title,
  description,
  actions,
  icon,
}: {
  eyebrow?: string;
  title: string;
  description?: string;
  actions?: ReactNode;
  icon?: ReactNode;
}) {
  return (
    <div className="mb-5 flex flex-col gap-4 xl:flex-row xl:items-start xl:justify-between">
      <div className="flex min-w-0 items-start gap-3">
        {icon ? (
          <div className="mt-0.5 flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl border border-white/80 bg-gradient-to-br from-[var(--primary-soft)] to-white text-[color:var(--primary)] shadow-sm">
            {icon}
          </div>
        ) : null}
        <div className="min-w-0">
          {eyebrow ? <p className="text-[9px] font-bold uppercase tracking-[0.18em] text-[color:var(--muted-2)]">{eyebrow}</p> : null}
          <h1 className="mt-0.5 text-xl font-semibold tracking-[-0.03em] text-[color:var(--text)] sm:text-[22px]">{title}</h1>
          {description ? <p className="mt-1 max-w-2xl text-xs leading-5 text-[color:var(--muted)]">{description}</p> : null}
        </div>
      </div>
      {actions ? <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div> : null}
    </div>
  );
}

export function SectionCard({
  id,
  title,
  description,
  action,
  children,
  className,
  contentClassName,
  noPadding,
}: {
  id?: string;
  title?: string;
  description?: string;
  action?: ReactNode;
  children: ReactNode;
  className?: string;
  contentClassName?: string;
  noPadding?: boolean;
}) {
  return (
    <Card id={id} className={cn("overflow-hidden rounded-2xl transition duration-300 hover:-translate-y-0.5 hover:shadow-[0_24px_50px_-30px_var(--shadow-color)]", className)}>
      {title || action ? (
        <CardHeader className="pb-3">
          <div className="min-w-0">
            {title ? <CardTitle>{title}</CardTitle> : null}
            {description ? <CardDescription className="mt-1">{description}</CardDescription> : null}
          </div>
          {action ? <div className="shrink-0">{action}</div> : null}
        </CardHeader>
      ) : null}
      <CardContent className={cn(noPadding ? "p-0" : "pt-3", contentClassName)}>{children}</CardContent>
    </Card>
  );
}
