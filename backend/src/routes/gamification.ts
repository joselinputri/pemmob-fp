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
  shape: z.enum(['round_lantern', 'tall_lantern', 'star_lantern', 'surabaya_shark_buddy', 'cloud_buddy']),
  color: z.string().regex(/^#[0-9A-Fa-f]{6}$/),
  accessories: z.array(z.string().max(40)).max(4).optional(),
});

/** Katalog aksesori (sama dengan ACCESSORIES di app). Satu per slot, terbuka sesuai streak. */
const ACCESSORY_CATALOG: Record<string, { slot: string; minStreak: number }> = {
  bow_ribbon: { slot: 'head', minStreak: 0 },
  leaf_sprout: { slot: 'head', minStreak: 0 },
  hat_beret: { slot: 'head', minStreak: 7 },
  glasses_round: { slot: 'face', minStreak: 5 },
  scarf_pastel: { slot: 'neck', minStreak: 3 },
  aura_firefly: { slot: 'aura', minStreak: 14 },
};

/** Validasi di server: klien bisa memanggil API langsung, jadi kunci streak tidak boleh hanya di UI. */
export function checkAccessories(ids: string[], streak: number): string | null {
  const slots = new Set<string>();
  for (const id of ids) {
    const item = ACCESSORY_CATALOG[id];
    if (!item) return `Aksesori tidak dikenal: ${id}`;
    if (streak < item.minStreak) return `Aksesori terbuka setelah streak ${item.minStreak} hari.`;
    if (slots.has(item.slot)) return 'Hanya satu aksesori per bagian.';
    slots.add(item.slot);
  }
  return null;
}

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
  const base = ACTION_POINTS[body.action] ?? 10;

  if (!isSupabaseConfigured()) {
    const prof = memoryStore.getOrCreateProfile(userId);
    // Batas harian (dokumen fitur): tiap jenis kebiasaan memberi poin sekali per hari.
    const earned = prof.habit_log[body.action] === today ? 0 : base;
    prof.habit_log[body.action] = today;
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

  const habitLog = ((prof.habit_log as Record<string, string> | null) ?? {});
  const earned = habitLog[body.action] === today ? 0 : base;
  habitLog[body.action] = today;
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
      habit_log: habitLog,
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

  const accessories = body.accessories ?? [];

  if (!isSupabaseConfigured()) {
    const prof = memoryStore.getOrCreateProfile(userId);
    const bad = checkAccessories(accessories, prof.streak_count);
    if (bad) return c.json({ error: bad }, 400);
    prof.character_config = {
      ...prof.character_config,
      name: body.name,
      shape: body.shape,
      color: body.color,
      accessories,
    };
    return c.json({ character_config: prof.character_config });
  }

  const supabase = getSupabaseAdmin();
  const { data: prof } = await supabase.from('profiles').select('character_config, streak_count').eq('id', userId).single();
  const bad = checkAccessories(accessories, (prof?.streak_count as number) ?? 0);
  if (bad) return c.json({ error: bad }, 400);
  const updated = {
    ...((prof?.character_config as Record<string, unknown>) ?? {}),
    name: body.name,
    shape: body.shape,
    color: body.color,
    accessories,
  };
  // Jangan pura-pura berhasil: kalau update gagal (atau tidak ada baris yang berubah), kembalikan error.
  const { data: saved, error: upErr } = await supabase
    .from('profiles')
    .update({ character_config: updated })
    .eq('id', userId)
    .select('character_config')
    .maybeSingle();
  if (upErr) {
    console.error('[character] update gagal:', upErr.message);
    return c.json({ error: `Karakter gagal disimpan: ${upErr.message}` }, 500);
  }
  if (!saved) {
    console.error('[character] tidak ada baris profil untuk user', userId);
    return c.json({ error: 'Karakter gagal disimpan: profil tidak ditemukan.' }, 404);
  }
  return c.json({ character_config: saved.character_config ?? updated });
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