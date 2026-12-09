import type { OsmPlace } from '../lib/overpass.js';

/**
 * Cadangan "Terdekat darimu" kalau server Overpass gagal dari Vercel.
 * Isinya data asli OpenStreetMap wilayah Surabaya, dibuat dengan
 * `node scripts/fetch-surabaya-places.mjs` (jalankan dari laptop, lalu commit file ini).
 */
export const SURABAYA_PLACES: OsmPlace[] = [];
export const SURABAYA_PLACES_FETCHED_AT: string | null = null;
