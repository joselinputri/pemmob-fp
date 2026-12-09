// Ambil polisi, damkar, dan RS di wilayah Surabaya dari OpenStreetMap (Overpass),
// lalu tulis ke src/data/surabayaPlaces.ts sebagai cadangan "Terdekat darimu".
// Jalankan dari folder backend:  node scripts/fetch-surabaya-places.mjs
import { writeFileSync } from 'node:fs';

const BBOX = '-7.37,112.59,-7.18,112.85'; // selatan, barat, utara, timur (Kota Surabaya)
const QUERY = `
[out:json][timeout:90];
(
  node["amenity"~"^(police|fire_station|hospital)$"](${BBOX});
  way["amenity"~"^(police|fire_station|hospital)$"](${BBOX});
);
out center tags;
`;
const MIRRORS = [
  'https://overpass-api.de/api/interpreter',
  'https://overpass.kumi.systems/api/interpreter',
  'https://overpass.private.coffee/api/interpreter',
];

async function query() {
  for (let round = 1; round <= 3; round++) {
    for (const url of MIRRORS) {
      try {
        process.stdout.write(`Mencoba ${url} ... `);
        const res = await fetch(url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/x-www-form-urlencoded',
            Accept: 'application/json',
            'User-Agent': 'LumiApp/0.1 (ITS student project; emergency directory snapshot)',
          },
          body: 'data=' + encodeURIComponent(QUERY),
          signal: AbortSignal.timeout(100_000),
        });
        const text = await res.text();
        if (!res.ok || !text.trimStart().startsWith('{')) {
          console.log(`gagal (HTTP ${res.status})`);
          continue;
        }
        console.log('berhasil');
        return JSON.parse(text);
      } catch (e) {
        console.log(`gagal (${e.message})`);
      }
    }
    console.log(`Semua server gagal, coba lagi (${round}/3) dalam 10 detik...`);
    await new Promise((r) => setTimeout(r, 10_000));
  }
  throw new Error('Overpass tidak bisa dihubungi. Coba lagi nanti atau pakai jaringan lain.');
}

const data = await query();
const seen = new Set();
const places = [];
for (const el of data.elements ?? []) {
  const lat = el.lat ?? el.center?.lat;
  const lng = el.lon ?? el.center?.lon;
  const t = el.tags ?? {};
  if (!lat || !lng || !t.name) continue; // tanpa nama tidak berguna untuk pengguna
  const category = t.amenity === 'police' ? 'polsek' : t.amenity === 'fire_station' ? 'damkar' : 'rs_igd';
  const key = `${category}|${t.name.toLowerCase()}`;
  if (seen.has(key)) continue;
  seen.add(key);
  const p = { name: t.name, category, lat: +lat.toFixed(6), lng: +lng.toFixed(6) };
  const address = t['addr:full'] || [t['addr:street'], t['addr:housenumber']].filter(Boolean).join(' ');
  if (address) p.address = address;
  const phone = t.phone || t['contact:phone'];
  if (phone) p.phone = phone;
  places.push(p);
}
places.sort((a, b) => a.category.localeCompare(b.category) || a.name.localeCompare(b.name));

const file = `import type { OsmPlace } from '../lib/overpass.js';

/**
 * Cadangan "Terdekat darimu" kalau server Overpass gagal dari Vercel.
 * Data © kontributor OpenStreetMap (ODbL), wilayah Surabaya.
 * Dibuat otomatis oleh scripts/fetch-surabaya-places.mjs. Jangan diedit manual.
 */
export const SURABAYA_PLACES: OsmPlace[] = ${JSON.stringify(places, null, 2)};
export const SURABAYA_PLACES_FETCHED_AT: string | null = ${JSON.stringify(new Date().toISOString())};
`;
writeFileSync(new URL('../src/data/surabayaPlaces.ts', import.meta.url), file);
const count = (c) => places.filter((p) => p.category === c).length;
console.log(`Selesai: ${places.length} tempat (polisi ${count('polsek')}, damkar ${count('damkar')}, RS ${count('rs_igd')}) -> src/data/surabayaPlaces.ts`);
