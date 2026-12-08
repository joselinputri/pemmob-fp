import { Hono } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import crypto from 'node:crypto';
import { isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin, requireAuth } from '../lib/supabase.js';
import { memoryStore } from '../lib/store.js';

type EnvVars = { Variables: { userId: string } };
export const evidenceRoutes = new Hono<EnvVars>();

const registerEvidenceSchema = z.object({
  session_id: z.string().min(1),
  media_type: z.enum(['audio', 'photo']).default('audio'),
  chunk_index: z.number().int().min(0).default(0),
  duration_sec: z.number().int().min(1).max(60).optional(),
  file_ext: z.enum(['m4a', 'aac', 'mp3', 'wav', 'jpg', 'png']).default('m4a'),
});

// POST /api/evidence/upload-url - Generate signed upload URL & record metadata for 5-10s audio chunk
evidenceRoutes.post('/evidence/upload-url', requireAuth, zValidator('json', registerEvidenceSchema), async (c) => {
  const userId = c.get('userId');
  const body = c.req.valid('json');
  const storagePath = `${userId}/${body.session_id}/${body.media_type}_${body.chunk_index}_${Date.now()}.${body.file_ext}`;

  if (!isSupabaseConfigured()) {
    const s = memoryStore.sessions.get(body.session_id);
    if (!s || s.user_id !== userId) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
    const item = {
      id: crypto.randomUUID(),
      session_id: body.session_id,
      user_id: userId,
      media_type: body.media_type,
      storage_path: storagePath,
      chunk_index: body.chunk_index,
      duration_sec: body.duration_sec,
      recorded_at: new Date().toISOString(),
    };
    const list = memoryStore.evidence.get(body.session_id) ?? [];
    list.push(item);
    memoryStore.evidence.set(body.session_id, list);

    return c.json({
      evidence: item,
      signed_upload_url: `https://mock-storage.local/upload/${storagePath}`,
    }, 201);
  }

  const supabase = getSupabaseAdmin();
  // session_id juga masuk ke path storage, jadi harus sesi milik pemanggil.
  const { data: owned } = await supabase
    .from('safety_sessions')
    .select('id')
    .eq('id', body.session_id)
    .eq('user_id', userId)
    .maybeSingle();
  if (!owned) return c.json({ error: 'Sesi tidak ditemukan' }, 404);

  const { data: signed, error: signErr } = await supabase.storage
    .from('lumi-evidence')
    .createSignedUploadUrl(storagePath);

  if (signErr) return c.json({ error: signErr.message }, 500);

  const { data: evidence, error: dbErr } = await supabase
    .from('evidence_recordings')
    .insert({
      session_id: body.session_id,
      user_id: userId,
      media_type: body.media_type,
      storage_path: storagePath,
      chunk_index: body.chunk_index,
      duration_sec: body.duration_sec,
    })
    .select()
    .single();

  if (dbErr) return c.json({ error: dbErr.message }, 500);

  return c.json({ evidence, signed_upload_url: signed.signedUrl, token: signed.token }, 201);
});

// GET /api/evidence/export/:sessionId - Export chronology & evidence bundle for SAPA 129 / Komnas Perempuan / LBH
evidenceRoutes.get('/evidence/export/:sessionId', requireAuth, async (c) => {
  const userId = c.get('userId');
  const sessionId = c.req.param('sessionId') ?? '';

  if (!isSupabaseConfigured()) {
    const s = memoryStore.sessions.get(sessionId);
    if (!s || s.user_id !== userId) return c.json({ error: 'Sesi tidak ditemukan' }, 404);
    const recordings = memoryStore.evidence.get(sessionId) ?? [];
    return c.json({
      exported_at: new Date().toISOString(),
      session: s,
      recordings,
      referral_note:
        'Dokumen ini disiapkan Lumi untuk membantu pelaporan ke SAPA 129, UPTD PPA, Komnas Perempuan (UPR), atau LBH. Pengguna yang memutuskan pengiriman.',
    });
  }

  const supabase = getSupabaseAdmin();
  const { data: session } = await supabase
    .from('safety_sessions')
    .select('*')
    .eq('id', sessionId)
    .eq('user_id', userId)
    .maybeSingle();

  if (!session) return c.json({ error: 'Sesi tidak ditemukan' }, 404);

  const { data: recordings } = await supabase
    .from('evidence_recordings')
    .select('*')
    .eq('session_id', sessionId)
    .eq('user_id', userId)
    .order('chunk_index', { ascending: true });

  const { data: points } = await supabase
    .from('location_points')
    .select('lat, lng, recorded_at')
    .eq('session_id', sessionId)
    .order('recorded_at', { ascending: true });

  return c.json({
    exported_at: new Date().toISOString(),
    session,
    location_trail: points ?? [],
    recordings: recordings ?? [],
    referral_note:
      'Dokumen ini disiapkan Lumi untuk membantu pelaporan ke SAPA 129, UPTD PPA, Komnas Perempuan (UPR), atau LBH. Pengguna yang memutuskan pengiriman.',
  });
});
