import test from 'node:test';
import assert from 'node:assert/strict';
import { createApp } from '../src/app.js';
import { hashPin, verifyPin, memoryStore, afterWrongPin, pinLockSecondsLeft, isOverdue } from '../src/lib/store.js';

const app = createApp();
const headers = {
  'Content-Type': 'application/json',
  'x-demo-user-id': 'test-user-lumi-1',
};

test('GET /health returns healthy', async () => {
  const res = await app.request('/health');
  assert.equal(res.status, 200);
  const body = (await res.json()) as { status: string };
  assert.equal(body.status, 'healthy');
});

test('POST /api/onboarding & GET /api/profile', async () => {
  const res = await app.request('/api/onboarding', {
    method: 'POST',
    headers,
    body: JSON.stringify({
      display_name: 'Nadia',
      secret_code_word: 'kopi',
      consent_audio_recording: true,
      contacts: [{ name: 'Ibu', phone: '08123456789', is_guardian: true, allow_live_audio: true }],
    }),
  });
  assert.equal(res.status, 200);
  const data = (await res.json()) as { contacts: Array<{ name: string }> };
  assert.equal(data.contacts.length, 1);
  assert.equal(data.contacts[0].name, 'Ibu');
});

test('Mode Tahan-Freeze -> Trigger SOS -> Public Share Link -> PIN Complete', async () => {
  const startRes = await app.request('/api/sessions/start', {
    method: 'POST',
    headers,
    body: JSON.stringify({
      mode: 'tahan_freeze',
      destination_name: 'Kos Ketintang',
      check_in_interval_minutes: 15,
      cancel_pin: '4321',
      lat: -7.311,
      lng: 112.728,
      address: 'Jl. Ketintang, Surabaya',
    }),
  });
  assert.equal(startRes.status, 201);
  const started = (await startRes.json()) as { session: { id: string; share_token: string } };

  // Trigger SOS via dead-man switch
  const sosRes = await app.request(`/api/sessions/${started.session.id}/trigger-sos`, {
    method: 'POST',
    headers,
    body: JSON.stringify({ trigger_source: 'dead_man_switch' }),
  });
  assert.equal(sosRes.status, 200);

  // Public web link works without auth
  const shareRes = await app.request(`/api/share/${started.session.share_token}`);
  assert.equal(shareRes.status, 200);
  const shareData = (await shareRes.json()) as { status: string };
  assert.equal(shareData.status, 'sos_triggered');

  // Upload audio chunk URL
  const evRes = await app.request('/api/evidence/upload-url', {
    method: 'POST',
    headers,
    body: JSON.stringify({
      session_id: started.session.id,
      media_type: 'audio',
      chunk_index: 0,
      duration_sec: 10,
      file_ext: 'm4a',
    }),
  });
  assert.equal(evRes.status, 201);

  // Wrong PIN rejected
  const badCancel = await app.request(`/api/sessions/${started.session.id}/complete`, {
    method: 'POST',
    headers,
    body: JSON.stringify({ pin: '0000' }),
  });
  assert.equal(badCancel.status, 403);

  // Correct PIN succeeds
  const okCancel = await app.request(`/api/sessions/${started.session.id}/complete`, {
    method: 'POST',
    headers,
    body: JSON.stringify({ pin: '4321', is_false_alarm: true }),
  });
  assert.equal(okCancel.status, 200);
});

test('Reports: AI trust score, harassment photo privacy, and perpetrator filter', async () => {
  // Blocked report mentioning perpetrator details
  const blockedRes = await app.request('/api/reports', {
    method: 'POST',
    headers,
    body: JSON.stringify({
      description: 'Pelakunya adalah si Andi berbaju merah',
      lat: -7.2575,
      lng: 112.7521,
      reporter_lat: -7.2575,
      reporter_lng: 112.7521,
    }),
  });
  assert.equal(blockedRes.status, 400);

  // Valid harassment report: photo_storage_path must be stripped to null
  const validRes = await app.request('/api/reports', {
    method: 'POST',
    headers,
    body: JSON.stringify({
      category: 'pelecehan',
      description: 'Terjadi catcalling di dekat halte malam hari.',
      lat: -7.2575,
      lng: 112.7521,
      reporter_lat: -7.2576,
      reporter_lng: 112.7522,
      photo_storage_path: 'test-user-lumi-1/0b5d2c1e-photo.jpg',
    }),
  });
  assert.equal(validRes.status, 201);
  const created = (await validRes.json()) as { report: { photo_storage_path: string | null; ai_trust_score: number } };
  assert.equal(created.report.photo_storage_path, null);
  assert.ok(created.report.ai_trust_score >= 70);
});

test('Gamification: safe habit streak & character customization', async () => {
  const habitRes = await app.request('/api/gamification/habit', {
    method: 'POST',
    headers,
    body: JSON.stringify({ action: 'pulang_aman_selesai' }),
  });
  assert.equal(habitRes.status, 200);
  const habit = (await habitRes.json()) as { streak_count: number; points: number };
  assert.equal(habit.streak_count, 1);
  assert.equal(habit.points, 20);
});

test('Directory hotlines & Wellness crisis detection', async () => {
  const dirRes = await app.request('/api/directory/hotlines');
  assert.equal(dirRes.status, 200);

  const crisisRes = await app.request('/api/wellness/diary-support', {
    method: 'POST',
    headers,
    body: JSON.stringify({ entry_text: 'Aku merasa tidak kuat lagi dan ingin mengakhiri hidup' }),
  });
  assert.equal(crisisRes.status, 200);
  const crisis = (await crisisRes.json()) as { isCrisis: boolean; recommendedContacts: unknown[] };
  assert.equal(crisis.isCrisis, true);
  assert.ok(crisis.recommendedContacts.length > 0);
});

// ---------------------------------------------------------------------------
// Regresi keamanan (QA integrasi FE-BE)
// ---------------------------------------------------------------------------
const otherUser = { 'Content-Type': 'application/json', 'x-demo-user-id': 'attacker-9' };

async function startFreeze(pin = '2468') {
  const res = await app.request('/api/sessions/start', {
    method: 'POST',
    headers,
    body: JSON.stringify({ mode: 'tahan_freeze', cancel_pin: pin, lat: -7.28, lng: 112.79, check_in_interval_minutes: 5 }),
  });
  assert.equal(res.status, 201);
  return (await res.json()) as { session: { id: string; share_token: string; cancel_pin_hash?: string }; share_url: string };
}

test('Share URL tells the web-link page which backend to call', async () => {
  const { share_url } = await startFreeze();
  assert.match(share_url, /[?&]api=http%3A%2F%2Flocalhost/);
});

test('PIN is salted (not plain SHA-256) and locks after 5 wrong tries', async () => {
  const { session } = await startFreeze('1357');
  assert.equal(session.cancel_pin_hash, undefined); // hash tidak bocor ke klien
  const h = hashPin('1357');
  assert.ok(h.startsWith('scrypt:') && verifyPin('1357', h) && !verifyPin('1358', h));
  for (let i = 0; i < 4; i++) {
    const r = await app.request(`/api/sessions/${session.id}/complete`, { method: 'POST', headers, body: JSON.stringify({ pin: `000${i}` }) });
    assert.equal(r.status, 403);
  }
  // Salah ke-5: dikunci sementara 10 menit
  const fifth = await app.request(`/api/sessions/${session.id}/complete`, { method: 'POST', headers, body: JSON.stringify({ pin: '0004' }) });
  assert.equal(fifth.status, 429);
  const fb = (await fifth.json()) as { retry_after_seconds: number; error: string };
  assert.equal(fb.retry_after_seconds, 600);
  assert.match(fb.error, /SOS tetap aktif/);
  // Selama terkunci, PIN benar pun ditolak
  const locked = await app.request(`/api/sessions/${session.id}/complete`, { method: 'POST', headers, body: JSON.stringify({ pin: '1357' }) });
  assert.equal(locked.status, 429);
  // Sesi tetap aktif (tidak dibatalkan oleh kunci)
  assert.equal(memoryStore.sessions.get(session.id)?.status, 'active');
});

test('PIN lock is temporary and escalates (10 -> 30 -> 60 minutes)', async () => {
  const t0 = Date.UTC(2026, 11, 9, 6, 0, 0);
  const minutesOf = (r: ReturnType<typeof afterWrongPin>) => r.lockMinutes;
  assert.equal(afterWrongPin(0, t0).lockedUntil, null);
  assert.equal(minutesOf(afterWrongPin(4, t0)), 10);
  assert.equal(minutesOf(afterWrongPin(9, t0)), 30);
  assert.equal(minutesOf(afterWrongPin(14, t0)), 60);
  assert.equal(minutesOf(afterWrongPin(99, t0)), 60);
  assert.equal(pinLockSecondsLeft(afterWrongPin(4, t0).lockedUntil, t0), 600);
  assert.equal(pinLockSecondsLeft(afterWrongPin(4, t0).lockedUntil, t0 + 601_000), 0);

  // Setelah waktu kunci lewat, PIN benar menyelesaikan sesi
  const { session } = await startFreeze('2580');
  for (let i = 0; i < 5; i++) {
    await app.request(`/api/sessions/${session.id}/complete`, { method: 'POST', headers, body: JSON.stringify({ pin: `111${i}` }) });
  }
  const s = memoryStore.sessions.get(session.id)!;
  assert.ok(pinLockSecondsLeft(s.cancel_pin_locked_until) > 0);
  s.cancel_pin_locked_until = new Date(Date.now() - 1000).toISOString(); // waktu kunci habis
  const ok = await app.request(`/api/sessions/${session.id}/complete`, { method: 'POST', headers, body: JSON.stringify({ pin: '2580' }) });
  assert.equal(ok.status, 200);
});

test('Another user cannot attach evidence or locations to my session', async () => {
  const { session } = await startFreeze();
  const ev = await app.request('/api/evidence/upload-url', {
    method: 'POST',
    headers: otherUser,
    body: JSON.stringify({ session_id: session.id, chunk_index: 0, duration_sec: 10 }),
  });
  assert.equal(ev.status, 404);
  const loc = await app.request(`/api/sessions/${session.id}/location`, {
    method: 'POST',
    headers: otherUser,
    body: JSON.stringify({ lat: 0, lng: 0 }),
  });
  assert.equal(loc.status, 404);
});

test('Share link stops exposing location once the trip is over', async () => {
  const start = await app.request('/api/sessions/start', {
    method: 'POST',
    headers,
    body: JSON.stringify({ mode: 'pulang_aman', lat: -7.28, lng: 112.79, expected_arrival_minutes: 30 }),
  });
  const { session } = (await start.json()) as { session: { id: string; share_token: string } };
  const live = (await (await app.request(`/api/share/${session.share_token}`)).json()) as { last_lat: number | null; id?: string };
  assert.equal(live.last_lat, -7.28);
  assert.equal(live.id, undefined);
  await app.request(`/api/sessions/${session.id}/complete`, { method: 'POST', headers, body: JSON.stringify({}) });
  const ended = (await (await app.request(`/api/share/${session.share_token}`)).json()) as { last_lat: number | null };
  assert.equal(ended.last_lat, null);
});

test('Camera bonus needs an owned photo path; news import needs admin key', async () => {
  const forged = await app.request('/api/reports', {
    method: 'POST',
    headers,
    body: JSON.stringify({
      description: 'Lampu jalan mati di gang sempit.',
      lat: -7.28, lng: 112.79, reporter_lat: -7.28, reporter_lng: 112.79,
      photo_storage_path: 'someone-else/abc.jpg',
    }),
  });
  assert.equal(forged.status, 400);

  const up = await app.request('/api/reports/photo-upload-url', { method: 'POST', headers, body: JSON.stringify({}) });
  assert.equal(up.status, 201);
  const { storage_path } = (await up.json()) as { storage_path: string };
  assert.ok(storage_path.startsWith('test-user-lumi-1/'));

  const news = await app.request('/api/reports/extract-news', {
    method: 'POST',
    headers,
    body: JSON.stringify({ headline: 'Begal di Jalan Raya', snippet: 'Terjadi begal malam hari', source_url: 'https://example.com/x' }),
  });
  assert.equal(news.status, 403);
});

test('Safe-habit points are capped per action per day', async () => {
  const h = { 'Content-Type': 'application/json', 'x-demo-user-id': 'habit-user' };
  const first = (await (await app.request('/api/gamification/habit', { method: 'POST', headers: h, body: JSON.stringify({ action: 'cek_rute' }) })).json()) as { points: number };
  const second = (await (await app.request('/api/gamification/habit', { method: 'POST', headers: h, body: JSON.stringify({ action: 'cek_rute' }) })).json()) as { points: number };
  assert.equal(first.points, 10);
  assert.equal(second.points, 10);
});

test('Production refuses the demo header when Supabase env is missing', async () => {
  const prev = process.env.NODE_ENV;
  process.env.NODE_ENV = 'production';
  try {
    const r = await app.request('/api/profile', { headers: { 'x-demo-user-id': 'anyone' } });
    assert.equal(r.status, 503);
  } finally {
    // Kembalikan persis: assign undefined akan menjadi string "undefined".
    if (prev === undefined) delete process.env.NODE_ENV;
    else process.env.NODE_ENV = prev;
  }
});

test('Character: new shape accepted; locked or duplicate-slot accessories rejected server-side', async () => {
  const h = { 'Content-Type': 'application/json', 'x-demo-user-id': 'avatar-user' };
  const put = (body: unknown) => app.request('/api/gamification/character', { method: 'PUT', headers: h, body: JSON.stringify(body) });
  const ok = await put({ name: 'Awan', shape: 'cloud_buddy', color: '#EEEBFB', accessories: ['bow_ribbon'] });
  assert.equal(ok.status, 200);
  const saved = (await ok.json()) as { character_config: { shape: string; accessories: string[] } };
  assert.equal(saved.character_config.shape, 'cloud_buddy');
  assert.deepEqual(saved.character_config.accessories, ['bow_ribbon']);
  assert.equal((await put({ name: 'A', shape: 'round_lantern', color: '#FFE08A', accessories: ['aura_firefly'] })).status, 400); // streak 0
  assert.equal((await put({ name: 'A', shape: 'round_lantern', color: '#FFE08A', accessories: ['bow_ribbon', 'leaf_sprout'] })).status, 400);
  assert.equal((await put({ name: 'A', shape: 'round_lantern', color: '#FFE08A', accessories: ['crown_admin'] })).status, 400);
});

// ---------------------------------------------------------------------------
// BUG-24: perjalanan dipulihkan setelah app dimatikan + dead-man switch di server
// ---------------------------------------------------------------------------
const tripUser = { 'Content-Type': 'application/json', 'x-demo-user-id': 'trip-user-24' };

test('Active session is restored after the app is killed', async () => {
  const none = await app.request('/api/sessions/active', { headers: tripUser });
  assert.equal(((await none.json()) as { session: unknown }).session, null);

  const start = await app.request('/api/sessions/start', {
    method: 'POST',
    headers: tripUser,
    body: JSON.stringify({ mode: 'tahan_freeze', cancel_pin: '4321', lat: -7.28, lng: 112.79, check_in_interval_minutes: 5 }),
  });
  const { session } = (await start.json()) as { session: { id: string } };
  const res = await app.request('/api/sessions/active', { headers: tripUser });
  const body = (await res.json()) as { session: { id: string; status: string; cancel_pin_hash?: string }; share_url: string };
  assert.equal(body.session.id, session.id);
  assert.equal(body.session.status, 'active');
  assert.equal(body.session.cancel_pin_hash, undefined);
  assert.match(body.share_url, /token=/);

  // Orang lain tidak melihat sesi ini
  const other = await app.request('/api/sessions/active', { headers: otherUser });
  assert.notEqual(((await other.json()) as { session: { id: string } | null }).session?.id, session.id);
});

test('Missed check-in escalates to SOS on the server even if the app is dead', async () => {
  const start = await app.request('/api/sessions/start', {
    method: 'POST',
    headers: tripUser,
    body: JSON.stringify({ mode: 'tahan_freeze', cancel_pin: '4321', lat: -7.28, lng: 112.79, check_in_interval_minutes: 5 }),
  });
  const { session } = (await start.json()) as { session: { id: string; share_token: string } };
  const m = memoryStore.sessions.get(session.id)!;

  // Belum lewat batas: kontak melihat status aktif
  let share = (await (await app.request(`/api/share/${m.share_token}`)).json()) as { status: string };
  assert.equal(share.status, 'active');

  // App mati, check-in lewat 10 menit tanpa jawaban
  m.next_check_in_at = new Date(Date.now() - 10 * 60_000).toISOString();
  share = (await (await app.request(`/api/share/${m.share_token}`)).json()) as { status: string };
  assert.equal(share.status, 'sos_triggered');
  assert.equal(memoryStore.sessions.get(session.id)?.trigger_source, 'dead_man_switch_server');

  const active = (await (await app.request('/api/sessions/active', { headers: tripUser })).json()) as { session: { status: string } };
  assert.equal(active.session.status, 'sos_triggered');
});

test('Pulang Aman: answering safe after ETA extends it, so no false SOS', async () => {
  const start = await app.request('/api/sessions/start', {
    method: 'POST',
    headers: tripUser,
    body: JSON.stringify({ mode: 'pulang_aman', lat: -7.28, lng: 112.79, expected_arrival_minutes: 10 }),
  });
  const { session } = (await start.json()) as { session: { id: string } };
  const m = memoryStore.sessions.get(session.id)!;
  m.expected_arrival_at = new Date(Date.now() - 60_000).toISOString(); // perkiraan tiba baru lewat
  const ci = await app.request(`/api/sessions/${session.id}/checkin`, { method: 'POST', headers: tripUser });
  const body = (await ci.json()) as { expected_arrival_at: string };
  assert.ok(Date.parse(body.expected_arrival_at) > Date.now() + 14 * 60_000);
  assert.equal(isOverdue(m as never, Date.now() + 5 * 60_000), false);
});

test('Old abandoned test sessions are never escalated', () => {
  const now = Date.now();
  const old = { status: 'active', mode: 'tahan_freeze', next_check_in_at: new Date(now - 13 * 3600_000).toISOString(), created_at: new Date(now - 14 * 3600_000).toISOString() };
  assert.equal(isOverdue(old, now), false);
  const recent = { ...old, created_at: new Date(now - 30 * 60_000).toISOString(), next_check_in_at: new Date(now - 4 * 60_000).toISOString() };
  assert.equal(isOverdue(recent, now), true);
  assert.equal(isOverdue({ ...recent, next_check_in_at: new Date(now - 2 * 60_000).toISOString() }, now), false); // masih dalam jeda 3 menit
});
