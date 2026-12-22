"use client";

import * as React from "react";
import type { GeoJSONSource, Map as MapLibreMap, Marker as MapLibreMarker } from "maplibre-gl";
import { MapPin, Navigation } from "lucide-react";
import { cn } from "@/lib/utils";

export type MapPoint = {
  id: string;
  name: string;
  lat: number;
  lng: number;
  status: "ONLINE" | "IDLE" | "OFFLINE";
  subtitle?: string;
};

export function FieldMap({
  markers,
  route,
  height = 420,
  selectedId,
  onSelect,
  className,
}: {
  markers: MapPoint[];
  route?: { lat: number; lng: number }[];
  height?: number;
  selectedId?: string;
  onSelect?: (id: string) => void;
  className?: string;
}) {
  const containerRef = React.useRef<HTMLDivElement>(null);
  const mapRef = React.useRef<MapLibreMap | null>(null);
  const markerRefs = React.useRef<MapLibreMarker[]>([]);
  const lastSelectedRef = React.useRef<string | undefined>(selectedId);
  const [loaded, setLoaded] = React.useState(false);
  const [error, setError] = React.useState(false);

  React.useEffect(() => {
    if (!containerRef.current) return;
    let cancelled = false;
    let map: MapLibreMap | null = null;

    (async () => {
      try {
        const maplibregl = await import("maplibre-gl");
        if (cancelled || !containerRef.current) return;
        maplibregl.setWorkerUrl("/maplibre-gl-worker.mjs");
        map = new maplibregl.Map({
          container: containerRef.current,
          style: "https://tiles.openfreemap.org/styles/liberty",
          center: [107.6191, -6.9175],
          zoom: 11.2,
          attributionControl: false,
        });
        map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "bottom-right");
        map.addControl(new maplibregl.AttributionControl({ compact: true }), "bottom-left");
        map.on("load", () => setLoaded(true));
        map.on("error", () => setError(true));
        mapRef.current = map;
      } catch {
        setError(true);
      }
    })();

    return () => {
      cancelled = true;
      markerRefs.current.forEach((marker) => marker.remove());
      markerRefs.current = [];
      map?.remove();
      mapRef.current = null;
    };
  }, []);

  React.useEffect(() => {
    if (!loaded || !mapRef.current) return;
    const map = mapRef.current;

    (async () => {
      const maplibregl = await import("maplibre-gl");
      markerRefs.current.forEach((marker) => marker.remove());
      markerRefs.current = markers.map((point) => {
        const element = document.createElement("button");
        element.type = "button";
        element.className = `bmax-marker bmax-marker--${point.status.toLowerCase()}`;
        element.title = point.name;
        element.innerHTML = `<span class="bmax-marker__pulse"></span><span class="bmax-marker__dot"></span>`;
        element.addEventListener("click", () => onSelect?.(point.id));

        const popup = new maplibregl.Popup({ offset: 16, closeButton: false }).setHTML(
          `<div style="min-width:170px"><div style="font-size:11px;font-weight:700;color:var(--text)">${point.name}</div><div style="margin-top:2px;font-size:10px;color:var(--muted)">${point.subtitle ?? point.id}</div><div style="margin-top:6px;display:inline-flex;align-items:center;gap:4px;font-size:9px;font-weight:700;text-transform:uppercase;letter-spacing:.08em;color:${point.status === "ONLINE" ? "var(--success-strong)" : point.status === "IDLE" ? "var(--warning-strong)" : "var(--danger-strong)"}"><span style="width:5px;height:5px;border-radius:999px;background:currentColor"></span>${point.status}</div></div>`,
        );

        return new maplibregl.Marker({ element, anchor: "center" })
          .setLngLat([point.lng, point.lat])
          .setPopup(popup)
          .addTo(map);
      });

      if (markers.length > 1) {
        const bounds = new maplibregl.LngLatBounds();
        markers.forEach((point) => bounds.extend([point.lng, point.lat]));
        map.fitBounds(bounds, { padding: 56, maxZoom: 13, duration: 0 });
      }
    })();
  }, [loaded, markers, onSelect]);

  React.useEffect(() => {
    if (!loaded || !mapRef.current || !route || route.length < 2) return;
    const map = mapRef.current;
    const data = {
      type: "Feature" as const,
      properties: {},
      geometry: { type: "LineString" as const, coordinates: route.map((point) => [point.lng, point.lat]) },
    };

    if (map.getSource("gps-route")) {
      (map.getSource("gps-route") as GeoJSONSource).setData(data);
    } else {
      map.addSource("gps-route", { type: "geojson", data });
      map.addLayer({
        id: "gps-route-line",
        type: "line",
        source: "gps-route",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": "var(--primary)", "line-width": 4, "line-opacity": 0.75 },
      });
    }
  }, [loaded, route]);

  React.useEffect(() => {
    if (!loaded || !mapRef.current || !selectedId) return;
    if (lastSelectedRef.current === selectedId) return;
    lastSelectedRef.current = selectedId;
    const point = markers.find((marker) => marker.id === selectedId);
    if (point) mapRef.current.flyTo({ center: [point.lng, point.lat], zoom: 13.4, duration: 900 });
  }, [loaded, markers, selectedId]);

  return (
    <div className={cn("relative overflow-hidden rounded-xl border border-[color:var(--border)] bg-[var(--primary-soft)]", className)} style={{ height }}>
      <div ref={containerRef} className="h-full w-full" />
      {!loaded && !error ? (
        <div className="absolute inset-0 flex flex-col items-center justify-center gap-2 bg-[var(--primary-soft)]">
          <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-white text-[color:var(--primary)] shadow-sm">
            <Navigation className="h-5 w-5 animate-pulse" />
          </div>
          <p className="text-xs font-medium text-[color:var(--muted)]">Memuat peta OpenFreeMap...</p>
        </div>
      ) : null}
      {error ? (
        <div className="absolute inset-0 flex flex-col items-center justify-center gap-2 bg-[linear-gradient(145deg,var(--primary-soft),var(--border))] px-6 text-center">
          <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-white text-[color:var(--danger-strong)] shadow-sm">
            <MapPin className="h-5 w-5" />
          </div>
          <p className="text-xs font-semibold text-[color:var(--text-soft)]">Peta tidak dapat dimuat</p>
          <p className="max-w-xs text-[10px] leading-4 text-[color:var(--muted)]">Tile eksternal tidak tersedia. Data marker tetap aman dan tidak memengaruhi fungsi demo.</p>
        </div>
      ) : null}
      <div className="pointer-events-none absolute left-3 top-3 rounded-lg border border-white/80 bg-white/90 px-2.5 py-1.5 text-[9px] font-semibold text-[color:var(--muted)] shadow-sm backdrop-blur">
        OpenFreeMap · demo
      </div>
      <div className="pointer-events-none absolute bottom-3 left-3 flex items-center gap-2 rounded-lg border border-white/80 bg-white/90 px-2.5 py-1.5 text-[9px] font-semibold text-[color:var(--muted)] shadow-sm backdrop-blur">
        <span className="flex items-center gap-1"><span className="h-1.5 w-1.5 rounded-full bg-[var(--success)]" /> Online</span>
        <span className="flex items-center gap-1"><span className="h-1.5 w-1.5 rounded-full bg-[var(--warning)]" /> Idle</span>
        <span className="flex items-center gap-1"><span className="h-1.5 w-1.5 rounded-full bg-[var(--danger)]" /> Offline</span>
      </div>
    </div>
  );
}
