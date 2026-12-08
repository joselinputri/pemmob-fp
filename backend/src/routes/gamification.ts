import { Hono } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import { isSupabaseConfigured } from '../config/env.js';
import { getSupabaseAdmin, requireAuth } from '../lib/supabase.js';
import { memoryStore } from '../lib/store.js';

type EnvVars = { Variables: { userId: string } };
export const gamificationRoutes = new Hono<EnvVars>();

const habitSchema = z.object({
  action: z.enum(['cek_rute', 'pulang_aman_selesai', 'konfirmasi_laporan', 'cek_kontak_bulanan']),
  use_streak_holiday: z.boolean().default(false),
});

const characterSchema = z.object({
  name: z.string().min(1).max(20),
  shape: z.enum(['round_lantern', 'tall_lantern', 'star_lantern', 'surabaya_shark_buddy']),
  color: z.string().regex(/^#[0-9A-Fa-f]{6}$/),
  accessories: z.array(z.string()).max(5).optional(),
});

const ACTION_POINTS: Record<string, number> = {
  cek_rute: 10,
  pulang_aman_selesai: 20,
  konfirmasi_laporan: 15,
  cek_kontak_bulanan: 25,
};

function computeEvolutionStage(streak: number): number {
  if (streak >= 30) return 4; // Lentera Penjaga dengan cahaya besar
  if (streak >= 14) return 3; // Lentera dengan syal dan sepatu
  if (streak >= 3) return 2; // Lentera mungil
  return 1; // Telur kecil bercahaya
}

// POST /api/gamification/habit - Record safe habit streak & points (NEVER for reporting danger itself)
gamificationRoutes.post('/gamification/habit', requireAuth, zValidator('json', habitSchema), async (c) => {
  const userId = c.get('userId');
  const body = c.req.valid('json');
  const today = new Date().toISOString().slice(0, 10);
  const earned = ACTION_POINTS[body.action] ?? 10;

  if (!isSupabaseConfigured()) {
    const prof = memoryStore.getOrCreateProfile(userId);
    if (prof.streak_last_date !== today) {
      prof.streak_count += 1;
      prof.streak_last_date = today;
    }
    if (body.use_streak_holiday) prof.streak_freeze_used_at = today;
    prof.points += earned;
    prof.character_config.evolution_stage = computeEvolutionStage(prof.streak_count);
    return c.json({
      streak_count: prof.streak_count,
      points: prof.points,
      earned_points: earned,
      evolution_stage: prof.character_config.evolution_stage,
    });
  }

  const supabase = getSupabaseAdmin();
  const { data: prof } = await supabase.from('profiles').select('*').eq('id', userId).single();
  if (!prof) return c.json({ error: 'Profil belum ada, jalankan onboarding dulu' }, 404);

  const newStreak = prof.streak_last_date === today ? (prof.streak_count as number) : (prof.streak_count as number) + 1;
  const newPoints = (prof.points as number) + earned;
  const charCfg = (prof.character_config as Record<string, unknown>) ?? {};
  charCfg.evolution_stage = computeEvolutionStage(newStreak);

  await supabase
    .from('profiles')
    .update({
      streak_count: newStreak,
      streak_last_date: today,
      streak_freeze_used_at: body.use_streak_holiday ? today : prof.streak_freeze_used_at,
      points: newPoints,
      character_config: charCfg,
    })
    .eq('id', userId);

  return c.json({
    streak_count: newStreak,
    points: newPoints,
    earned_points: earned,
    evolution_stage: charCfg.evolution_stage,
  });
});

// PUT /api/gamification/character - Customize Lumi mascot (name, shape, color, accessories)
gamificationRoutes.put('/gamification/character', requireAuth, zValidator('json', characterSchema), async (c) => {
  const userId = c.get('userId');
  const body = c.req.valid('json');

  if (!isSupabaseConfigured()) {
    const prof = memoryStore.getOrCreateProfile(userId);
    prof.character_config = {
      ...prof.character_config,
      name: body.name,
      shape: body.shape,
      color: body.color,
      accessories: body.accessories ?? prof.character_config.accessories,
    };
    return c.json({ character_config: prof.character_config });
  }

  const supabase = getSupabaseAdmin();
  const { data: prof } = await supabase.from('profiles').select('character_config').eq('id', userId).single();
  const updated = {
    ...((prof?.character_config as Record<string, unknown>) ?? {}),
    name: body.name,
    shape: body.shape,
    color: body.color,
    accessories: body.accessories ?? [],
  };
  await supabase.from('profiles').update({ character_config: updated }).eq('id', userId);
  return c.json({ character_config: updated });
});

// POST /api/gamification/shop/buy/:accessoryId - Unlock accessory with points
gamificationRoutes.post('/gamification/shop/buy/:accessoryId', requireAuth, async (c) => {
  const userId = c.get('userId');
  const accessoryId = c.req.param('accessoryId') ?? '';

  if (!isSupabaseConfigured()) {
    const prof = memoryStore.getOrCreateProfile(userId);
    const cost = 30;
    if (prof.points < cost) return c.json({ error: 'Poin belum cukup' }, 400);
    prof.points -= cost;
    const unlocked = memoryStore.unlocks.get(userId) ?? [];
    if (!unlocked.includes(accessoryId)) unlocked.push(accessoryId);
    memoryStore.unlocks.set(userId, unlocked);
    return c.json({ unlocked: accessoryId, remaining_points: prof.points });
  }

  const supabase = getSupabaseAdmin();
  const { data: acc } = await supabase.from('character_accessories').select('*').eq('id', accessoryId).maybeSingle();
  if (!acc) return c.json({ error: 'Aksesori tidak ditemukan' }, 404);

  const { data: prof } = await supabase.from('profiles').select('points, streak_count').eq('id', userId).single();
  if (!prof || (prof.points as number) < (acc.cost_points as number)) {
    return c.json({ error: 'Poin belum cukup' }, 400);
  }

  await supabase.from('profiles').update({ points: (prof.points as number) - (acc.cost_points as number) }).eq('id', userId);
  await supabase.from('user_unlocks').upsert({ user_id: userId, accessory_id: accessoryId });

  return c.json({ unlocked: accessoryId, remaining_points: (prof.points as number) - (acc.cost_points as number) });
});
