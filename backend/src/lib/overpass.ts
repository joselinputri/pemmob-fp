import { SURABAYA_PLACES } from '../data/surabayaPlaces.js';

export interface OfficialHotline {
  name: string;
  category: 'hotline' | 'rsj' | 'satgas' | 'konselor';
  phone: string;
  description: string;
  url?: string;
}

/**
 * Verified Indonesian emergency & victim-support hotlines (Tier 1 & Tier 4).
 * Note from lumi.pdf: Always clarify Lumi is NOT a replacement for 112,
 * and Komnas Perempuan is a referral (rujukan), not emergency dispatch.
 */
export const OFFICIAL_HOTLINES: OfficialHotline[] = [
  {
    name: 'Layanan Darurat Terpadu 112',
    category: 'hotline',
    phone: '112',
    description: 'Nomor darurat nasional terpadu (polisi, damkar, ambulans). Gratis tanpa pulsa.',
  },
  {
    name: 'Kepolisian (Polri)',
    category: 'hotline',
    phone: '110',
    description: 'Panggilan darurat kepolisian.',
  },
  {
    name: 'Pemadam Kebakaran',
    category: 'hotline',
    phone: '113',
    description: 'Darurat kebakaran dan penyelamatan.',
  },
  {
    name: 'Ambulans / Kemenkes',
    category: 'hotline',
    phone: '118',
    description: 'Layanan ambulans darurat medis.',
  },
  {
    name: 'SAPA 129 (KemenPPPA)',
    category: 'hotline',
    phone: '129',
    description: 'Pengaduan kekerasan terhadap perempuan dan anak (WA resmi: 08111-129-129).',
    url: 'https://www.kemenpppa.go.id',
  },
  {
    name: 'Healing119 (Kemenkes)',
    category: 'konselor',
    phone: '119',
    description: 'Layanan konseling psikologis dan kesehatan jiwa Kemenkes (ekstensi 8).',
  },
  {
    name: 'Komnas Perempuan (Unit Pengaduan untuk Rujukan)',
    category: 'hotline',
    phone: '021-3903963',
    description: 'Panduan & rujukan ke lembaga pengada layanan (bukan penolong darurat langsung).',
    url: 'https://komnasperempuan.go.id',
  },
  {
    name: 'UPTD PPA Kota Surabaya',
    category: 'hotline',
    phone: '112',
    description: 'Pendampingan korban kekerasan wilayah Surabaya melalui kanal darurat kota.',
  },
  {
    name: 'RSJ Menur Surabaya',
    category: 'rsj',
    phone: '(031) 5021635',
    description: 'Layanan kesehatan jiwa dan penanganan krisis psikologis di Surabaya.',
  },
];

export interface OsmPlace {
  name: string;
  category: 'polsek' | 'damkar' | 'rs_igd';
  lat: number;
  lng: number;
  address?: string;
  phone?: string;
}

/**
 * Fetches nearby police stations, fire stations, and hospitals from OpenStreetMap Overpass API.
 * Intended to be cached in `emergency_directory` table.
 */
type OverpassResult = {
  elements?: Array<{
    lat?: number;
    lon?: number;
    center?: { lat: number; lon: number };
    tags?: Record<string, string>;
  }>;
};

/**
 * Server Overpass publik sering penuh (429/504) atau menolak permintaan tanpa identitas.
 * Coba beberapa server sekaligus dengan batas waktu, pakai jawaban pertama yang berhasil,
 * dan batalkan sisanya. Total tetap di bawah batas waktu fungsi Vercel.
 */
export const OVERPASS_MIRRORS = [
  'https://overpass-api.de/api/interpreter',
  'https://overpass.kumi.systems/api/interpreter',
  'https://overpass.private.coffee/api/interpreter',
];

export async function queryOverpass(query: string, timeoutMs = 8000): Promise<OverpassResult | null> {
  const controllers = OVERPASS_MIRRORS.map(() => new AbortController());
  const timer = setTimeout(() => controllers.forEach((c) => c.abort()), timeoutMs);
  try {
    return await Promise.any(
      OVERPASS_MIRRORS.map(async (url, i) => {
        const res = await fetch(url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/x-www-form-urlencoded',
            Accept: 'application/json',
            'User-Agent': 'LumiApp/0.1 (ITS student project; emergency directory)',
          },
          body: `data=${encodeURIComponent(query)}`,
          signal: controllers[i].signal,
        });
        if (!res.ok) throw new Error(`${url} -> HTTP ${res.status}`);
        const json = (await res.json()) as OverpassResult;
        controllers.forEach((c, j) => { if (j !== i) c.abort(); });
        return json;
      })
    );
  } catch (e) {
    const errs = e instanceof AggregateError ? e.errors.map((x) => String((x as Error)?.message ?? x)) : [String(e)];
    console.error('[overpass] semua server gagal:', errs.join(' | '));
    return null;
  } finally {
    clearTimeout(timer);
  }
}

export async function fetchOsmEmergencyPlaces(
  lat: number,
  lng: number,
  radiusMeters = 5000
): Promise<OsmPlace[]> {
  const query = `
    [out:json][timeout:8];
    (
      node["amenity"="police"](around:${radiusMeters},${lat},${lng});
      way["amenity"="police"](around:${radiusMeters},${lat},${lng});
      node["amenity"="fire_station"](around:${radiusMeters},${lat},${lng});
      node["amenity"="hospital"](around:${radiusMeters},${lat},${lng});
      way["amenity"="hospital"](around:${radiusMeters},${lat},${lng});
    );
    out center 30;
  `;

  try {
    const data = await queryOverpass(query);
    if (!data) return [];

    const results: OsmPlace[] = [];
    for (const el of data.elements ?? []) {
      const elLat = el.lat ?? el.center?.lat;
      const elLng = el.lon ?? el.center?.lon;
      if (!elLat || !elLng || !el.tags) continue;

      const amenity = el.tags.amenity;
      const category =
        amenity === 'police' ? 'polsek' : amenity === 'fire_station' ? 'damkar' : 'rs_igd';

      results.push({
        name: el.tags.name || `${category.toUpperCase()} Terdekat`,
        category,
        lat: elLat,
        lng: elLng,
        address: el.tags['addr:street'] || el.tags['addr:full'],
        phone: el.tags.phone || el.tags['contact:phone'],
      });
    }
    return results;
  } catch {
    return [];
  }
}

function distanceM(aLat: number, aLng: number, bLat: number, bLng: number): number {
  const R = 6371000;
  const toRad = (d: number) => (d * Math.PI) / 180;
  const dLat = toRad(bLat - aLat);
  const dLng = toRad(bLng - aLng);
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(aLat)) * Math.cos(toRad(bLat)) * Math.sin(dLng / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(h));
}

/** Tempat darurat terdekat dari salinan data OSM Surabaya (dipakai saat Overpass gagal). */
export function nearestFromSnapshot(
  lat: number,
  lng: number,
  radiusMeters = 5000,
  limit = 30,
  places: OsmPlace[] = SURABAYA_PLACES
): OsmPlace[] {
  return places
    .map((p) => ({ p, d: distanceM(lat, lng, p.lat, p.lng) }))
    .filter((x) => x.d <= radiusMeters)
    .sort((a, b) => a.d - b.d)
    .slice(0, limit)
    .map((x) => x.p);
}
