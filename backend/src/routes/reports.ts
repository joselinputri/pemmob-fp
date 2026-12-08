import { Hono } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import crypto from 'node:crypto';
import { isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin, requireAuth } from '../lib/supabase.js';
import { validateReportWithAI, extractNewsIncidentWithAI } from '../lib/gemini.js';
import { memoryStore } from '../lib/store.js';

type EnvVars = { Variables: { userId: string } };
export const reportRoutes = new Hono<EnvVars>();

const createReportSchema = z.object({
  category: z.enum(['begal', 'pelecehan', 'jalan_gelap', 'kecelakaan', 'banjir', 'lainnya']).optional(),
  description: z.string().min(5).max(500),
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
  address_text: z.string().max(200).optional(),
  reporter_lat: z.number().min(-90).max(90),
  reporter_lng: z.number().min(-180).max(180),
  has_camera_photo: z.boolean().default(false),
  is_from_gallery: z.boolean().default(false),
  photo_storage_path: z.string().optional(),
  image_phash: z.string().optional(),
  incident_hour: z.number().int().min(0).max(23).optional(),
});

const reactionSchema = z.object({
  reaction: z.enum(['saya_juga_lihat', 'sudah_aman', 'info_keliru', 'hati_hati_ya', 'laporkan_konten']),
});

const newsExtractSchema = z.object({
  headline: z.string().min(5).max(300),
  snippet: z.string().min(5).max(1000),
  source_url: z.string().url(),
  lat: z.number().min(-90).max(90).optional(),
  lng: z.number().min(-180).max(180).optional(),
});

function approxDistanceMeters(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const R = 6371000;
  const toRad = (d: number) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLng = toRad(lng2 - lng1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
  return Math.round(2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)));
}

// POST /api/reports - Create report with AI trust score & auto-categorization
reportRoutes.post('/reports', requireAuth, zValidator('json', createReportSchema), async (c) => {
  const userId = c.get('userId');
  const body = c.req.valid('json');
  const distanceMeters = approxDistanceMeters(body.lat, body.lng, body.reporter_lat, body.reporter_lng);

  let reputation = 50;
  if (!isSupabaseConfigured()) {
    reputation = memoryStore.getOrCreateProfile(userId).reputation_score;
  } else {
    const supabase = getSupabaseAdmin();
    const { data: prof } = await supabase.from('profiles').select('reputation_score').eq('id', userId).maybeSingle();
    reputation = (prof?.reputation_score as number) ?? 50;
  }

  const aiResult = await validateReportWithAI({
    description: body.description,
    category: body.category,
    distanceMeters,
    hasCameraPhoto: body.has_camera_photo,
    isFromGallery: body.is_from_gallery,
    reporterReputation: reputation,
    isDuplicateHash: false,
  });

  if (aiResult.containsDisallowedContent) {
    return c.json(
      {
        error: 'Laporan ditolak oleh filter keamanan konten',
        reason: aiResult.reason,
      },
      400
    );
  }

  // Privacy rule from lumi.pdf: harassment reports NEVER display public photos
  const publicPhotoPath = aiResult.suggestedCategory === 'pelecehan' ? null : (body.photo_storage_path ?? null);
  const incidentHour = body.incident_hour ?? new Date().getHours();
  const expiresAt = new Date(Date.now() + 72 * 3600_000).toISOString();

  if (!isSupabaseConfigured()) {
    const report = {
      id: crypto.randomUUID(),
      user_id: userId,
      source_type: 'user_report' as const,
      category: aiResult.suggestedCategory,
      description: body.description,
      photo_storage_path: publicPhotoPath,
      lat: body.lat,
      lng: body.lng,
      address_text: body.address_text,
      ai_trust_score: aiResult.trustScore,
      ai_status: aiResult.status,
      ai_urgency: aiResult.urgency,
      ai_reason: aiResult.reason,
      incident_hour: incidentHour,
      expires_at: expiresAt,
      created_at: new Date().toISOString(),
      reactions: {},
    };
    memoryStore.reports.set(report.id, report);
    return c.json({ report, ai_validation: aiResult }, 201);
  }

  const supabase = getSupabaseAdmin();
  const { data: report, error } = await supabase
    .from('incident_reports')
    .insert({
      user_id: userId,
      source_type: 'user_report',
      category: aiResult.suggestedCategory,
      description: body.description,
      photo_storage_path: publicPhotoPath,
      lat: body.lat,
      lng: body.lng,
      address_text: body.address_text,
      reporter_lat: body.reporter_lat,
      reporter_lng: body.reporter_lng,
      image_phash: body.image_phash,
      ai_trust_score: aiResult.trustScore,
      ai_status: aiResult.status,
      ai_urgency: aiResult.urgency,
      ai_reason: aiResult.reason,
      incident_hour: incidentHour,
      expires_at: expiresAt,
    })
    .select()
    .single();

  if (error) return c.json({ error: error.message }, 500);
  return c.json({ report, ai_validation: aiResult }, 201);
});

// GET /api/reports/nearby - Map layers & Feed Laporan Terverifikasi (day/night & category filters)
reportRoutes.get('/reports/nearby', async (c) => {
  const lat = Number(c.req.query('lat') ?? '-7.2575'); // Surabaya default
  const lng = Number(c.req.query('lng') ?? '112.7521');
  const radius = Number(c.req.query('radius') ?? '3000');
  const category = c.req.query('category') || null;
  const timeFilter = (c.req.query('time') as 'all' | 'day' | 'night') || 'all';

  if (!isSupabaseConfigured()) {
    const items = Array.from(memoryStore.reports.values()).filter((r) => {
      if (r.ai_status === 'diragukan') return false;
      if (category && r.category !== category) return false;
      const dist = approxDistanceMeters(lat, lng, r.lat, r.lng);
      if (dist > radius) return false;
      if (timeFilter === 'night' && r.incident_hour !== null && r.incident_hour !== undefined) {
        return r.incident_hour >= 18 || r.incident_hour < 6;
      }
      if (timeFilter === 'day' && r.incident_hour !== null && r.incident_hour !== undefined) {
        return r.incident_hour >= 6 && r.incident_hour < 18;
      }
      return true;
    });
    return c.json({
      reports: items,
      disclaimer: 'Peta berdasarkan laporan warga & berita, bukan data resmi kepolisian.',
    });
  }

  const supabase = getSupabaseAdmin();
  const { data, error } = await supabase.rpc('get_reports_nearby', {
    p_lat: lat,
    p_lng: lng,
    p_radius_m: radius,
    p_category: category,
    p_time_filter: timeFilter,
  });

  if (error) return c.json({ error: error.message }, 500);
  return c.json({
    reports: data ?? [],
    disclaimer: 'Peta berdasarkan laporan warga & berita, bukan data resmi kepolisian.',
  });
});

// POST /api/reports/:id/react - Structured reaction (no free-text comments)
reportRoutes.post('/reports/:id/react', requireAuth, zValidator('json', reactionSchema), async (c) => {
  const userId = c.get('userId');
  const reportId = c.req.param('id');
  const { reaction } = c.req.valid('json');

  if (!isSupabaseConfigured()) {
    const r = memoryStore.reports.get(reportId);
    if (!r) return c.json({ error: 'Laporan tidak ditemukan' }, 404);
    r.reactions[userId] = reaction;
    return c.json({ ok: true, reaction });
  }

  const supabase = getSupabaseAdmin();
  const { error } = await supabase
    .from('report_reactions')
    .upsert({ report_id: reportId, user_id: userId, reaction }, { onConflict: 'report_id,user_id' });

  if (error) return c.json({ error: error.message }, 500);
  return c.json({ ok: true, reaction });
});

// POST /api/reports/extract-news - "Berita lokal menjadi titik di peta"
reportRoutes.post('/reports/extract-news', requireAuth, zValidator('json', newsExtractSchema), async (c) => {
  const body = c.req.valid('json');
  const extracted = await extractNewsIncidentWithAI(body.headline, body.snippet);

  if (!extracted.isRelevantIncident) {
    return c.json({ inserted: false, reason: 'Berita tidak relevan sebagai insiden keamanan jalanan', extracted });
  }

  const lat = body.lat ?? -7.2575;
  const lng = body.lng ?? 112.7521;
  const expiresAt = new Date(Date.now() + 7 * 24 * 3600_000).toISOString();

  if (!isSupabaseConfigured()) {
    const report = {
      id: crypto.randomUUID(),
      user_id: null,
      source_type: 'news_extracted' as const,
      category: extracted.category,
      description: `[Dari berita] ${extracted.summary}`,
      photo_storage_path: null,
      lat,
      lng,
      address_text: extracted.locationName,
      ai_trust_score: extracted.confidence,
      ai_status: 'terverifikasi' as const,
      ai_urgency: 'sedang',
      incident_hour: extracted.incidentHour,
      news_source_url: body.source_url,
      expires_at: expiresAt,
      created_at: new Date().toISOString(),
      reactions: {},
    };
    memoryStore.reports.set(report.id, report);
    return c.json({ inserted: true, report, extracted }, 201);
  }

  const supabase = getSupabaseAdmin();
  const { data: report, error } = await supabase
    .from('incident_reports')
    .insert({
      user_id: null,
      source_type: 'news_extracted',
      category: extracted.category,
      description: `[Dari berita] ${extracted.summary}`,
      lat,
      lng,
      address_text: extracted.locationName,
      ai_trust_score: extracted.confidence,
      ai_status: 'terverifikasi',
      ai_urgency: 'sedang',
      incident_hour: extracted.incidentHour,
      news_source_url: body.source_url,
      expires_at: expiresAt,
    })
    .select()
    .single();

  if (error) return c.json({ error: error.message }, 500);
  return c.json({ inserted: true, report, extracted }, 201);
});
