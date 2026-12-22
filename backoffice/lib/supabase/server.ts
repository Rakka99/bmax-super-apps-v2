import { createServerClient } from "@supabase/ssr";
import { cookies } from "next/headers";
import { cache } from "react";
import { getSupabaseConfig } from "./config";

/**
 * Supabase client for Server Components, Server Actions and Route Handlers.
 *
 * The cookie store is writable in Server Actions and Route Handlers. In a
 * Server Component it is read-only, so the proxy is responsible for refreshing
 * the session cookies before the page is rendered.
 */
export const createSupabaseServerClient = cache(async () => {
  const { url, anonKey } = getSupabaseConfig();
  const cookieStore = await cookies();

  return createServerClient(url, anonKey, {
    cookies: {
      getAll() {
        return cookieStore.getAll();
      },
      setAll(cookiesToSet) {
        try {
          cookiesToSet.forEach(({ name, value, options }) => {
            cookieStore.set(name, value, options);
          });
        } catch {
          // Called from a Server Component. Session refresh is handled by proxy.ts.
        }
      },
    },
  });
});
