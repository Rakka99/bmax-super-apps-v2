"use client";

import * as React from "react";
import { AlertTriangle, Play, ShieldCheck } from "lucide-react";
import { Button, type ButtonProps } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { Input, Label } from "@/components/ui/input";
import { Badge } from "@/components/ui/badge";
import { useToast } from "@/components/ui/toast";

export function ConfirmAction({
  label,
  title,
  description,
  confirmLabel = "Jalankan simulasi",
  message,
  variant = "secondary",
  size = "sm",
  tone = "info",
  requireReason = false,
  icon,
}: {
  label: string;
  title: string;
  description: string;
  confirmLabel?: string;
  message: string;
  variant?: ButtonProps["variant"];
  size?: ButtonProps["size"];
  tone?: "info" | "danger" | "warning";
  requireReason?: boolean;
  icon?: React.ReactNode;
}) {
  const [open, setOpen] = React.useState(false);
  const [reason, setReason] = React.useState("");
  const [approved, setApproved] = React.useState(false);
  const toast = useToast();
  const canSubmit = reason.trim().length >= 8 && approved;

  function submit() {
    if (!canSubmit) return;
    setOpen(false);
    toast({ title: "Aksi tersimulasi", description: message, tone: tone === "danger" ? "warning" : "success" });
    setReason("");
    setApproved(false);
  }

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild>
        <Button variant={variant} size={size} className={tone === "danger" ? "text-[color:var(--danger-strong)]" : undefined}>
          {icon ?? (variant === "danger" ? <AlertTriangle className="h-3.5 w-3.5" /> : <Play className="h-3.5 w-3.5" />)}
          {label}
        </Button>
      </DialogTrigger>
      <DialogContent>
        <DialogHeader>
          <div className="flex items-center gap-2">
            <Badge tone="warning">SIMULASI</Badge>
            <Badge tone="neutral">Tidak menyentuh produksi</Badge>
          </div>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription>{description}</DialogDescription>
        </DialogHeader>
        <div className="scroll-thin space-y-4 overflow-y-auto px-5 py-4">
          <div className="rounded-xl border border-[color:var(--border)] bg-[var(--surface-soft)] p-3 text-[11px] leading-5 text-[color:var(--muted)]">
            Aksi ini hanya menampilkan alur konfirmasi, validasi izin, dan audit log. Backend produksi tidak dipanggil.
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="confirm-reason">Alasan tindakan</Label>
            <Input id="confirm-reason" value={reason} onChange={(event) => setReason(event.target.value)} placeholder="Minimal 8 karakter, jelaskan alasan operasional..." />
            <p className="text-[10px] text-[color:var(--muted-2)]">Alasan akan dicatat pada audit trail demo.</p>
          </div>
          <label className="flex cursor-pointer items-start gap-2.5 rounded-xl border border-[color:var(--border)] bg-white/70 p-3">
            <input type="checkbox" checked={approved} onChange={(event) => setApproved(event.target.checked)} className="mt-0.5 h-4 w-4 accent-[var(--primary)]" />
            <span className="text-[11px] leading-5 text-[color:var(--muted)]">
              Saya memahami ini adalah simulasi, bukan tindakan pada VPS, Docker, database, atau worker produksi.
            </span>
          </label>
        </div>
        <DialogFooter>
          <Button type="button" variant="ghost" onClick={() => setOpen(false)}>Batal</Button>
          <Button type="button" variant={tone === "danger" ? "danger" : "default"} onClick={submit} disabled={!canSubmit}>
            <ShieldCheck className="h-4 w-4" /> {confirmLabel}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
