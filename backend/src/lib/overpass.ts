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
export async function fetchOsmEmergencyPlaces(
  lat: number,
  lng: number,
  radiusMeters = 5000
): Promise<OsmPlace[]> {
  const query = `
    [out:json][timeout:15];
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
    const res = await fetch('https://overpass-api.de/api/interpreter', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: `data=${encodeURIComponent(query)}`,
    });

    if (!res.ok) return [];
    const data = (await res.json()) as {
      elements?: Array<{
        lat?: number;
        lon?: number;
        center?: { lat: number; lon: number };
        tags?: Record<string, string>;
      }>;
    };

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
