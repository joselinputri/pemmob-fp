import { createClient, SupabaseClient } from '@supabase/supabase-js';
import type { Context, Next } from 'hono';
import { getEnv, isSupabaseConfigured } from '../config/env.js';

let adminClient: SupabaseClient | null = null;

/**
 * Returns the Supabase service-role client (for backend operations).
 * Throws a clear error if SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY are missing.
 */
export function getSupabaseAdmin(): SupabaseClient {
  if (!isSupabaseConfigured()) {
    throw new Error(
      'Supabase belum dikonfigurasi. Isi SUPABASE_URL dan SUPABASE_SERVICE_ROLE_KEY di .env'
    );
  }
  if (!adminClient) {
    const env = getEnv();
    adminClient = createClient(env.SUPABASE_URL, env.SUPABASE_SERVICE_ROLE_KEY, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
  }
  return adminClient;
}

/**
 * Hono middleware: verifies Supabase Bearer JWT and attaches `userId` to context.
 * In development/test mode when Supabase is not configured, accepts `x-demo-user-id`
 * header so local testing works without external credentials.
 */
export async function requireAuth(c: Context, next: Next) {
  const authHeader = c.req.header('Authorization');
  const demoUserId = c.req.header('x-demo-user-id');

  if (!isSupabaseConfigured()) {
    // Mode demo memori hanya untuk lokal. Di produksi, env yang hilang
    // tidak boleh berubah jadi "siapa pun bisa jadi user mana pun".
    if (getEnv().NODE_ENV === 'production') {
      return c.json({ error: 'Server belum dikonfigurasi' }, 503);
    }
    if (demoUserId) {
      c.set('userId', demoUserId);
      return next();
    }
    if (authHeader?.startsWith('Bearer ')) {
      c.set('userId', 'demo-user-0001');
      return next();
    }
    return c.json({ error: 'Unauthorized: kirim Authorization Bearer token atau x-demo-user-id (mode lokal)' }, 401);
  }

  if (!authHeader?.startsWith('Bearer ')) {
    return c.json({ error: 'Missing Authorization Bearer token' }, 401);
  }

  const token = authHeader.slice(7);
  const supabase = getSupabaseAdmin();
  const { data, error } = await supabase.auth.getUser(token);

  if (error || !data.user) {
    return c.json({ error: 'Invalid or expired token' }, 401);
  }

  c.set('userId', data.user.id);
  return next();
}
