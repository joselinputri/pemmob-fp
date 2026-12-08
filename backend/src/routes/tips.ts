import { Hono } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import crypto from 'node:crypto';
import { isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin, requireAuth } from '../lib/supabase.js';
import { filterCommunityTipWithAI } from '../lib/gemini.js';
import { memoryStore } from '../lib/store.js';

type EnvVars = { Variables: { userId: string } };
export const tipRoutes = new Hono<EnvVars>();

const createTipSchema = z.object({
  tip_type: z.enum(['rute_aman', 'titik_waspada', 'peringatan_situasi', 'tips_bertahan', 'pengalaman_anonim']),
  title: z.string().min(4).max(120),
  content: z.string().min(10).max(600),
  lat: z.number().min(-90).max(90).optional(),
  lng: z.number().min(-180).max(180).optional(),
  end_lat: z.number().min(-90).max(90).optional(),
  end_lng: z.number().min(-180).max(180).optional(),
  time_window: z.string().max(50).optional(),
  transport_mode: z.string().max(40).optional(),
  is_anonymous: z.boolean().default(true),
});

const tipReactSchema = z.object({
  reaction: z.enum(['berguna', 'simpan_rute', 'sudah_aman', 'info_keliru']),
});

// POST /api/tips - Create structured "Bagikan Info" post (AI-filtered)
tipRoutes.post('/tips', requireAuth, zValidator('json', createTipSchema), async (c) => {
  const userId = c.get('userId');
  const body = c.req.valid('json');

  const filter = await filterCommunityTipWithAI(body.title, body.content);
  if (!filter.ok) {
    return c.json({ error: 'Konten ditolak filter keamanan', reason: filter.reason }, 400);
  }

  const ttlDays = body.tip_type === 'peringatan_situasi' ? 3 : 30;
  const expiresAt = new Date(Date.now() + ttlDays * 24 * 3600_000).toISOString();

  if (!isSupabaseConfigured()) {
    const tip = {
      id: crypto.randomUUID(),
      user_id: userId,
      tip_type: body.tip_type,
      title: body.title,
      content: body.content,
      lat: body.lat,
      lng: body.lng,
      time_window: body.time_window,
      transport_mode: body.transport_mode,
      is_anonymous: body.is_anonymous,
      created_at: new Date().toISOString(),
      reactions: {},
    };
    memoryStore.tips.set(tip.id, tip);
    return c.json({ tip }, 201);
  }

  const supabase = getSupabaseAdmin();
  const { data: tip, error } = await supabase
    .from('community_tips')
    .insert({
      user_id: userId,
      tip_type: body.tip_type,
      title: body.title,
      content: body.content,
      lat: body.lat,
      lng: body.lng,
      end_lat: body.end_lat,
      end_lng: body.end_lng,
      time_window: body.time_window,
      transport_mode: body.transport_mode,
      is_anonymous: body.is_anonymous,
      ai_filtered_ok: true,
      expires_at: expiresAt,
    })
    .select()
    .single();

  if (error) return c.json({ error: error.message }, 500);
  return c.json({ tip }, 201);
});

// GET /api/tips - List community tips
tipRoutes.get('/tips', async (c) => {
  const tipType = c.req.query('type');

  if (!isSupabaseConfigured()) {
    const tips = Array.from(memoryStore.tips.values()).filter((t) => !tipType || t.tip_type === tipType);
    return c.json({ tips });
  }

  const supabase = getSupabaseAdmin();
  let query = supabase
    .from('community_tips')
    .select('id, tip_type, title, content, lat, lng, time_window, transport_mode, is_anonymous, created_at')
    .eq('ai_filtered_ok', true)
    .order('created_at', { ascending: false })
    .limit(50);

  if (tipType) query = query.eq('tip_type', tipType);
  const { data, error } = await query;
  if (error) return c.json({ error: error.message }, 500);
  return c.json({ tips: data ?? [] });
});

// POST /api/tips/:id/react - Structured reactions
tipRoutes.post('/tips/:id/react', requireAuth, zValidator('json', tipReactSchema), async (c) => {
  const userId = c.get('userId');
  const tipId = c.req.param('id');
  const { reaction } = c.req.valid('json');

  if (!isSupabaseConfigured()) {
    const t = memoryStore.tips.get(tipId);
    if (!t) return c.json({ error: 'Tips tidak ditemukan' }, 404);
    t.reactions[userId] = reaction;
    return c.json({ ok: true, reaction });
  }

  const supabase = getSupabaseAdmin();
  const { error } = await supabase
    .from('tip_reactions')
    .upsert({ tip_id: tipId, user_id: userId, reaction }, { onConflict: 'tip_id,user_id' });

  if (error) return c.json({ error: error.message }, 500);
  return c.json({ ok: true, reaction });
});
