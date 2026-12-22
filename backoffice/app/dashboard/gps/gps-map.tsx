"use client";

import "leaflet/dist/leaflet.css";
import { useEffect, useRef, useState } from "react";
import type * as Leaflet from "leaflet";
import {
  gpsDisplayName,
  gpsMarkerColor,
  gpsStatusFor,
  isGpsLocationValid,
  type GpsTrailPoint,
  type LiveBillerLocation,
} from "@/lib/live-gps";

function escapeHtml(value: string) {
  return value.replace(/[&<>"']/g, (character) => {
    switch (character) {
      case "&":
        return "&amp;";
      case "<":
        return "&lt;";
      case ">":
        return "&gt;";
      case '"':
        return "&quot;";
      default:
        return "&#39;";
    }
  });
}

export function GpsMap({
  rows,
  trail = [],
  selectedId,
  onSelect,
}: {
  rows: LiveBillerLocation[];
  trail?: GpsTrailPoint[];
  selectedId: string | null;
  onSelect: (profileId: string) => void;
}) {
  const containerRef = useRef<HTMLDivElement>(null);
  const mapRef = useRef<Leaflet.Map | null>(null);
  const trailLayerRef = useRef<Leaflet.LayerGroup | null>(null);
  const markerLayerRef = useRef<Leaflet.LayerGroup | null>(null);
  const leafletRef = useRef<typeof import("leaflet") | null>(null);
  const fittedRef = useRef(false);
  const lastFocusRef = useRef("");
  const lastTrailKeyRef = useRef("");
  const onSelectRef = useRef(onSelect);
  const [ready, setReady] = useState(false);
  const [mapError, setMapError] = useState<string | null>(null);

  onSelectRef.current = onSelect;

  useEffect(() => {
    let disposed = false;

    async function createMap() {
      try {
        const L = await import("leaflet");

        if (disposed || !containerRef.current) {
          return;
        }

        const map = L.map(containerRef.current, {
          zoomControl: true,
          attributionControl: true,
        }).setView([-6.86, 107.92], 10);

        L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
          maxZoom: 19,
          attribution:
            '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
        }).addTo(map);

        // Jejak digambar di bawah marker posisi terakhir.
        const trailLayer = L.layerGroup().addTo(map);
        const markerLayer = L.layerGroup().addTo(map);
        leafletRef.current = L;
        mapRef.current = map;
        trailLayerRef.current = trailLayer;
        markerLayerRef.current = markerLayer;

        window.setTimeout(() => map.invalidateSize(), 50);
        setReady(true);
      } catch {
        setMapError("Peta tidak dapat dimuat. Daftar posisi tetap tersedia.");
      }
    }

    void createMap();

    return () => {
      disposed = true;
      mapRef.current?.remove();
      mapRef.current = null;
      trailLayerRef.current = null;
      markerLayerRef.current = null;
      leafletRef.current = null;
    };
  }, []);

  useEffect(() => {
    const L = leafletRef.current;
    const map = mapRef.current;
    const markerLayer = markerLayerRef.current;

    if (!ready || !L || !map || !markerLayer) {
      return;
    }

    markerLayer.clearLayers();
    const points: Leaflet.LatLngExpression[] = [];
    let selectedPoint: Leaflet.LatLngExpression | null = null;

    for (const row of rows) {
      if (!isGpsLocationValid(row) || row.latitude === null || row.longitude === null) {
        continue;
      }

      const point: Leaflet.LatLngTuple = [row.latitude, row.longitude];
      const selected = row.profile_id === selectedId;
      const status = gpsStatusFor(row.age_seconds);
      const color = gpsMarkerColor(row);

      const marker = L.circleMarker(point, {
        radius: selected ? 10 : 7,
        color: selected ? "#ffffff" : color,
        weight: selected ? 3 : 2,
        fillColor: color,
        fillOpacity: 0.9,
        opacity: 1,
      });

      const displayName = gpsDisplayName(row);
      marker.bindTooltip(
        `<strong>${escapeHtml(displayName)}</strong><span>${escapeHtml(status.label)}</span>`,
        {
          direction: "top",
          offset: [0, selected ? -10 : -6],
          permanent: selected,
          className: selected
            ? "gps-tooltip gps-tooltip-selected"
            : "gps-tooltip",
        },
      );
      marker.on("click", () => onSelectRef.current(row.profile_id));
      marker.addTo(markerLayer);
      if (selected) {
        marker.bringToFront();
      }

      points.push(point);
      if (selected) {
        selectedPoint = point;
      }
    }

    if (!fittedRef.current && points.length > 0) {
      if (points.length === 1) {
        map.setView(points[0], 15);
      } else {
        map.fitBounds(L.latLngBounds(points), {
          padding: [32, 32],
          maxZoom: 15,
        });
      }
      fittedRef.current = true;
    }

    const selectedRow = rows.find((row) => row.profile_id === selectedId);
    if (selectedRow && selectedPoint && selectedRow.latitude !== null) {
      const focusKey = `${selectedRow.profile_id}:${selectedRow.latitude}:${selectedRow.longitude}`;
      if (lastFocusRef.current && lastFocusRef.current !== focusKey) {
        map.panTo(selectedPoint, { animate: true });
      }
      lastFocusRef.current = focusKey;
    }
  }, [ready, rows, selectedId]);

  useEffect(() => {
    const L = leafletRef.current;
    const map = mapRef.current;
    const trailLayer = trailLayerRef.current;

    if (!ready || !L || !map || !trailLayer) {
      return;
    }

    trailLayer.clearLayers();
    const points: Leaflet.LatLngTuple[] = trail
      .filter(
        (point) =>
          typeof point.latitude === "number" &&
          typeof point.longitude === "number" &&
          Number.isFinite(point.latitude) &&
          Number.isFinite(point.longitude) &&
          !(point.latitude === 0 && point.longitude === 0),
      )
      .map((point) => [point.latitude as number, point.longitude as number]);

    if (points.length === 0) {
      lastTrailKeyRef.current = "";
      return;
    }

    if (points.length > 1) {
      L.polyline(points, {
        color: "#5eead4",
        weight: 3,
        opacity: 0.82,
        lineJoin: "round",
      }).addTo(trailLayer);
    }

    L.circleMarker(points[0], {
      radius: 5,
      color: "#04130f",
      weight: 1,
      fillColor: "#34d399",
      fillOpacity: 1,
    })
      .bindTooltip("Awal jejak", { direction: "top", offset: [0, -5] })
      .addTo(trailLayer);

    L.circleMarker(points[points.length - 1], {
      radius: 5,
      color: "#04130f",
      weight: 1,
      fillColor: "#fbbf24",
      fillOpacity: 1,
    })
      .bindTooltip("Titik terbaru", { direction: "top", offset: [0, -5] })
      .addTo(trailLayer);

    const trailKey = [
      points.length,
      trail[0]?.recorded_at ?? "",
      trail[trail.length - 1]?.recorded_at ?? "",
    ].join(":");

    if (lastTrailKeyRef.current !== trailKey) {
      if (points.length === 1) {
        map.setView(points[0], 16);
      } else {
        map.fitBounds(L.latLngBounds(points), {
          padding: [32, 32],
          maxZoom: 16,
        });
      }
      fittedRef.current = true;
      lastTrailKeyRef.current = trailKey;
    }
  }, [ready, trail]);

  return (
    <div className="gps-map-wrap">
      {mapError ? (
        <p className="gps-map-error" role="status">
          {mapError}
        </p>
      ) : null}
      <div
        ref={containerRef}
        className="gps-map"
        role="application"
        aria-label="Peta lokasi terakhir biller"
      />
      <div className="gps-legend" aria-label="Legenda status posisi">
        {trail.length > 0 ? (
          <span>
            <i className="gps-legend-line" /> Jejak posisi
          </span>
        ) : null}
        <span>
          <i className="gps-legend-dot is-live" /> LIVE ≤ 2 mnt
        </span>
        <span>
          <i className="gps-legend-dot is-recent" /> RECENT ≤ 15 mnt
        </span>
        <span>
          <i className="gps-legend-dot is-stale" /> STALE ≤ 1 jam
        </span>
        <span>
          <i className="gps-legend-dot is-offline" /> OFFLINE
        </span>
      </div>
    </div>
  );
}
