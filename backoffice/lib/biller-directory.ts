export type BillerDirectoryEntry = {
  id: string;
  name: string;
  username: string;
  active: boolean;
};

export type BillerDirectory = {
  entries: BillerDirectoryEntry[];
  names: Map<string, string>;
};

type ProfileRow = {
  biller_id?: unknown;
  username?: unknown;
  full_name?: unknown;
  active?: unknown;
};

function text(value: unknown) {
  return typeof value === "string" ? value.trim() : "";
}

function lookupKey(value: string) {
  return value.trim().toLowerCase();
}

/**
 * Backoffice menampilkan nama orang, bukan username biller. Profil adalah
 * sumber yang tersedia untuk ADMIN dan SUPERVISOR; biller_master sengaja tidak
 * dibaca langsung karena RLS-nya ADMIN-only (phase 90).
 */
export function buildBillerDirectory(raw: unknown): BillerDirectory {
  const entries: BillerDirectoryEntry[] = [];
  const seen = new Set<string>();
  const names = new Map<string, string>();

  if (!Array.isArray(raw)) {
    return { entries, names };
  }

  for (const value of raw) {
    if (!value || typeof value !== "object") {
      continue;
    }

    const row = value as ProfileRow;
    const billerId = text(row.biller_id);
    const username = text(row.username);
    const id = billerId || username;

    if (!id || seen.has(lookupKey(id))) {
      continue;
    }

    seen.add(lookupKey(id));

    const name = text(row.full_name) || username || id;
    const entry: BillerDirectoryEntry = {
      id,
      name,
      username: username || id,
      active: row.active === true,
    };

    entries.push(entry);
    names.set(lookupKey(id), name);
    if (username) {
      names.set(lookupKey(username), name);
    }
  }

  entries.sort((left, right) =>
    left.name.localeCompare(right.name, "id-ID", { sensitivity: "base" }),
  );

  return { entries, names };
}

export function displayBillerName(directory: BillerDirectory, billerId: string | null | undefined) {
  const key = lookupKey(billerId ?? "");
  if (!key) {
    return "—";
  }

  const fallback = (billerId ?? "").trim();
  return directory.names.get(key) ?? (fallback || "—");
}

/** Nama untuk opsi filter; ID tetap dipakai sebagai nilai query agar stabil. */
export function billerFilterLabel(entry: BillerDirectoryEntry) {
  return entry.active ? entry.name : `${entry.name} (nonaktif)`;
}
