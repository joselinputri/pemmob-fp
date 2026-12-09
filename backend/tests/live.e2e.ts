import { createApp } from '../src/app.js';

const app = createApp();
const url = process.env.SUPABASE_URL;
const anon = process.env.SUPABASE_ANON_KEY;

if (!url || !anon) {
  console.error('SUPABASE_URL / SUPABASE_ANON_KEY belum diisi di .env');
  process.exit(1);
}

async function run() {
  const root = await (await app.request('/')).json();
  console.log('1. ROOT:', JSON.stringify(root));

  const cleanUrl = url.replace(/\/+$/, '');
  const authRes = await fetch(`${cleanUrl}/auth/v1/signup`, {
    method: 'POST',
    headers: { apikey: anon, 'Content-Type': 'application/json' },
    body: '{}',
  });
  const authData = (await authRes.json()) as { access_token?: string; user?: { is_anonymous?: boolean } };
  console.log('2. ANON_AUTH:', authRes.status, Boolean(authData.access_token), authData.user?.is_anonymous);
  if (!authData.access_token) {
    console.error('Auth failed:', cleanUrl, authData);
    process.exit(1);
  }

  const h = { 'Content-Type': 'application/json', Authorization: `Bearer ${authData.access_token}` };

  const onb = await app.request('/api/onboarding', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({
      display_name: 'TestUser',
      secret_code_word: 'kopi',
      consent_audio_recording: true,
      contacts: [{ name: 'Ibu', phone: '08123456789', is_guardian: true, allow_live_audio: true }],
    }),
  });
  console.log('3. ONBOARDING:', onb.status);

  const sess = await app.request('/api/sessions/start', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({
      mode: 'tahan_freeze',
      destination_name: 'Kos',
      cancel_pin: '1234',
      lat: -7.2575,
      lng: 112.7521,
      address: 'Surabaya',
    }),
  });
  const sessJson = (await sess.json()) as { session?: { id: string; share_token: string } };
  console.log('4. SESSION_START:', sess.status, Boolean(sessJson.session?.id));

  const sid = sessJson.session!.id;
  const tok = sessJson.session!.share_token;

  const sos = await app.request(`/api/sessions/${sid}/trigger-sos`, {
    method: 'POST',
    headers: h,
    body: JSON.stringify({ trigger_source: 'dead_man_switch' }),
  });
  console.log('5. TRIGGER_SOS:', sos.status);

  const share = await app.request(`/api/share/${tok}`);
  console.log('6. SHARE_LINK:', share.status);

  const ev = await app.request('/api/evidence/upload-url', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({ session_id: sid, media_type: 'audio', chunk_index: 0, duration_sec: 5, file_ext: 'm4a' }),
  });
  console.log('7. EVIDENCE_URL:', ev.status);

  const comp = await app.request(`/api/sessions/${sid}/complete`, {
    method: 'POST',
    headers: h,
    body: JSON.stringify({ pin: '1234', is_false_alarm: true }),
  });
  console.log('8. COMPLETE_PIN:', comp.status);

  const rep = await app.request('/api/reports', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({
      description: 'Lampu jalan mati dan sangat gelap di Jl. Ahmad Yani malam ini.',
      lat: -7.29,
      lng: 112.73,
      reporter_lat: -7.29,
      reporter_lng: 112.73,
      has_camera_photo: true,
    }),
  });
  const repJson = (await rep.json()) as {
    ai_validation?: { trustScore: number; status: string; suggestedCategory: string };
  };
  console.log(
    '9. REPORT_AI:',
    rep.status,
    repJson.ai_validation?.trustScore,
    repJson.ai_validation?.status,
    repJson.ai_validation?.suggestedCategory
  );

  const near = await app.request('/api/reports/nearby?lat=-7.29&lng=112.73&radius=5000');
  const nearJson = (await near.json()) as { reports?: unknown[] };
  console.log('10. REPORTS_NEARBY:', near.status, (nearJson.reports || []).length);

  const route = await app.request('/api/routes/check', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({ start_lat: -7.2575, start_lng: 112.7521, end_lat: -7.29, end_lng: 112.73 }),
  });
  const routeJson = (await route.json()) as { routes?: unknown[] };
  console.log('11. CHECK_ROUTE:', route.status, (routeJson.routes || []).length);

  const tip = await app.request('/api/tips', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({
      tip_type: 'rute_aman',
      title: 'Jalur Terang',
      content: 'Lewat jalan utama lebih ramai dan terang sampai jam 10 malam.',
      lat: -7.2575,
      lng: 112.7521,
    }),
  });
  console.log('12. CREATE_TIP:', tip.status);

  const hab = await app.request('/api/gamification/habit', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({ action: 'pulang_aman_selesai' }),
  });
  console.log('13. GAMIFICATION:', hab.status);

  const dir = await app.request('/api/directory/nearby?lat=-7.2575&lng=112.7521&radius=3000');
  const dirJson = (await dir.json()) as { places?: unknown[]; source?: string };
  console.log('14. DIRECTORY_NEARBY:', dir.status, (dirJson.places || []).length, dirJson.source);

  const well = await app.request('/api/wellness/diary-support', {
    method: 'POST',
    headers: h,
    body: JSON.stringify({ entry_text: 'Hari ini aku capek banget pulang malam sendirian.' }),
  });
  const wellJson = (await well.json()) as { isCrisis?: boolean; supportiveReply?: string };
  console.log('15. WELLNESS_AI:', well.status, wellJson.isCrisis, Boolean(wellJson.supportiveReply));

  const del = await app.request('/api/account', { method: 'DELETE', headers: h });
  console.log('16. CLEANUP_ACCOUNT:', del.status);
}

run().catch((e) => {
  console.error(e);
  process.exit(1);
});
