import crypto from 'node:crypto';

/**
 * In-memory fallback store used ONLY when Supabase env vars are not set.
 * Allows running the server and automated tests locally before Supabase is connected.
 */
export interface MemoryProfile {
  id: string;
  display_name: string | null;
  is_anonymous: boolean;
  secret_code_word: string | null;
  safe_plan: Record<string, unknown>;
  disguise_mode: boolean;
  disguise_app_name: string;
  reputation_score: number;
  points: number;
  streak_count: number;
  streak_last_date: string | null;
  streak_freeze_used_at: string | null;
  character_config: {
    name: string;
    shape: string;
    color: string;
    accessories: string[];
    evolution_stage: number;
  };
  consent_audio_recording: boolean;
  consent_ai_diary: boolean;
  habit_log: Record<string, string>;
}

export interface MemoryContact {
  id: string;
  user_id: string;
  name: string;
  phone: string;
  fcm_token?: string | null;
  is_guardian: boolean;
  allow_live_audio: boolean;
}

export interface MemorySession {
  id: string;
  user_id: string;
  mode: 'pulang_aman' | 'tahan_freeze' | 'sos';
  status: 'active' | 'sos_triggered' | 'completed' | 'false_alarm';
  share_token: string;
  destination_name?: string;
  destination_lat?: number;
  destination_lng?: number;
  expected_arrival_at?: string;
  check_in_interval_minutes: number;
  last_check_in_at: string;
  next_check_in_at?: string;
  last_lat?: number;
  last_lng?: number;
  last_address?: string;
  last_location_at?: string;
  cancel_pin_hash?: string;
  cancel_pin_attempts?: number;
  cancel_pin_locked_until?: string;
  trigger_source?: string;
  created_at: string;
  ended_at?: string;
}

export interface MemoryReport {
  id: string;
  user_id: string | null;
  source_type: 'user_report' | 'news_extracted' | 'osm_seed';
  category: string;
  description: string;
  photo_storage_path: string | null;
  lat: number;
  lng: number;
  address_text?: string;
  ai_trust_score: number;
  ai_status: 'terverifikasi' | 'perlu_dicek' | 'diragukan';
  ai_urgency: string;
  ai_reason?: string;
  incident_hour?: number | null;
  news_source_url?: string;
  expires_at: string;
  created_at: string;
  reactions: Record<string, string>;
}

export interface MemoryTip {
  id: string;
  user_id: string;
  tip_type: string;
  title: string;
  content: string;
  lat?: number;
  lng?: number;
  time_window?: string;
  transport_mode?: string;
  is_anonymous: boolean;
  created_at: string;
  reactions: Record<string, string>;
}

export interface MemoryEvidence {
  id: string;
  session_id: string;
  user_id: string;
  media_type: 'audio' | 'photo';
  storage_path: string;
  chunk_index: number;
  duration_sec?: number;
  recorded_at: string;
}

export const memoryStore = {
  profiles: new Map<string, MemoryProfile>(),
  contacts: new Map<string, MemoryContact[]>(),
  sessions: new Map<string, MemorySession>(),
  reports: new Map<string, MemoryReport>(),
  tips: new Map<string, MemoryTip>(),
  evidence: new Map<string, MemoryEvidence[]>(),
  unlocks: new Map<string, string[]>(),

  getOrCreateProfile(userId: string): MemoryProfile {
    let p = this.profiles.get(userId);
    if (!p) {
      p = {
        id: userId,
        display_name: null,
        is_anonymous: true,
        secret_code_word: null,
        safe_plan: {},
        disguise_mode: false,
        disguise_app_name: 'Catatan',
        reputation_score: 50,
        points: 0,
        streak_count: 0,
        streak_last_date: null,
        streak_freeze_used_at: null,
        character_config: {
          name: 'Lumi',
          shape: 'round_lantern',
          color: '#FFE082',
          accessories: [],
          evolution_stage: 1,
        },
        consent_audio_recording: false,
        consent_ai_diary: false,
        habit_log: {},
      };
      this.profiles.set(userId, p);
    }
    return p;
  },

  hashPin,
  verifyPin,
};

/** PIN 4-12 digit mudah ditebak offline kalau hanya SHA-256, jadi pakai scrypt + salt acak. */
export function hashPin(pin: string): string {
  const salt = crypto.randomBytes(16).toString('hex');
  return `scrypt:${salt}:${crypto.scryptSync(pin, salt, 32).toString('hex')}`;
}

export function verifyPin(pin: string, stored: string): boolean {
  const parts = stored.split(':');
  // Hash lama (SHA-256 polos) dari sesi yang dibuat sebelum perubahan ini.
  const expected = parts.length === 3 ? parts[2] : stored;
  const actual =
    parts.length === 3
      ? crypto.scryptSync(pin, parts[1], 32).toString('hex')
      : crypto.createHash('sha256').update(pin).digest('hex');
  const a = Buffer.from(actual, 'hex');
  const b = Buffer.from(expected, 'hex');
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

export const MAX_PIN_ATTEMPTS = 5;

/**
 * Kunci PIN sementara, makin lama tiap ronde salah: 10 menit, 30 menit, lalu 60 menit.
 * Selama terkunci SOS tetap aktif (sesi tidak diubah), jadi pemaksa tidak bisa
 * mematikan SOS dengan menebak, dan pengguna yang lupa PIN tidak terjebak selamanya.
 */
export const PIN_LOCK_MINUTES = [10, 30, 60];

/** Sisa detik kunci; 0 kalau tidak terkunci. */
export function pinLockSecondsLeft(lockedUntil: string | null | undefined, now = Date.now()): number {
  if (!lockedUntil) return 0;
  const left = Math.ceil((new Date(lockedUntil).getTime() - now) / 1000);
  return left > 0 ? left : 0;
}

/**
 * Hitung status setelah satu PIN salah. `attempts` = total salah sebelumnya.
 * Tiap kelipatan MAX_PIN_ATTEMPTS memasang kunci sesuai ronde.
 */
export function afterWrongPin(attempts: number, now = Date.now()): { attempts: number; lockedUntil: string | null; lockMinutes: number } {
  const next = attempts + 1;
  if (next % MAX_PIN_ATTEMPTS !== 0) return { attempts: next, lockedUntil: null, lockMinutes: 0 };
  const round = next / MAX_PIN_ATTEMPTS - 1;
  const minutes = PIN_LOCK_MINUTES[Math.min(round, PIN_LOCK_MINUTES.length - 1)];
  return { attempts: next, lockedUntil: new Date(now + minutes * 60_000).toISOString(), lockMinutes: minutes };
}

export function pinLockedMessage(secondsLeft: number): string {
  const m = Math.max(1, Math.ceil(secondsLeft / 60));
  return `Terlalu banyak PIN salah. SOS tetap aktif. Coba lagi dalam ${m} menit.`;
}


/**
 * Dead-man switch di server. Batas check-in (Tahan-Freeze) atau perkiraan tiba (Pulang Aman)
 * yang lewat lebih dari SERVER_GRACE_MS tanpa jawaban dianggap darurat, walaupun app di HP
 * sudah dimatikan. Sesi yang lebih tua dari RESTORE_WINDOW_MS diabaikan (sisa tes lama).
 */
export const SERVER_GRACE_MS = 3 * 60_000;
export const RESTORE_WINDOW_MS = 12 * 60 * 60_000;

export function isOverdue(
  s: { status: string; mode: string; next_check_in_at?: string | null; expected_arrival_at?: string | null; created_at?: string | null },
  now = Date.now()
): boolean {
  if (s.status !== 'active') return false;
  if (s.created_at && now - Date.parse(s.created_at) > RESTORE_WINDOW_MS) return false;
  const deadline = s.mode === 'tahan_freeze' ? s.next_check_in_at : s.mode === 'pulang_aman' ? s.expected_arrival_at : null;
  if (!deadline) return false;
  return now > Date.parse(deadline) + SERVER_GRACE_MS;
}
