import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fetchOsmEmergencyPlaces, OVERPASS_MIRRORS } from '../src/lib/overpass.js';

test('Overpass: server pertama penuh (429), server cadangan dipakai', async () => {
  const realFetch = globalThis.fetch;
  const seenUA: string[] = [];
  globalThis.fetch = (async (url: string, init: RequestInit) => {
    seenUA.push(String((init.headers as Record<string, string>)['User-Agent'] ?? ''));
    if (url === OVERPASS_MIRRORS[0]) return new Response('busy', { status: 429 });
    if (url === OVERPASS_MIRRORS[1]) {
      return new Response(JSON.stringify({ elements: [
        { lat: -7.28, lon: 112.79, tags: { amenity: 'hospital', name: 'RS Contoh' } },
        { center: { lat: -7.29, lon: 112.8 }, tags: { amenity: 'police', name: 'Polsek Contoh' } },
      ] }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    return new Promise<Response>((_, reject) => init.signal?.addEventListener('abort', () => reject(new Error('aborted'))));
  }) as typeof fetch;
  try {
    const places = await fetchOsmEmergencyPlaces(-7.2819, 112.7949, 5000);
    assert.equal(places.length, 2);
    assert.deepEqual(places.map((p) => p.category).sort(), ['polsek', 'rs_igd']);
    assert.ok(seenUA.every((ua) => ua.startsWith('LumiApp')));
  } finally {
    globalThis.fetch = realFetch;
  }
});

test('Overpass: semua server gagal -> daftar kosong, tidak melempar error', async () => {
  const realFetch = globalThis.fetch;
  globalThis.fetch = (async () => new Response('no', { status: 504 })) as typeof fetch;
  try {
    assert.deepEqual(await fetchOsmEmergencyPlaces(-7.28, 112.79), []);
  } finally {
    globalThis.fetch = realFetch;
  }
});

test('Cadangan snapshot: urut dari yang terdekat dan dibatasi radius', async () => {
  const { nearestFromSnapshot } = await import('../src/lib/overpass.js');
  const snap = [
    { name: 'Jauh', category: 'rs_igd' as const, lat: -7.40, lng: 112.79 },
    { name: 'Dekat', category: 'polsek' as const, lat: -7.2825, lng: 112.795 },
    { name: 'Sedang', category: 'damkar' as const, lat: -7.30, lng: 112.795 },
  ];
  const r = nearestFromSnapshot(-7.2819, 112.7949, 5000, 30, snap);
  assert.deepEqual(r.map((p) => p.name), ['Dekat', 'Sedang']);
});
