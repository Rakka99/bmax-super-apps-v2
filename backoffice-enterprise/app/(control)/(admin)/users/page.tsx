"use client";

import * as React from "react";
import type { ColumnDef } from "@tanstack/react-table";
import { Download, Eye, KeyRound, Plus, ShieldCheck, UserRoundCog, Users } from "lucide-react";
import { PageHeader, SectionCard } from "@/components/page-header";
import { StatCard } from "@/components/stat-card";
import { DataTable } from "@/components/data-table";
import { Button } from "@/components/ui/button";
import { Badge, StatusBadge } from "@/components/ui/badge";
import { Field, Input, Label, Select } from "@/components/ui/input";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DemoButton } from "@/components/demo-button";
import { useToast } from "@/components/ui/toast";
import { users as seedUsers } from "@/lib/demo-data";
import { formatDateTime } from "@/lib/format";
import type { Role, UserRow } from "@/lib/types";

export default function UsersPage() {
  const toast = useToast();
  const [users, setUsers] = React.useState(seedUsers);
  const [selected, setSelected] = React.useState<UserRow | null>(null);
  const [addOpen, setAddOpen] = React.useState(false);
  const [form, setForm] = React.useState({ name: "", email: "", role: "BILLER" as Role, ulp: "ULP Bandung" });

  const columns: ColumnDef<UserRow, any>[] = [
    {
      accessorKey: "name",
      header: "Pengguna",
      cell: ({ row }) => (
        <div className="flex items-center gap-2">
          <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-[var(--primary-soft)] text-[9px] font-bold text-[color:var(--primary-strong)]">{row.original.name.slice(0, 1)}</span>
          <div><p className="text-[11px] font-semibold text-[color:var(--text-soft)]">{row.original.name}</p><p className="text-[9px] text-[color:var(--muted-2)]">{row.original.email}</p></div>
        </div>
      ),
    },
    { accessorKey: "role", header: "Role", cell: ({ row }) => <Badge tone={row.original.role === "ADMIN" ? "info" : row.original.role === "SUPERVISOR" ? "success" : "violet"}>{row.original.role}</Badge> },
    { accessorKey: "ulp", header: "ULP" },
    { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge status={row.original.status} /> },
    { accessorKey: "lastLogin", header: "Login terakhir", cell: ({ row }) => <span className="text-[10px]">{formatDateTime(row.original.lastLogin)}</span> },
    { id: "actions", header: "", cell: ({ row }) => <Button variant="ghost" size="sm" onClick={() => setSelected(row.original)}><Eye className="h-3.5 w-3.5" /> Detail</Button> },
  ];

  function addUser() {
    if (form.name.trim().length < 3 || !form.email.includes("@")) {
      toast({ title: "Data belum valid", description: "Nama minimal 3 karakter dan email harus valid.", tone: "warning" });
      return;
    }
    const next: UserRow = {
      id: `user-new-${users.length}`,
      name: form.name,
      email: form.email,
      role: form.role,
      ulp: form.ulp,
      status: "AKTIF",
      lastLogin: new Date().toISOString(),
    };
    setUsers((current) => [next, ...current]);
    setAddOpen(false);
    setForm({ name: "", email: "", role: "BILLER", ulp: "ULP Bandung" });
    toast({ title: "Pengguna demo ditambahkan", description: `${next.name} (${next.role}) masuk ke daftar demo. Tidak ada akun produksi dibuat.`, tone: "success" });
  }

  return (
    <div>
      <PageHeader
        eyebrow="ADMINISTRATION · USERS"
        title="User Management"
        description="Kelola akun demo, role, ULP, dan status akses. Penambahan pengguna pada prototype tidak membuat akun Supabase."
        icon={<UserRoundCog className="h-5 w-5" />}
        actions={
          <>
            <DemoButton variant="secondary" size="sm" message="Export user demo disiapkan sebagai CSV simulasi." title="Export users"><Download className="h-3.5 w-3.5" /> Export</DemoButton>
            <Button size="sm" onClick={() => setAddOpen(true)}><Plus className="h-3.5 w-3.5" /> Tambah user</Button>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total User" value={users.length} icon={<Users className="h-4 w-4" />} note="Akun demo" />
        <StatCard label="Admin" value={users.filter((user) => user.role === "ADMIN").length} icon={<ShieldCheck className="h-4 w-4" />} note="Akses penuh" tone="blue" />
        <StatCard label="Supervisor" value={users.filter((user) => user.role === "SUPERVISOR").length} icon={<UserRoundCog className="h-4 w-4" />} note="Scope ULP" tone="green" />
        <StatCard label="Biller" value={users.filter((user) => user.role === "BILLER").length} icon={<KeyRound className="h-4 w-4" />} note="Workspace lapangan" tone="violet" />
      </div>

      <SectionCard className="mt-4" title="Daftar Pengguna" description="Role dan status akses" noPadding contentClassName="p-4">
        <DataTable data={users} columns={columns} searchPlaceholder="Cari nama, email, ULP..." pageSize={8} />
      </SectionCard>

      <div className="mt-4 grid gap-3 sm:grid-cols-2">
        <SectionCard title="Role Distribution" description="Snapshot akun">
          <div className="space-y-2">
            {(["ADMIN", "SUPERVISOR", "BILLER"] as const).map((role) => {
              const count = users.filter((user) => user.role === role).length;
              return (
                <div key={role} className="flex items-center justify-between rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2">
                  <span className="text-[10px] font-semibold text-[color:var(--text-soft)]">{role}</span>
                  <Badge tone={role === "ADMIN" ? "info" : role === "SUPERVISOR" ? "success" : "violet"}>{count} user</Badge>
                </div>
              );
            })}
          </div>
        </SectionCard>
        <SectionCard title="Guardrail Akun" description="Keamanan demo">
          <ul className="space-y-1.5 text-[10px] leading-4 text-[color:var(--muted)]">
            <li>• Tidak ada password yang disimpan di frontend.</li>
            <li>• Session demo menggunakan HttpOnly cookie bertanda tangan.</li>
            <li>• Role diperiksa ulang di server layout.</li>
            <li>• Akun baru hanya ada di state browser demo.</li>
          </ul>
        </SectionCard>
      </div>

      <Dialog open={Boolean(selected)} onOpenChange={(open) => { if (!open) setSelected(null); }}>
        <DialogContent>
          <DialogHeader>
            <Badge tone="info" className="w-fit"><UserRoundCog className="h-3 w-3" /> Detail pengguna</Badge>
            <DialogTitle>{selected?.name}</DialogTitle>
            <DialogDescription>{selected?.email}</DialogDescription>
          </DialogHeader>
          <div className="grid grid-cols-2 gap-2.5 px-5 py-4">
            {[["Role", selected?.role], ["ULP", selected?.ulp], ["Status", selected?.status], ["Login terakhir", selected ? formatDateTime(selected.lastLogin) : "—"]].map(([label, value]) => (
              <div key={String(label)} className="rounded-lg border border-[color:var(--border)] bg-white/60 px-3 py-2"><p className="text-[9px] text-[color:var(--muted-2)]">{label}</p><p className="mt-0.5 text-[11px] font-semibold text-[color:var(--text-soft)]">{value}</p></div>
            ))}
          </div>
        </DialogContent>
      </Dialog>

      <Dialog open={addOpen} onOpenChange={setAddOpen}>
        <DialogContent>
          <DialogHeader>
            <Badge tone="warning" className="w-fit">SIMULASI</Badge>
            <DialogTitle>Tambah user demo</DialogTitle>
            <DialogDescription>Data hanya masuk ke state demo. Tidak ada akun Supabase yang dibuat.</DialogDescription>
          </DialogHeader>
          <div className="space-y-3 px-5 py-4">
            <Field><Label>Nama</Label><Input value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value })} placeholder="Nama lengkap" /></Field>
            <Field><Label>Email</Label><Input value={form.email} onChange={(event) => setForm({ ...form, email: event.target.value })} placeholder="nama@bmax.id" /></Field>
            <div className="grid grid-cols-2 gap-3">
              <Field><Label>Role</Label><Select value={form.role} onChange={(event) => setForm({ ...form, role: event.target.value as Role })}><option value="ADMIN">Admin</option><option value="SUPERVISOR">Supervisor</option><option value="BILLER">Biller</option></Select></Field>
              <Field><Label>ULP</Label><Select value={form.ulp} onChange={(event) => setForm({ ...form, ulp: event.target.value })}>{["ULP Bandung", "ULP Cimahi", "ULP Soreang", "ULP Padalarang", "ULP Lembang", "ULP Banjaran"].map((item) => <option key={item}>{item}</option>)}</Select></Field>
            </div>
            <div className="flex justify-end gap-2 border-t border-[color:var(--border)] pt-3">
              <Button variant="ghost" onClick={() => setAddOpen(false)}>Batal</Button>
              <Button onClick={addUser}><Plus className="h-4 w-4" /> Simpan user demo</Button>
            </div>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
