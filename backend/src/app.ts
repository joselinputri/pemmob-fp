import { Hono } from 'hono';
import { cors } from 'hono/cors';
import { logger } from 'hono/logger';
import { isSupabaseConfigured, getEnv } from './config/env.js';
import { authRoutes } from './routes/auth.js';
import { sessionRoutes } from './routes/sessions.js';
import { evidenceRoutes } from './routes/evidence.js';
import { reportRoutes } from './routes/reports.js';
import { routesSafetyRoutes } from './routes/routesSafety.js';
import { tipRoutes } from './routes/tips.js';
import { gamificationRoutes } from './routes/gamification.js';
import { directoryRoutes } from './routes/directory.js';
import { wellnessRoutes } from './routes/wellness.js';

export function createApp() {
  const app = new Hono();

  app.use('*', cors());
  app.use('*', logger());

  app.get('/', (c) => {
    const env = getEnv();
    return c.json({
      service: 'Lumi Backend API',
      tagline: 'Terang menemanimu pulang.',
      status: 'ok',
      mode: isSupabaseConfigured() ? 'supabase_connected' : 'local_demo_memory',
      ai_configured: Boolean(env.GEMINI_API_KEY),
      routing_ors_configured: Boolean(env.ORS_API_KEY),
      fcm_configured: Boolean(env.FIREBASE_SERVICE_ACCOUNT_JSON),
    });
  });

  app.get('/health', (c) => c.json({ status: 'healthy', timestamp: new Date().toISOString() }));

  app.route('/api', authRoutes);
  app.route('/api', sessionRoutes);
  app.route('/api', evidenceRoutes);
  app.route('/api', reportRoutes);
  app.route('/api', routesSafetyRoutes);
  app.route('/api', tipRoutes);
  app.route('/api', gamificationRoutes);
  app.route('/api', directoryRoutes);
  app.route('/api', wellnessRoutes);

  return app;
}
