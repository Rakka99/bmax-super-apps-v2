import type { Role, Session } from "./types";

export const DEMO_PERSONAS: Record<Role, Session> = {
  ADMIN: {
    name: "Admin Global",
    email: "admin@bmax.id",
    role: "ADMIN",
    ulp: "Semua ULP",
    initials: "AG",
  },
  SUPERVISOR: {
    name: "Supervisor Bandung",
    email: "supervisor.bandung@bmax.id",
    role: "SUPERVISOR",
    ulp: "ULP Bandung",
    initials: "SB",
  },
  BILLER: {
    name: "Billman Cimahi",
    email: "billman.cimahi@bmax.id",
    role: "BILLER",
    ulp: "ULP Cimahi",
    initials: "BC",
  },
};

export const ROLE_DESCRIPTIONS: Record<Role, string> = {
  ADMIN: "Akses penuh: operasional, database, infrastruktur, dan administrasi.",
  SUPERVISOR: "Fokus wilayah kerja, performa biller, dan laporan operasional.",
  BILLER: "Workspace lapangan Billman: pelanggan, tagihan, mapping, dan invoice.",
};
