// QA kontrak FE<->BE. Setiap langkah mengirim body PERSIS seperti
// app/lib/data/api_client.dart, lalu memeriksa field yang dibaca
// app/lib/data/models.dart dari responsnya. Jalankan: node contract_qa.mjs http://localhost:3999
const BASE = process.argv[2];
const H = { 'Content-Type': 'application/json', 'x-demo-user-id': 'qa-flutter-user' };
const results = [];

async function call(method, path, body) {
  const res = await fetch(BASE + path, { method, headers: H, body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await res.text();
  let json = {};
  try { json = JSON.parse(text); } catch {}
  return { status: res.status, json };
}
function check(name, cond, detail = '') {
  results.push({ name, ok: !!cond, detail });
}
const has = (o, keys) => keys.filter((k) => !(k in (o ?? {})));

// 1. Onboarding (saveOnboarding)
let r = await call('POST', '/api/onboarding', {
  display_name: 'Syifa', secret_code_word: 'kopi susu', consent_audio_recording: true, consent_ai_diary: true,
  contacts: [{ name: 'Ibu', phone: '081234567890', is_guardian: true, allow_live_audio: false }],
});
check('POST /onboarding 200', r.status === 200, JSON.stringify(r.json).slice(0, 120));
check('onboarding.profile fields', has(r.json.profile, ['display_name', 'secret_code_word', 'consent_audio_recording', 'consent_ai_diary', 'disguise_mode', 'points', 'streak_count', 'character_config']).length === 0);
check('onboarding.contacts[0] fields', has(r.json.contacts?.[0], ['name', 'phone', 'is_guardian', 'allow_live_audio']).length === 0);

// 2. getProfile
r = await call('GET', '/api/profile');
check('GET /profile 200 + contacts', r.status === 200 && r.json.contacts?.length === 1);
check('character_config fields', has(r.json.profile?.character_config, ['name', 'shape', 'color', 'evolution_stage']).length === 0);

// 3. Pulang Aman (startSession)
r = await call('POST', '/api/sessions/start', {
  mode: 'pulang_aman', lat: -7.2819, lng: 112.7952, address: 'Jl. Keputih, Sukolilo',
  destination_name: 'Kos Keputih', expected_arrival_minutes: 30, check_in_interval_minutes: 20, trigger_source: 'manual',
});
check('POST /sessions/start 201', r.status === 201, JSON.stringify(r.json).slice(0, 160));
const trip = r.json.session;
check('session fields', has(trip, ['id', 'mode', 'status', 'destination_name', 'expected_arrival_at', 'next_check_in_at', 'check_in_interval_minutes']).length === 0);
check('share_url has token + api', /token=[0-9a-f]{32}&api=/.test(r.json.share_url ?? ''), r.json.share_url);
check('PIN hash not leaked', !('cancel_pin_hash' in (trip ?? {})));

// 4. heartbeat (sendLocation) — Dart sends lat,lng,accuracy
r = await call('POST', `/api/sessions/${trip.id}/location`, { lat: -7.2825, lng: 112.7949, accuracy: 12.5 });
check('POST /location 200', r.status === 200);

// 5. checkIn — Dart sends no body
r = await call('POST', `/api/sessions/${trip.id}/checkin`);
check('POST /checkin -> next_check_in_at', r.status === 200 && !isNaN(Date.parse(r.json.next_check_in_at)));

// 6. finish (completeSession) pulang aman, no pin
r = await call('POST', `/api/sessions/${trip.id}/complete`, { is_false_alarm: false });
check('complete pulang_aman 200', r.status === 200, JSON.stringify(r.json));

// 7. Tahan-Freeze -> dead-man SOS -> evidence -> cancel with PIN (demo scenario)
r = await call('POST', '/api/sessions/start', {
  mode: 'tahan_freeze', lat: -7.2819, lng: 112.7952, address: 'Jl. Keputih', destination_name: 'Kos',
  expected_arrival_minutes: 30, check_in_interval_minutes: 5, cancel_pin: '2468', trigger_source: 'manual',
});
const freeze = r.json.session;
check('start tahan_freeze 201', r.status === 201);
r = await call('POST', `/api/sessions/${freeze.id}/trigger-sos`, { trigger_source: 'dead_man_switch' });
check('trigger-sos -> share_url', r.status === 200 && typeof r.json.share_url === 'string');
const token = new URL(r.json.share_url).searchParams.get('token');
r = await call('POST', '/api/evidence/upload-url', { session_id: freeze.id, media_type: 'audio', chunk_index: 0, duration_sec: 10, file_ext: 'm4a' });
check('evidence upload-url 201 + signed_upload_url', r.status === 201 && typeof r.json.signed_upload_url === 'string');
let share = await fetch(`${BASE}/api/share/${token}`).then((x) => x.json());
check('web link sees SOS + 1 clip', share.status === 'sos_triggered' && share.evidence_chunks_count === 1 && share.last_lat != null);
r = await call('POST', `/api/sessions/${freeze.id}/complete`, { pin: '9999', is_false_alarm: true });
check('wrong PIN -> 403 (Dart shows "PIN salah")', r.status === 403);
r = await call('POST', `/api/sessions/${freeze.id}/complete`, { pin: '2468', is_false_alarm: true });
check('right PIN -> 200', r.status === 200);

// 8. direct SOS without a trip (sos())
r = await call('POST', '/api/sessions/start', { mode: 'sos', lat: -7.28, lng: 112.79, address: 'Jl. X', check_in_interval_minutes: 20, trigger_source: 'shake' });
check('direct SOS session status sos_triggered', r.status === 201 && r.json.session?.status === 'sos_triggered');

// 9. report photo + createReport (no has_camera_photo flag from Dart)
r = await call('POST', '/api/reports/photo-upload-url', { file_ext: 'jpg' });
check('photo-upload-url -> storage_path', r.status === 201 && typeof r.json.storage_path === 'string');
const photoPath = r.json.storage_path;
r = await call('POST', '/api/reports', {
  category: 'jalan_gelap', description: 'Lampu jalan mati sepanjang gang, sepi setelah jam 9 malam.',
  lat: -7.2819, lng: 112.7952, reporter_lat: -7.2819, reporter_lng: 112.7952, address_text: 'Gang Keputih',
  photo_storage_path: photoPath, incident_hour: 21,
});
check('POST /reports 201', r.status === 201, JSON.stringify(r.json).slice(0, 200));
check('ai_validation fields (trustScore,status,reason)', has(r.json.ai_validation, ['trustScore', 'status', 'reason']).length === 0);
check('report fields', has(r.json.report, ['id', 'category', 'description', 'lat', 'lng', 'ai_trust_score', 'ai_status', 'ai_urgency', 'source_type', 'created_at']).length === 0);
const reportId = r.json.report.id;
r = await call('POST', '/api/reports', { description: 'Pelakunya adalah si Budi', lat: -7.28, lng: 112.79, reporter_lat: -7.28, reporter_lng: 112.79, incident_hour: 21 });
check('disallowed content -> 400 with reason (Dart shows reason)', r.status === 400 && typeof r.json.reason === 'string');

// 10. nearby (reportsNearby) — Dart query strings
r = await call('GET', '/api/reports/nearby?lat=-7.2819&lng=112.7952&radius=3000&time=night');
check('nearby night includes report', r.status === 200 && r.json.reports?.some((x) => x.id === reportId));
r = await call('GET', '/api/reports/nearby?lat=-7.2819&lng=112.7952&radius=3000&category=banjir&time=all');
check('nearby category filter', r.status === 200 && r.json.reports.length === 0);

// 11. react + habit
r = await call('POST', `/api/reports/${reportId}/react`, { reaction: 'saya_juga_lihat' });
check('react 200', r.status === 200);
r = await call('POST', '/api/gamification/habit', { action: 'konfirmasi_laporan' });
check('habit fields', r.status === 200 && has(r.json, ['streak_count', 'points', 'evolution_stage']).length === 0);

// 12. route check (offline here -> straight-line fallback)
r = await call('POST', '/api/routes/check', { start_lat: -7.2819, start_lng: 112.7952, end_lat: -7.2905, end_lng: 112.7798 });
check('routes/check 200', r.status === 200, JSON.stringify(r.json).slice(0, 160));
check('route fields', has(r.json.routes?.[0], ['id', 'label', 'distanceMeters', 'durationSeconds', 'coordinates', 'hazardCount', 'hazards', 'safetyScore', 'explanation']).length === 0);
r = await fetch(`${BASE}/api/routes/check`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
check('routes/check without auth -> 401', r.status === 401);

// 13. character, directory, wellness
r = await call('PUT', '/api/gamification/character', { name: 'Nyala', shape: 'round_lantern', color: '#F9B8C4' });
check('character PUT 200', r.status === 200);
r = await call('GET', '/api/directory/hotlines');
check('hotlines fields', r.status === 200 && has(r.json.hotlines?.[0], ['name', 'category', 'phone', 'description']).length === 0);
r = await call('GET', '/api/directory/nearby?lat=-7.2819&lng=112.7952&radius=5000');
check('directory nearby 200 (places list)', r.status === 200 && Array.isArray(r.json.places));
r = await call('POST', '/api/wellness/diary-support', { entry_text: 'Hari ini capek, tapi aku lega sudah cerita.' });
check('diary-support fields', r.status === 200 && has(r.json, ['isCrisis', 'supportiveReply', 'recommendedContacts']).length === 0);
r = await call('POST', '/api/wellness/diary-support', { entry_text: 'aku tidak kuat lagi' });
check('crisis contacts have name/number/note', r.json.isCrisis === true && has(r.json.recommendedContacts?.[0], ['name', 'number', 'note']).length === 0);
r = await call('GET', '/api/wellness/freeze-education');
check('grounding_54321 has 5 steps', r.json.grounding_54321?.length === 5);

// 14. delete account
r = await call('DELETE', '/api/account');
check('DELETE /account 200', r.status === 200);

const failed = results.filter((x) => !x.ok);
for (const x of results) console.log(`${x.ok ? 'PASS' : 'FAIL'}  ${x.name}${x.ok ? '' : '  -> ' + x.detail}`);
console.log(`\n${results.length - failed.length}/${results.length} passed`);
process.exit(failed.length ? 1 : 0);
