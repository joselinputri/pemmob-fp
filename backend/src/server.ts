import { serve } from '@hono/node-server';
import { getEnv } from './config/env.js';
import { createApp } from './app.js';

const env = getEnv();
const app = createApp();

serve({ fetch: app.fetch, port: env.PORT }, (info) => {
  console.log(`Lumi Backend running at http://localhost:${info.port}`);
});
