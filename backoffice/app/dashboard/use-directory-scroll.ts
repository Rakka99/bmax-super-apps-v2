"use client";

import { useCallback, useEffect, useRef, useState } from "react";

const PAGE_SIZE = 200;

type ApiPayload<T> = {
  rows?: T[];
  total?: number | null;
  hasMore?: boolean;
  error?: string;
};

export function useDirectoryScroll<T>(endpoint: string, query: string) {
  const [rows, setRows] = useState<T[]>([]);
  const [total, setTotal] = useState<number | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const runRef = useRef(0);
  const inFlightRef = useRef(false);
  const nextOffsetRef = useRef(0);
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const sentinelRef = useRef<HTMLDivElement | null>(null);

  const loadPage = useCallback(
    async (offset: number, replace: boolean) => {
      const run = runRef.current + 1;
      runRef.current = run;
      inFlightRef.current = true;
      setLoading(true);
      setError(null);

      try {
        const params = new URLSearchParams(query);
        params.set("offset", String(offset));
        params.set("limit", String(PAGE_SIZE));

        const response = await fetch(`${endpoint}?${params.toString()}`, {
          cache: "no-store",
        });

        if (!response.ok) {
          const body = (await response.json().catch(() => null)) as
            | ApiPayload<T>
            | null;
          throw new Error(body?.error || `HTTP ${response.status}`);
        }

        const payload = (await response.json()) as ApiPayload<T>;

        if (run !== runRef.current) {
          return;
        }

        const nextRows = Array.isArray(payload.rows) ? payload.rows : [];

        setRows((previous) => (replace ? nextRows : [...previous, ...nextRows]));
        if (typeof payload.total === "number") {
          setTotal(payload.total);
        }
        setHasMore(Boolean(payload.hasMore));
        nextOffsetRef.current = offset + nextRows.length;
      } catch (caught) {
        if (run !== runRef.current) {
          return;
        }
        setError(
          caught instanceof Error
            ? caught.message
            : "Data belum dapat dimuat.",
        );
        setHasMore(false);
      } finally {
        if (run === runRef.current) {
          inFlightRef.current = false;
          setLoading(false);
        }
      }
    },
    [endpoint, query],
  );

  useEffect(() => {
    runRef.current += 1;
    inFlightRef.current = false;
    nextOffsetRef.current = 0;
    setRows([]);
    setTotal(null);
    setHasMore(false);
    setError(null);

    void loadPage(0, true);

    return () => {
      runRef.current += 1;
      inFlightRef.current = false;
    };
  }, [loadPage]);

  const reload = useCallback(() => {
    void loadPage(0, true);
  }, [loadPage]);

  const loadMore = useCallback(() => {
    if (loading || !hasMore || inFlightRef.current) {
      return;
    }
    void loadPage(nextOffsetRef.current, false);
  }, [hasMore, loadPage, loading]);

  useEffect(() => {
    if (!hasMore || loading) {
      return;
    }

    const root = scrollRef.current;
    const target = sentinelRef.current;

    if (!root || !target) {
      return;
    }

    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          loadMore();
        }
      },
      { root, rootMargin: "240px 0px" },
    );

    observer.observe(target);
    return () => observer.disconnect();
  }, [hasMore, loading, loadMore]);

  return {
    rows,
    total,
    hasMore,
    loading,
    error,
    reload,
    scrollRef,
    sentinelRef,
  };
}
