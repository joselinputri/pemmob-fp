import { Hono } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import { isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin, requireAuth } from '../lib/supabase.js';
import { calculateRouteSafetyScore, fetchRouteAlternatives, type RouteCandidate } from '../lib/routing.js';
import { memoryStore } from '../lib/store.js';

export const routesSafetyRoutes = new Hono();

const checkRouteSchema = z.object({
  start_lat: z.number().min(-90).max(90),
  start_lng: z.number().min(-180).max(180),
  end_lat: z.number().min(-90).max(90),
  end_lng: z.number().min(-180).max(180),
});

function pointNearPolyline(
  lat: number,
  lng: number,
  coords: Array<[number, number]>,
  thresholdDeg = 0.002 // ~220m
): boolean {
  return coords.some(([cLng, cLat]) => Math.hypot(cLat - lat, cLng - lng) <= thresholdDeg);
}

// POST /api/routes/check - "Cek Rute": compare Tercepat vs Teraman with clear explanation
routesSafetyRoutes.post('/routes/check', requireAuth, zValidator('json', checkRouteSchema), async (c) => {
  const { start_lat, start_lng, end_lat, end_lng } = c.req.valid('json');
  const rawRoutes = await fetchRouteAlternatives(start_lat, start_lng, end_lat, end_lng);

  const scored: RouteCandidate[] = [];

  for (let i = 0; i < rawRoutes.length; i++) {
    const r = rawRoutes[i];
    const geojson = JSON.stringify({ type: 'LineString', coordinates: r.coordinates });

    let hazards: Array<{ category: string; urgency: string; addressText?: string }> = [];

    if (!isSupabaseConfigured()) {
      hazards = Array.from(memoryStore.reports.values())
        .filter((rep) => rep.ai_status !== 'diragukan' && pointNearPolyline(rep.lat, rep.lng, r.coordinates))
        .map((rep) => ({
          category: rep.category,
          urgency: rep.ai_urgency,
          addressText: rep.address_text,
        }));
    } else {
      const supabase = getSupabaseAdmin();
      const { data } = await supabase.rpc('check_route_risk', {
        p_route_geojson: geojson,
        p_buffer_m: 150,
      });
      hazards = ((data as Array<{ category: string; ai_urgency: string; address_text?: string }>) ?? []).map((h) => ({
        category: h.category,
        urgency: h.ai_urgency,
        addressText: h.address_text,
      }));
    }

    const safetyScore = calculateRouteSafetyScore(hazards);
    scored.push({
      id: `route_${i + 1}`,
      label: 'alternatif',
      distanceMeters: r.distanceMeters,
      durationSeconds: r.durationSeconds,
      geometryGeoJson: geojson,
      coordinates: r.coordinates,
      hazardCount: hazards.length,
      hazards,
      safetyScore,
      explanation:
        hazards.length === 0
          ? 'Tidak ada laporan kerawanan aktif di jalur ini.'
          : `Ada ${hazards.length} titik laporan (${[...new Set(hazards.map((h) => h.category))].join(', ')}) di sekitar jalur.`,
    });
  }

  // Mark fastest and safest
  const fastest = [...scored].sort((a, b) => a.durationSeconds - b.durationSeconds)[0];
  const safest = [...scored].sort((a, b) => b.safetyScore - a.safetyScore || a.durationSeconds - b.durationSeconds)[0];

  if (fastest) fastest.label = 'tercepat';
  if (safest && safest.id !== fastest?.id) {
    safest.label = 'teraman';
    const extraMins = Math.max(0, Math.round((safest.durationSeconds - fastest.durationSeconds) / 60));
    const avoided = Math.max(0, fastest.hazardCount - safest.hazardCount);
    if (avoided > 0) {
      safest.explanation = `+${extraMins} menit, menghindari ${avoided} titik rawan.`;
    }
  } else if (safest) {
    safest.label = 'teraman';
  }

  return c.json({
    routes: scored,
    disclaimer: 'Skor rute berdasarkan laporan warga & data terbuka, bukan jaminan keamanan mutlak.',
  });
});
