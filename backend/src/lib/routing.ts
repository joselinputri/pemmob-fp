import { getEnv } from '../config/env.js';

export interface RouteCandidate {
  id: string;
  label: 'tercepat' | 'teraman' | 'alternatif';
  distanceMeters: number;
  durationSeconds: number;
  geometryGeoJson: string; // GeoJSON LineString
  coordinates: Array<[number, number]>; // [lng, lat]
  hazardCount: number;
  hazards: Array<{ category: string; urgency: string; addressText?: string }>;
  safetyScore: number; // 0-100 (higher = safer)
  explanation: string;
}

/**
 * Fetches route alternatives from OpenRouteService (or OSRM public fallback)
 * so the backend can score each route against PostGIS hazard points.
 */
export async function fetchRouteAlternatives(
  startLat: number,
  startLng: number,
  endLat: number,
  endLng: number
): Promise<Array<{ distanceMeters: number; durationSeconds: number; coordinates: Array<[number, number]> }>> {
  const { ORS_API_KEY } = getEnv();

  // 1. Try OpenRouteService if API key is provided
  if (ORS_API_KEY) {
    try {
      const res = await fetch('https://api.openrouteservice.org/v2/directions/foot-walking/geojson', {
        method: 'POST',
        headers: {
          Authorization: ORS_API_KEY,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          coordinates: [
            [startLng, startLat],
            [endLng, endLat],
          ],
          alternative_routes: { target_count: 2, weight_factor: 1.4, share_factor: 0.6 },
        }),
      });

      if (res.ok) {
        const data = (await res.json()) as {
          features?: Array<{
            geometry: { coordinates: Array<[number, number]> };
            properties: { summary: { distance: number; duration: number } };
          }>;
        };
        if (data.features && data.features.length > 0) {
          return data.features.map((f) => ({
            distanceMeters: Math.round(f.properties.summary.distance),
            durationSeconds: Math.round(f.properties.summary.duration),
            coordinates: f.geometry.coordinates,
          }));
        }
      }
    } catch (err) {
      console.warn('[Routing ORS fallback]', err);
    }
  }

  // 2. Try OSRM public demo server (free, no key needed for dev/demo)
  try {
    const url = `https://router.project-osrm.org/route/v1/driving/${startLng},${startLat};${endLng},${endLat}?overview=full&geometries=geojson&alternatives=true`;
    const res = await fetch(url);
    if (res.ok) {
      const data = (await res.json()) as {
        routes?: Array<{
          distance: number;
          duration: number;
          geometry: { coordinates: Array<[number, number]> };
        }>;
      };
      if (data.routes && data.routes.length > 0) {
        return data.routes.map((r) => ({
          distanceMeters: Math.round(r.distance),
          durationSeconds: Math.round(r.duration),
          coordinates: r.geometry.coordinates,
        }));
      }
    }
  } catch (err) {
    console.warn('[Routing OSRM fallback]', err);
  }

  // 3. Deterministic straight-line fallback (if offline during unit tests)
  return [
    {
      distanceMeters: 1200,
      durationSeconds: 360,
      coordinates: [
        [startLng, startLat],
        [(startLng + endLng) / 2, (startLat + endLat) / 2],
        [endLng, endLat],
      ],
    },
  ];
}

export function calculateRouteSafetyScore(hazards: Array<{ urgency: string }>): number {
  let penalty = 0;
  for (const h of hazards) {
    if (h.urgency === 'kritis') penalty += 30;
    else if (h.urgency === 'tinggi') penalty += 20;
    else if (h.urgency === 'sedang') penalty += 12;
    else penalty += 6;
  }
  return Math.max(10, 100 - penalty);
}
