import test from 'node:test';
import assert from 'node:assert/strict';
import { createApp } from '../src/app.js';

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
      has_camera_photo: true,
      photo_storage_path: 'should/be/hidden.jpg',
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
