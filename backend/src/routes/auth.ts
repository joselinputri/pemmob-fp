import { Hono } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import crypto from 'node:crypto';
import { isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin, requireAuth } from '../lib/supabase.js';
import { memoryStore } from '../lib/store.js';

type EnvVars = { Variables: { userId: string } };
export const authRoutes = new Hono<EnvVars>();

const onboardingSchema = z.object({
  display_name: z.string().max(40).optional(),
  secret_code_word: z.string().min(2).max(30).optional(),
  consent_audio_recording: z.boolean().default(false),
  consent_ai_diary: z.boolean().default(false),
  disguise_mode: z.boolean().optional(),
  disguise_app_name: z.string().max(25).optional(),
  safe_plan: z.record(z.unknown()).optional(),
  contacts: z
    .array(
      z.object({
        name: z.string().min(1).max(60),
        phone: z.string().min(6).max(25),
        fcm_token: z.string().optional(),
        is_guardian: z.boolean().default(false),
        allow_live_audio: z.boolean().default(false),
      })
    )
    .max(3)
    .optional(),
});

// GET /api/profile - Fetch user profile & emergency contacts
authRoutes.get('/profile', requireAuth, async (c) => {
  const userId = c.get('userId');

  if (!isSupabaseConfigured()) {
    const profile = memoryStore.getOrCreateProfile(userId);
    const contacts = memoryStore.contacts.get(userId) ?? [];
    return c.json({ profile, contacts });
  }

  const supabase = getSupabaseAdmin();
  const { data: profile, error } = await supabase
    .from('profiles')
    .select('*')
    .eq('id', userId)
    .maybeSingle();

  if (error) return c.json({ error: error.message }, 500);

  const { data: contacts } = await supabase
    .from('emergency_contacts')
    .select('*')
    .eq('user_id', userId)
    .order('created_at', { ascending: true });

  return c.json({ profile, contacts: contacts ?? [] });
});

// POST /api/onboarding - 1-minute onboarding (anonymous profile + 1-3 contacts + consent)
authRoutes.post('/onboarding', requireAuth, zValidator('json', onboardingSchema), async (c) => {
  const userId = c.get('userId');
  const body = c.req.valid('json');

  if (!isSupabaseConfigured()) {
    const profile = memoryStore.getOrCreateProfile(userId);
    if (body.display_name !== undefined) profile.display_name = body.display_name;
    if (body.secret_code_word !== undefined) profile.secret_code_word = body.secret_code_word;
    profile.consent_audio_recording = body.consent_audio_recording;
    profile.consent_ai_diary = body.consent_ai_diary;
    if (body.disguise_mode !== undefined) profile.disguise_mode = body.disguise_mode;
    if (body.disguise_app_name !== undefined) profile.disguise_app_name = body.disguise_app_name;
    if (body.safe_plan !== undefined) profile.safe_plan = body.safe_plan;

    if (body.contacts) {
      memoryStore.contacts.set(
        userId,
        body.contacts.map((ct) => ({
          id: crypto.randomUUID(),
          user_id: userId,
          name: ct.name,
          phone: ct.phone,
          fcm_token: ct.fcm_token ?? null,
          is_guardian: ct.is_guardian,
          allow_live_audio: ct.allow_live_audio,
        }))
      );
    }

    return c.json({
      message: 'Onboarding berhasil',
      profile,
      contacts: memoryStore.contacts.get(userId) ?? [],
    });
  }

  const supabase = getSupabaseAdmin();
  const { data: profile, error: profErr } = await supabase
    .from('profiles')
    .upsert(
      {
        id: userId,
        display_name: body.display_name ?? null,
        secret_code_word: body.secret_code_word ?? null,
        consent_audio_recording: body.consent_audio_recording,
        consent_ai_diary: body.consent_ai_diary,
        disguise_mode: body.disguise_mode ?? false,
        disguise_app_name: body.disguise_app_name ?? 'Catatan',
        safe_plan: body.safe_plan ?? {},
        updated_at: new Date().toISOString(),
      },
      { onConflict: 'id' }
    )
    .select()
    .single();

  if (profErr) return c.json({ error: profErr.message }, 500);

  let savedContacts: unknown[] = [];
  if (body.contacts) {
    await supabase.from('emergency_contacts').delete().eq('user_id', userId);
    if (body.contacts.length > 0) {
      const { data: cts, error: ctErr } = await supabase
        .from('emergency_contacts')
        .insert(body.contacts.map((ct) => ({ ...ct, user_id: userId })))
        .select();
      if (ctErr) return c.json({ error: ctErr.message }, 500);
      savedContacts = cts ?? [];
    }
  }

  return c.json({ message: 'Onboarding berhasil', profile, contacts: savedContacts });
});

// DELETE /api/account - "Tombol hapus semua data" (UU PDP compliance)
authRoutes.delete('/account', requireAuth, async (c) => {
  const userId = c.get('userId');

  if (!isSupabaseConfigured()) {
    memoryStore.profiles.delete(userId);
    memoryStore.contacts.delete(userId);
    memoryStore.unlocks.delete(userId);
    return c.json({ message: 'Semua data pengguna berhasil dihapus.' });
  }

  const supabase = getSupabaseAdmin();
  await supabase.from('profiles').delete().eq('id', userId);
  await supabase.auth.admin.deleteUser(userId).catch(() => null);

  return c.json({ message: 'Semua data pengguna berhasil dihapus permanen.' });
});
