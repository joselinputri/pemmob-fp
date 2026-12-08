import { Hono } from 'hono';
import { z } from 'zod';
import { zValidator } from '@hono/zod-validator';
import { requireAuth } from '../lib/supabase.js';
import { analyzeDiarySupportWithAI } from '../lib/gemini.js';

export const wellnessRoutes = new Hono();

const diarySupportSchema = z.object({
  entry_text: z.string().min(1).max(3000),
});

// POST /api/wellness/diary-support - Stateless AI companion + crisis detection (NEVER stored on server)
wellnessRoutes.post('/wellness/diary-support', requireAuth, zValidator('json', diarySupportSchema), async (c) => {
  const { entry_text } = c.req.valid('json');
  const result = await analyzeDiarySupportWithAI(entry_text);

  return c.json({
    ...result,
    privacy_notice: 'Teks jurnal tidak disimpan di server Lumi. Lumi adalah pendamping, bukan pengganti psikolog atau psikiater.',
  });
});

// GET /api/wellness/freeze-education - Non-victim-blaming education about Freeze response
wellnessRoutes.get('/wellness/freeze-education', (c) => {
  return c.json({
    title: 'Mengapa Tubuh Bisa Membeku (Freeze) Saat Terancam?',
    message:
      'Beku (tonic immobility) adalah respons otomatis sistem saraf saat menghadapi ancaman ekstrem—bukan kelemahan, dan bukan salahmu. Itu sebabnya Lumi dirancang agar kamu tetap bisa memanggil bantuan tanpa harus bergerak atau berbicara.',
    grounding_54321: [
      '5 hal yang bisa kamu lihat di sekitarmu',
      '4 hal yang bisa kamu sentuh',
      '3 suara yang bisa kamu dengar',
      '2 aroma yang bisa kamu cium',
      '1 hal baik tentang dirimu saat ini',
    ],
  });
});
