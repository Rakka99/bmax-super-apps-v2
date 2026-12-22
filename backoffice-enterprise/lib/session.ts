import "server-only";

import { createHmac, timingSafeEqual } from "node:crypto";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";
import { canAccess, roleHome } from "./nav";
import { DEMO_PERSONAS } from "./personas";
import type { Role, Session } from "./types";

const COOKIE_NAME = "bmax_demo_session";
const MAX_AGE = 60 * 60 * 8;

function secret() {
  return process.env.SESSION_SECRET || "bmax-demo-local-secret-change-me";
}

function sign(payload: string) {
  return createHmac("sha256", secret()).update(payload).digest("base64url");
}

export function createSessionToken(session: Session) {
  const payload = Buffer.from(JSON.stringify(session), "utf8").toString("base64url");
  return `${payload}.${sign(payload)}`;
}

export function verifySessionToken(token: string | undefined): Session | null {
  if (!token) return null;
  const [payload, signature] = token.split(".");
  if (!payload || !signature) return null;
  const expected = sign(payload);
  try {
    if (!timingSafeEqual(Buffer.from(signature), Buffer.from(expected))) return null;
    const parsed = JSON.parse(Buffer.from(payload, "base64url").toString("utf8")) as Session;
    if (!parsed.role || !parsed.name) return null;
    return parsed;
  } catch {
    return null;
  }
}

export async function getSession(): Promise<Session | null> {
  const store = await cookies();
  return verifySessionToken(store.get(COOKIE_NAME)?.value);
}

export async function requireSession(): Promise<Session> {
  const session = await getSession();
  if (!session) redirect("/login");
  return session;
}

export async function requireAccess(pathname: string): Promise<Session> {
  const session = await requireSession();
  if (!canAccess(session.role, pathname)) redirect("/forbidden");
  return session;
}

export async function requireRole(roles: Role[]): Promise<Session> {
  const session = await requireSession();
  if (!roles.includes(session.role)) redirect("/forbidden");
  return session;
}

export async function setDemoSession(role: Role) {
  const session = DEMO_PERSONAS[role];
  const store = await cookies();
  store.set(COOKIE_NAME, createSessionToken(session), {
    httpOnly: true,
    sameSite: "lax",
    secure: process.env.NODE_ENV === "production",
    path: "/",
    maxAge: MAX_AGE,
  });
  redirect(roleHome(role));
}

export async function clearSession() {
  const store = await cookies();
  store.delete(COOKIE_NAME);
  redirect("/login");
}
