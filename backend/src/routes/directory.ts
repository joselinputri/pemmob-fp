import { Hono } from 'hono';
import { isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin } from '../lib/supabase.js';
import { fetchOsmEmergencyPlaces, nearestFromSnapshot, OFFICIAL_HOTLINES } from '../lib/overpass.js';

export const directoryRoutes = new Hono();

// GET /api/directory/hotlines - Verified 112, SAPA 129, Healing119, Komnas Perempuan (referral), RSJ Menur
directoryRoutes.get('/directory/hotlines', (c) => {
  return c.json({
    hotlines: OFFICIAL_HOTLINES,
    disclaimer:
      'Lumi bukan pengganti 112. Komnas Perempuan berperan sebagai unit rujukan (UPR), bukan penolong darurat langsung.',
  });
});

// GET /api/directory/nearby - Nearby polsek, damkar, RS/IGD (cached in Supabase, fallback to Overpass API)
directoryRoutes.get('/directory/nearby', async (c) => {
  const lat = Number(c.req.query('lat') ?? '-7.2575');
  const lng = Number(c.req.query('lng') ?? '112.7521');
  const r = Number(c.req.query('radius') ?? '5000');
  const radius = Number.isFinite(r) ? Math.max(500, Math.min(10_000, r)) : 5000;
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) return c.json({ error: 'lat/lng tidak valid' }, 400);
  const category = c.req.query('category') || null;

  if (isSupabaseConfigured()) {
    const supabase = getSupabaseAdmin();
    const { data } = await supabase.rpc('get_directory_nearby', {
      p_lat: lat,
      p_lng: lng,
      p_radius_m: radius,
      p_category: category,
    });
    if (data && (data as unknown[]).length > 0) {
      return c.json({ places: data, source: 'supabase_cache' });
    }
  }

  const osmPlaces = await fetchOsmEmergencyPlaces(lat, lng, radius);
  if (osmPlaces.length === 0) {
    // Overpass publik sering menolak server cloud: pakai salinan data OSM Surabaya.
    const snap = nearestFromSnapshot(lat, lng, radius);
    const snapFiltered = category ? snap.filter((p) => p.category === category) : snap;
    return c.json({ places: snapFiltered, source: 'osm_snapshot' });
  }
  const filtered = category ? osmPlaces.filter((p) => p.category === category) : osmPlaces;

  // Cache into Supabase asynchronously if configured
  if (isSupabaseConfigured() && osmPlaces.length > 0) {
    const supabase = getSupabaseAdmin();
    void supabase.from('emergency_directory').insert(
      osmPlaces.map((p) => ({
        name: p.name,
        category: p.category,
        phone: p.phone,
        address: p.address,
        lat: p.lat,
        lng: p.lng,
        source: 'osm',
      }))
    );
  }

  return c.json({ places: filtered, source: 'overpass_live' });
});
