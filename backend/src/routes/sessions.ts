import { Hono } from 'hono';
import type { Context } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import crypto from 'node:crypto';
import { getEnv, isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin, requireAuth } from '../lib/supabase.js';
import { sendPushNotification } from '../lib/fcm.js';
import { memoryStore, verifyPin, MAX_PIN_ATTEMPTS, afterWrongPin, pinLockSecondsLeft, pinLockedMessage, isOverdue, RESTORE_WINDOW_MS } from '../lib/store.js';

type EnvVars = { Variables: { userId: string } };
export const sessionRoutes = new Hono<EnvVars>();

const startSessionSchema = z.object({
  mode: z.enum(['pulang_aman', 'tahan_freeze', 'sos']),
  destination_name: z.string().max(120).optional(),
  destination_lat: z.number().min(-90).max(90).optional(),
  destination_lng: z.number().min(-180).max(180).optional(),
  expected_arrival_minutes: z.number().int().min(5).max(360).optional(),
  check_in_interval_minutes: z.number().int().min(5).max(120).default(20),
  cancel_pin: z.string().min(4).max(12).optional(),
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
  address: z.string().max(250).optional(),
  trigger_source: z.string().max(40).optional(),
});

const locationUpdateSchema = z.object({
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
  accuracy: z.number().optional(),
  battery_level: z.number().int().min(0).max(100).optional(),
  address: z.string().max(250).optional(),
});

const cancelSchema = z.object({
  pin: z.string().optional(),
  is_false_alarm: z.boolean().default(false),
});

/**
 * Link pantau untuk kontak. `api` memberi tahu halaman web-link ke backend
 * mana harus bertanya (sebelumnya halaman selalu jatuh ke localhost:3000).
 */
function buildShareUrl(shareToken: string, apiOrigin: string): string {
  const { WEB_LINK_BASE_URL } = getEnv();
  return `${WEB_LINK_BASE_URL.replace(/\/$/, '')}/?token=${shareToken}&api=${encodeURIComponent(apiOrigin)}`;
}

const originOf = (url: string) => new URL(url).origin;

/** Sama dengan app: menjawab aman setelah perkiraan tiba lewat memperpanjang 15 menit. */
const ETA_EXTEND_MS = 15 * 60_000;

/** Hash PIN dan hitungan percobaan tidak pernah dikirim ke klien. */
function publicSession<T extends { cancel_pin_hash?: unknown; cancel_pin_attempts?: unknown; cancel_pin_locked_until?: unknown }>(s: T) {
  const { cancel_pin_hash: _h, cancel_pin_attempts: _a, cancel_pin_locked_until: _l, ...rest } = s;
  return rest;
}

async function notifyContacts(userId: string, title: string, body: string, shareUrl: string) {
  let tokens: string[] = [];
  if (!isSupabaseConfigured()) {
    tokens = (memoryStore.contacts.get(userId) ?? [])
      .map((c) => c.fcm_token ?? '')
      .filter(Boolean);
  } else {
    const supabase = getSupabaseAdmin();
    const { data } = await supabase
      .from('emergency_contacts')
      .select('fcm_token')
      .eq('user_id', userId);
    tokens = (data ?? []).map((c) => c.fcm_token as string).filter(Boolean);
  }
  return sendPushNotification({ tokens, title, body, data: { share_url: shareUrl } });
}


type LiveSession = {
  id: string;
  user_id: string;
  mode: string;
  status: string;
  share_token: string;
  next_check_in_at?: string | null;
  expected_arrival_at?: string | null;
  created_at?: string | null;
  last_lat?: number | null;
  last_lng?: number | null;
  trigger_source?: string | null;
};

/**
 * Kalau check-in sudah lewat tanpa jawaban (misalnya app dimatikan paksa), ubah sesi jadi SOS
 * dan beri tahu kontak. Dipanggil saat app dibuka lagi dan saat kontak membuka link pantau,
 * karena Vercel Hobby tidak menyediakan cron per menit.
 */
async function escalateIfOverdue<T extends LiveSession>(s: T, apiOrigin: string): Promise<T> {
  if (!isOverdue(s)) return s;
  const source = 'dead_man_switch_server';
  if (!isSupabaseConfigured()) {
    const m = memoryStore.sessions.get(s.id);
    if (!m || m.status !== 'active') return s;
    m.status = 'sos_triggered';
    m.trigger_source = source;
  } else {
    const supabase = getSupabaseAdmin();
    // eq('status','active'): kalau dua permintaan datang bersamaan, hanya satu yang mengirim notifikasi.
    const { data } = await supabase
      .from('safety_sessions')
      .update({ status: 'sos_triggered', trigger_source: source })
      .eq('id', s.id)
      .eq('status', 'active')
      .select('id')
      .maybeSingle();
    if (!data) return { ...s, status: 'sos_triggered' };
  }
  await notifyContacts(
    s.user_id,
    'DARURAT: SOS Lumi Aktif',
    `Tidak menjawab check-in. Lokasi terakhir: ${s.last_lat}, ${s.last_lng}`,
    buildShareUrl(s.share_token, apiOrigin)
  ).catch(() => undefined);
  return { ...s, status: 'sos_triggered', trigger_source: source };
}

// GET /api/sessions/active - Perjalanan / SOS yang masih berjalan, untuk dipulihkan saat app dibuka lagi
sessionRoutes.get('/sessions/active', requireAuth, async (c) => {
  const userId = c.get('userId');
  const since = new Date(Date.now() - RESTORE_WINDOW_MS).toISOString();
  let s: LiveSession | null = null;

  if (!isSupabaseConfigured()) {
    s =
      Array.from(memoryStore.sessions.values())
        .filter((x) => x.user_id === userId && (x.status === 'active' || x.status === 'sos_triggered'))
        .map((x) => x as unknown as LiveSession)
        .filter((x) => !x.created_at || x.created_at >= since)
        .sort((a, b) => (b.created_at ?? '').localeCompare(a.created_at ?? ''))[0] ?? null;
  } else {
    const supabase = getSupabaseAdmin();
    const { data } = await supabase
      .from('safety_sessions')
      .select('*')
      .eq('user_id', userId)
      .in('status', ['active', 'sos_triggered'])
      .gte('created_at', since)
      .order('created_at', { ascending: false })
      .limit(1)
      .maybeSingle();
    s = (data as LiveSession | null) ?? null;
  }

  if (!s) return c.json({ session: null });
  const origin = originOf(c.req.url);
  const live = await escalateIfOverdue(s, origin);
  return c.json({ session: publicSession(live as LiveSession & { cancel_pin_hash?: unknown }), share_url: buildShareUrl(live.share_token, origin) });
});

// POST /api/sessions/start - Start Pulang Aman, Mode Tahan-Freeze, or direct SOS
sessionRoutes.post('/sessions/start', requireAuth, zValidator('json', startSessionSchema), async (c) => {
  const userId = c.get('userId');
  const body = c.req.valid('json');
  const now = new Date();
  const nextCheckIn = new Date(now.getTime() + body.check_in_interval_minutes * 60_000).toISOString();
  const expectedArrival = body.expected_arrival_minutes
    ? new Date(now.getTime() + body.expected_arrival_minutes * 60_000).toISOString()
    : undefined;
  const initialStatus = body.mode === 'sos' ? 'sos_triggered' : 'active';
  const shareToken = crypto.randomBytes(16).toString('hex');
  const pinHash = body.cancel_pin ? memoryStore.hashPin(body.cancel_pin) : undefined;

  if (!isSupabaseConfigured()) {
    const session = {
      id: crypto.randomUUID(),
      user_id: userId,
      mode: body.mode,
      status: initialStatus as 'active' | 'sos_triggered',
      share_token: shareToken,
      destination_name: body.destination_name,
      destination_lat: body.destination_lat,
      destination_lng: body.destination_lng,
      expected_arrival_at: expectedArrival,
      check_in_interval_minutes: body.check_in_interval_minutes,
      last_check_in_at: now.toISOString(),
      next_check_in_at: nextCheckIn,
      last_lat: body.lat,
      last_lng: body.lng,
      last_address: body.address,
      last_location_at: now.toISOString(),
      cancel_pin_hash: pinHash,
      trigger_source: body.trigger_source,
      created_at: now.toISOString(),
    };
    memoryStore.sessions.set(session.id, session);
    const shareUrl = buildShareUrl(shareToken, originOf(c.req.url));
    if (initialStatus === 'sos_triggered') {
      await notifyContacts(userId, 'DARURAT: SOS Lumi Aktif', `Butuh bantuan di ${body.address ?? `${body.lat}, ${body.lng}`}`, shareUrl);
    }
    return c.json({ session: publicSession(session), share_url: shareUrl }, 201);
  }

  const supabase = getSupabaseAdmin();
  const { data: session, error } = await supabase
    .from('safety_sessions')
    .insert({
      user_id: userId,
      mode: body.mode,
      status: initialStatus,
      share_token: shareToken,
      destination_name: body.destination_name,
      destination_lat: body.destination_lat,
      destination_lng: body.destination_lng,
      expected_arrival_at: expectedArrival,
      check_in_interval_minutes: body.check_in_interval_minutes,
      last_check_in_at: now.toISOString(),
      next_check_in_at: nextCheckIn,
      last_lat: body.lat,
      last_lng: body.lng,
      last_address: body.address,
      last_location_at: now.toISOString(),
      cancel_pin_hash: pinHash,
      trigger_source: body.trigger_source,
    })
    .select()
    .single();

  if (error) return c.json({ error: error.message }, 500);

  const shareUrl = buildShareUrl(session.share_token as string, originOf(c.req.url));
  if (initialStatus === 'sos_triggered') {
    await notifyContacts(userId, 'DARURAT: SOS Lumi Aktif', `Butuh bantuan di ${body.address ?? `${body.lat}, ${body.lng}`}`, shareUrl);
  }

  return c.json({ session: publicSession(session), share_url: shareUrl }, 201);
});

// POST /api/sessions/:id/location - Live location heartbeat
sessionRoutes.post('/sessions/:id/location', requireAuth, zValidator('json', locationUpdateSchema), async (c) => {
  const userId = c.get('userId');
  const sessionId = c.req.param('id') ?? '';
  const body = c.req.valid('json');
  const now = new Date().toISOString();

  if (!isSupabaseConfigured()) {
    const s = memoryStore.sessions.get(sessionId);
    if (!s || s.user_id !== userId) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
    s.last_lat = body.lat;
    s.last_lng = body.lng;
    s.last_address = body.address ?? s.last_address;
    s.last_location_at = now;
    return c.json({ ok: true, updated_at: now });
  }

  const supabase = getSupabaseAdmin();
  // Cek kepemilikan dulu: tanpa ini user lain bisa menyisipkan titik palsu ke jejak lokasi korban.
  const { data: owned } = await supabase
    .from('safety_sessions')
    .select('id')
    .eq('id', sessionId)
    .eq('user_id', userId)
    .maybeSingle();
  if (!owned) return c.json({ error: 'Sesi tidak ditemukan' }, 404);

  await supabase.from('location_points').insert({
    session_id: sessionId,
    user_id: userId,
    lat: body.lat,
    lng: body.lng,
    accuracy: body.accuracy,
    battery_level: body.battery_level,
  });

  const { error } = await supabase
    .from('safety_sessions')
    .update({
      last_lat: body.lat,
      last_lng: body.lng,
      last_address: body.address,
      last_location_at: now,
    })
    .eq('id', sessionId)
    .eq('user_id', userId);

  if (error) return c.json({ error: error.message }, 500);
  return c.json({ ok: true, updated_at: now });
});

// POST /api/sessions/:id/checkin - User answers "Kamu aman?"
sessionRoutes.post('/sessions/:id/checkin', requireAuth, async (c) => {
  const userId = c.get('userId');
  const sessionId = c.req.param('id') ?? '';
  const now = new Date();

  if (!isSupabaseConfigured()) {
    const s = memoryStore.sessions.get(sessionId);
    if (!s || s.user_id !== userId) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
    s.last_check_in_at = now.toISOString();
    s.next_check_in_at = new Date(now.getTime() + s.check_in_interval_minutes * 60_000).toISOString();
    if (s.mode === 'pulang_aman' && s.expected_arrival_at && Date.parse(s.expected_arrival_at) <= now.getTime()) {
      s.expected_arrival_at = new Date(now.getTime() + ETA_EXTEND_MS).toISOString();
    }
    return c.json({ ok: true, next_check_in_at: s.next_check_in_at, expected_arrival_at: s.expected_arrival_at });
  }

  const supabase = getSupabaseAdmin();
  const { data: existing } = await supabase
    .from('safety_sessions')
    .select('check_in_interval_minutes, mode, expected_arrival_at')
    .eq('id', sessionId)
    .eq('user_id', userId)
    .single();

  if (!existing) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
  const nextCheckIn = new Date(
    now.getTime() + ((existing.check_in_interval_minutes as number) ?? 20) * 60_000
  ).toISOString();
  const patch: Record<string, unknown> = { last_check_in_at: now.toISOString(), next_check_in_at: nextCheckIn };
  // Pulang Aman: "aku aman" setelah perkiraan tiba lewat = perpanjang, sama seperti di app.
  const eta = existing.expected_arrival_at as string | null;
  if (existing.mode === 'pulang_aman' && eta && Date.parse(eta) <= now.getTime()) {
    patch.expected_arrival_at = new Date(now.getTime() + ETA_EXTEND_MS).toISOString();
  }

  await supabase.from('safety_sessions').update(patch).eq('id', sessionId).eq('user_id', userId);

  return c.json({ ok: true, next_check_in_at: nextCheckIn, expected_arrival_at: patch.expected_arrival_at ?? eta });
});

// POST /api/sessions/:id/trigger-sos - Escalate session to SOS (e.g. dead-man switch missed / shake / power button)
sessionRoutes.post('/sessions/:id/trigger-sos', requireAuth, async (c) => {
  const userId = c.get('userId');
  const sessionId = c.req.param('id') ?? '';
  const { trigger_source = 'manual' } = (await c.req.json().catch(() => ({}))) as { trigger_source?: string };

  if (!isSupabaseConfigured()) {
    const s = memoryStore.sessions.get(sessionId);
    if (!s || s.user_id !== userId) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
    s.status = 'sos_triggered';
    s.trigger_source = trigger_source;
    const shareUrl = buildShareUrl(s.share_token, originOf(c.req.url));
    await notifyContacts(userId, 'DARURAT: SOS Lumi Aktif', `Pemicu: ${trigger_source}. Lokasi: ${s.last_lat}, ${s.last_lng}`, shareUrl);
    return c.json({ status: 'sos_triggered', share_url: shareUrl });
  }

  const supabase = getSupabaseAdmin();
  const { data: session, error } = await supabase
    .from('safety_sessions')
    .update({ status: 'sos_triggered', trigger_source })
    .eq('id', sessionId)
    .eq('user_id', userId)
    .select()
    .single();

  if (error || !session) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
  const shareUrl = buildShareUrl(session.share_token as string, originOf(c.req.url));
  await notifyContacts(
    userId,
    'DARURAT: SOS Lumi Aktif',
    `Pemicu: ${trigger_source}. Lokasi: ${session.last_lat}, ${session.last_lng}`,
    shareUrl
  );
  return c.json({ status: 'sos_triggered', share_url: shareUrl });
});

/** 429 + sisa waktu kunci. SOS tidak diubah: tetap aktif selama terkunci. */
function pinLocked(c: Context, secondsLeft: number) {
  c.header('Retry-After', String(secondsLeft));
  return c.json({ error: pinLockedMessage(secondsLeft), locked: true, retry_after_seconds: secondsLeft }, 429);
}

function wrongPin(c: Context, attempts: number) {
  const left = MAX_PIN_ATTEMPTS - (attempts % MAX_PIN_ATTEMPTS);
  return c.json({ error: `PIN salah. Sisa ${left} percobaan sebelum dikunci sementara.`, attempts_left: left }, 403);
}

// POST /api/sessions/:id/complete - "Sudah sampai" / Cancel (requires PIN in tahan_freeze mode)
sessionRoutes.post('/sessions/:id/complete', requireAuth, zValidator('json', cancelSchema), async (c) => {
  const userId = c.get('userId');
  const sessionId = c.req.param('id') ?? '';
  const body = c.req.valid('json');
  const newStatus = body.is_false_alarm ? 'false_alarm' : 'completed';
  const now = new Date().toISOString();

  if (!isSupabaseConfigured()) {
    const s = memoryStore.sessions.get(sessionId);
    if (!s || s.user_id !== userId) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
    if (s.mode === 'tahan_freeze' && s.cancel_pin_hash) {
      const left = pinLockSecondsLeft(s.cancel_pin_locked_until);
      if (left > 0) return pinLocked(c, left);
      if (!body.pin || !verifyPin(body.pin, s.cancel_pin_hash)) {
        const r = afterWrongPin(s.cancel_pin_attempts ?? 0);
        s.cancel_pin_attempts = r.attempts;
        if (r.lockedUntil) {
          s.cancel_pin_locked_until = r.lockedUntil;
          return pinLocked(c, r.lockMinutes * 60);
        }
        return wrongPin(c, r.attempts);
      }
    }
    s.status = newStatus;
    s.ended_at = now;
    if (body.is_false_alarm) {
      await notifyContacts(userId, 'Info Lumi: Tadi Salah Pencet', 'Pengguna mengonfirmasi kondisi aman.', buildShareUrl(s.share_token, originOf(c.req.url)));
    }
    return c.json({ status: newStatus, ended_at: now });
  }

  const supabase = getSupabaseAdmin();
  const { data: existing } = await supabase
    .from('safety_sessions')
    .select('*')
    .eq('id', sessionId)
    .eq('user_id', userId)
    .single();

  if (!existing) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
  if (existing.mode === 'tahan_freeze' && existing.cancel_pin_hash) {
    // Batas percobaan di DB (bukan memori) karena Vercel serverless tidak berbagi memori.
    const attempts = (existing.cancel_pin_attempts as number | null) ?? 0;
    const left = pinLockSecondsLeft(existing.cancel_pin_locked_until as string | null);
    if (left > 0) return pinLocked(c, left);
    if (!body.pin || !verifyPin(body.pin, existing.cancel_pin_hash as string)) {
      const r = afterWrongPin(attempts);
      const patch: Record<string, unknown> = { cancel_pin_attempts: r.attempts };
      if (r.lockedUntil) patch.cancel_pin_locked_until = r.lockedUntil;
      const { error: lockErr } = await supabase.from('safety_sessions').update(patch).eq('id', sessionId).eq('user_id', userId);
      if (lockErr) {
        // Gagal tertutup: kalau percobaan tidak bisa dicatat, jangan biarkan PIN ditebak tanpa batas.
        console.error('[pin] gagal menyimpan percobaan PIN (kolom cancel_pin_attempts / cancel_pin_locked_until ada?):', lockErr.message);
        return c.json({ error: 'PIN tidak bisa diperiksa sekarang. SOS tetap aktif. Coba lagi sebentar lagi.' }, 503);
      }
      return r.lockedUntil ? pinLocked(c, r.lockMinutes * 60) : wrongPin(c, r.attempts);
    }
  }

  await supabase
    .from('safety_sessions')
    .update({ status: newStatus, ended_at: now })
    .eq('id', sessionId)
    .eq('user_id', userId);

  if (body.is_false_alarm) {
    await notifyContacts(
      userId,
      'Info Lumi: Tadi Salah Pencet',
      'Pengguna mengonfirmasi kondisi aman.',
      buildShareUrl(existing.share_token as string, originOf(c.req.url))
    );
  }
  return c.json({ status: newStatus, ended_at: now });
});

// GET /api/share/:token - PUBLIC Web Link endpoint for emergency contacts (no app install needed)
sessionRoutes.get('/share/:token', async (c) => {
  const token = c.req.param('token');

  if (!isSupabaseConfigured()) {
    const found = Array.from(memoryStore.sessions.values()).find((x) => x.share_token === token);
    if (!found) return c.json({ error: 'Link tidak valid atau sudah kedaluwarsa' }, 404);
    await escalateIfOverdue(found as unknown as LiveSession, originOf(c.req.url));
    const s = found;
    const ev = memoryStore.evidence.get(s.id) ?? [];
    const live = s.status === 'active' || s.status === 'sos_triggered';
    return c.json({
      mode: s.mode,
      status: s.status,
      last_lat: live ? s.last_lat : null,
      last_lng: live ? s.last_lng : null,
      last_address: live ? s.last_address : null,
      last_location_at: s.last_location_at,
      destination_name: s.destination_name,
      evidence_chunks_count: ev.length,
      disclaimer: 'Lumi membantu memanggil bantuan. Untuk darurat segera hubungi 112.',
    });
  }

  const supabase = getSupabaseAdmin();
  const { data: row, error } = await supabase
    .from('safety_sessions')
    .select('id, user_id, share_token, mode, status, last_lat, last_lng, last_address, last_location_at, destination_name, created_at, next_check_in_at, expected_arrival_at')
    .eq('share_token', token)
    .maybeSingle();

  if (error || !row) return c.json({ error: 'Link tidak valid atau sudah kedaluwarsa' }, 404);
  // Kontak membuka link: kalau check-in sudah lewat tanpa jawaban, sesi naik jadi SOS di sini.
  const escalated = await escalateIfOverdue(row as unknown as LiveSession, originOf(c.req.url));
  const { user_id: _u, share_token: _t, next_check_in_at: _n, expected_arrival_at: _e, ...session } = { ...row, status: escalated.status };

  const { count } = await supabase
    .from('evidence_recordings')
    .select('id', { count: 'exact', head: true })
    .eq('session_id', session.id);

  // Setelah selesai, link tidak lagi membocorkan lokasi; id sesi tidak pernah dikirim.
  const { id: _id, ...publicSession } = session;
  const live = session.status === 'active' || session.status === 'sos_triggered';
  return c.json({
    ...publicSession,
    last_lat: live ? session.last_lat : null,
    last_lng: live ? session.last_lng : null,
    last_address: live ? session.last_address : null,
    evidence_chunks_count: count ?? 0,
    disclaimer: 'Lumi membantu memanggil bantuan. Untuk darurat segera hubungi 112.',
  });
});
