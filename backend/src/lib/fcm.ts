import admin from 'firebase-admin';
import { getEnv } from '../config/env.js';

let initialized = false;

function initFirebaseIfConfigured(): boolean {
  if (initialized) return true;
  const { FIREBASE_SERVICE_ACCOUNT_JSON } = getEnv();
  if (!FIREBASE_SERVICE_ACCOUNT_JSON) return false;

  try {
    const serviceAccount = JSON.parse(FIREBASE_SERVICE_ACCOUNT_JSON) as admin.ServiceAccount;
    if (!admin.apps.length) {
      admin.initializeApp({
        credential: admin.credential.cert(serviceAccount),
      });
    }
    initialized = true;
    return true;
  } catch (err) {
    console.warn('[FCM] Gagal parse FIREBASE_SERVICE_ACCOUNT_JSON:', err);
    return false;
  }
}

export interface PushPayload {
  tokens: string[];
  title: string;
  body: string;
  data?: Record<string, string>;
}

/**
 * Sends push notifications via Firebase Cloud Messaging.
 * Silently skips if FCM is not configured (e.g. during local dev without credentials).
 */
export async function sendPushNotification(payload: PushPayload): Promise<{ sent: number; skipped: boolean }> {
  const validTokens = payload.tokens.filter(Boolean);
  if (validTokens.length === 0) return { sent: 0, skipped: true };

  if (!initFirebaseIfConfigured()) {
    console.info(`[FCM Mock] Would send "${payload.title}" to ${validTokens.length} device(s)`);
    return { sent: 0, skipped: true };
  }

  try {
    const res = await admin.messaging().sendEachForMulticast({
      tokens: validTokens,
      notification: {
        title: payload.title,
        body: payload.body,
      },
      data: payload.data,
      android: {
        priority: 'high',
      },
    });
    return { sent: res.successCount, skipped: false };
  } catch (err) {
    console.error('[FCM Error]', err);
    return { sent: 0, skipped: false };
  }
}
