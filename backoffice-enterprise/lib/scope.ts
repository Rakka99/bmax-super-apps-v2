import type { Session } from "./types";

export function scopeByUlp<T extends { ulp: string }>(rows: T[], session: Session) {
  if (session.role === "ADMIN") return rows;
  return rows.filter((row) => row.ulp === session.ulp);
}

export function scopeByCustomerName<T extends { customer: string }>(rows: T[], customers: { name: string }[], session: Session) {
  if (session.role === "ADMIN") return rows;
  const allowed = new Set(customers.map((customer) => customer.name));
  return rows.filter((row) => allowed.has(row.customer));
}

export function scopeByCustomerIdpel<T extends { idpel: string }>(rows: T[], customers: { idpel: string }[], session: Session) {
  if (session.role === "ADMIN") return rows;
  const allowed = new Set(customers.map((customer) => customer.idpel));
  return rows.filter((row) => allowed.has(row.idpel));
}
