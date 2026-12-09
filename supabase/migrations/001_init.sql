-- ============================================================================
-- Lumi Backend: PostgreSQL + PostGIS Schema (Supabase)
-- Covers all features in lumi.pdf (Tier 1 - Tier 4, AI, Gamification, Directory)
-- ============================================================================

-- 1. Enable Extensions
CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 2. Profiles (1-minute onboarding, anonymous or light login)
CREATE TABLE IF NOT EXISTS public.profiles (
  id UUID PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  display_name TEXT,
  is_anonymous BOOLEAN NOT NULL DEFAULT TRUE,
  secret_code_word TEXT,
  safe_plan JSONB NOT NULL DEFAULT '{}'::jsonb,
  disguise_mode BOOLEAN NOT NULL DEFAULT FALSE,
  disguise_app_name TEXT DEFAULT 'Catatan',
  reputation_score INTEGER NOT NULL DEFAULT 50 CHECK (reputation_score BETWEEN 0 AND 100),
  points INTEGER NOT NULL DEFAULT 0 CHECK (points >= 0),
  streak_count INTEGER NOT NULL DEFAULT 0 CHECK (streak_count >= 0),
  streak_last_date DATE,
  streak_freeze_used_at DATE,
  character_config JSONB NOT NULL DEFAULT '{
    "name": "Lumi",
    "shape": "round_lantern",
    "color": "#FFE082",
    "accessories": [],
    "evolution_stage": 1
  }'::jsonb,
  consent_audio_recording BOOLEAN NOT NULL DEFAULT FALSE,
  consent_ai_diary BOOLEAN NOT NULL DEFAULT FALSE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 3. Emergency Contacts (1-3 contacts, "Penjaga")
CREATE TABLE IF NOT EXISTS public.emergency_contacts (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  name TEXT NOT NULL,
  phone TEXT NOT NULL,
  fcm_token TEXT,
  is_guardian BOOLEAN NOT NULL DEFAULT FALSE,
  allow_live_audio BOOLEAN NOT NULL DEFAULT FALSE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_contacts_user ON public.emergency_contacts(user_id);

-- 4. Safety Sessions (Pulang Aman, Mode Tahan-Freeze, SOS)
CREATE TABLE IF NOT EXISTS public.safety_sessions (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  mode TEXT NOT NULL CHECK (mode IN ('pulang_aman', 'tahan_freeze', 'sos')),
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'sos_triggered', 'completed', 'false_alarm')),
  share_token TEXT NOT NULL UNIQUE DEFAULT encode(gen_random_bytes(16), 'hex'),
  destination_name TEXT,
  destination_lat DOUBLE PRECISION,
  destination_lng DOUBLE PRECISION,
  expected_arrival_at TIMESTAMPTZ,
  check_in_interval_minutes INTEGER DEFAULT 20,
  last_check_in_at TIMESTAMPTZ DEFAULT NOW(),
  next_check_in_at TIMESTAMPTZ,
  last_lat DOUBLE PRECISION,
  last_lng DOUBLE PRECISION,
  last_address TEXT,
  last_location_at TIMESTAMPTZ,
  cancel_pin_hash TEXT,
  cancel_pin_locked_until TIMESTAMPTZ,
  trigger_source TEXT, -- 'shake', 'power_button', 'widget', 'dead_man_switch', 'secret_code', 'drop_detect', 'manual'
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  ended_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_sessions_user_status ON public.safety_sessions(user_id, status);
CREATE INDEX IF NOT EXISTS idx_sessions_share_token ON public.safety_sessions(share_token);

-- 5. Live Location History Points
CREATE TABLE IF NOT EXISTS public.location_points (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  session_id UUID NOT NULL REFERENCES public.safety_sessions(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  lat DOUBLE PRECISION NOT NULL,
  lng DOUBLE PRECISION NOT NULL,
  accuracy DOUBLE PRECISION,
  battery_level INTEGER,
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_loc_points_session ON public.location_points(session_id, recorded_at DESC);

-- 6. Evidence Recordings (5-10s audio chunks & photos)
CREATE TABLE IF NOT EXISTS public.evidence_recordings (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  session_id UUID NOT NULL REFERENCES public.safety_sessions(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  media_type TEXT NOT NULL DEFAULT 'audio' CHECK (media_type IN ('audio', 'photo')),
  storage_path TEXT NOT NULL,
  chunk_index INTEGER NOT NULL DEFAULT 0,
  duration_sec INTEGER,
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_evidence_session ON public.evidence_recordings(session_id, chunk_index);

-- 7. Incident Reports (Peta Keamanan + Feed Laporan Terverifikasi + Berita Lokal)
CREATE TABLE IF NOT EXISTS public.incident_reports (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID REFERENCES public.profiles(id) ON DELETE SET NULL,
  source_type TEXT NOT NULL DEFAULT 'user_report' CHECK (source_type IN ('user_report', 'news_extracted', 'osm_seed')),
  category TEXT NOT NULL CHECK (category IN ('begal', 'pelecehan', 'jalan_gelap', 'kecelakaan', 'banjir', 'lainnya')),
  description TEXT NOT NULL,
  photo_storage_path TEXT, -- NULL for 'pelecehan' (privacy rule)
  lat DOUBLE PRECISION NOT NULL,
  lng DOUBLE PRECISION NOT NULL,
  location GEOGRAPHY(POINT, 4326) GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(lng, lat), 4326)::geography) STORED,
  address_text TEXT,
  reporter_lat DOUBLE PRECISION,
  reporter_lng DOUBLE PRECISION,
  image_phash TEXT,
  ai_trust_score INTEGER NOT NULL DEFAULT 50 CHECK (ai_trust_score BETWEEN 0 AND 100),
  ai_status TEXT NOT NULL DEFAULT 'perlu_dicek' CHECK (ai_status IN ('terverifikasi', 'perlu_dicek', 'diragukan')),
  ai_urgency TEXT NOT NULL DEFAULT 'sedang' CHECK (ai_urgency IN ('rendah', 'sedang', 'tinggi', 'kritis')),
  ai_reason TEXT,
  news_source_url TEXT,
  incident_hour INTEGER CHECK (incident_hour BETWEEN 0 AND 23),
  expires_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '72 hours'),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_reports_geo ON public.incident_reports USING GIST(location);
CREATE INDEX IF NOT EXISTS idx_reports_status_expires ON public.incident_reports(ai_status, expires_at);

-- 8. Structured Reactions on Reports (No free-text comments)
CREATE TABLE IF NOT EXISTS public.report_reactions (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  report_id UUID NOT NULL REFERENCES public.incident_reports(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  reaction TEXT NOT NULL CHECK (reaction IN ('saya_juga_lihat', 'sudah_aman', 'info_keliru', 'hati_hati_ya', 'laporkan_konten')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE(report_id, user_id)
);

-- 9. Community Tips ("Bagikan Info" - Structured Templates)
CREATE TABLE IF NOT EXISTS public.community_tips (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  tip_type TEXT NOT NULL CHECK (tip_type IN ('rute_aman', 'titik_waspada', 'peringatan_situasi', 'tips_bertahan', 'pengalaman_anonim')),
  title TEXT NOT NULL,
  content TEXT NOT NULL,
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  location GEOGRAPHY(POINT, 4326) GENERATED ALWAYS AS (
    CASE WHEN lat IS NOT NULL AND lng IS NOT NULL
      THEN ST_SetSRID(ST_MakePoint(lng, lat), 4326)::geography
      ELSE NULL
    END
  ) STORED,
  end_lat DOUBLE PRECISION,
  end_lng DOUBLE PRECISION,
  time_window TEXT,
  transport_mode TEXT,
  is_anonymous BOOLEAN NOT NULL DEFAULT TRUE,
  ai_filtered_ok BOOLEAN NOT NULL DEFAULT TRUE,
  expires_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_tips_geo ON public.community_tips USING GIST(location);

CREATE TABLE IF NOT EXISTS public.tip_reactions (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tip_id UUID NOT NULL REFERENCES public.community_tips(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  reaction TEXT NOT NULL CHECK (reaction IN ('berguna', 'simpan_rute', 'sudah_aman', 'info_keliru')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE(tip_id, user_id)
);

-- 10. Cached Emergency Directory (OSM Overpass + Official Services)
CREATE TABLE IF NOT EXISTS public.emergency_directory (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  name TEXT NOT NULL,
  category TEXT NOT NULL CHECK (category IN ('polsek', 'damkar', 'rs_igd', 'rsj', 'satgas', 'konselor', 'hotline')),
  phone TEXT,
  address TEXT,
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  location GEOGRAPHY(POINT, 4326) GENERATED ALWAYS AS (
    CASE WHEN lat IS NOT NULL AND lng IS NOT NULL
      THEN ST_SetSRID(ST_MakePoint(lng, lat), 4326)::geography
      ELSE NULL
    END
  ) STORED,
  source TEXT NOT NULL DEFAULT 'osm',
  metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_directory_geo ON public.emergency_directory USING GIST(location);

-- 11. Character Accessories Shop
CREATE TABLE IF NOT EXISTS public.character_accessories (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  slot TEXT NOT NULL CHECK (slot IN ('hat', 'scarf', 'glasses', 'aura', 'theme')),
  cost_points INTEGER NOT NULL DEFAULT 50,
  min_streak INTEGER NOT NULL DEFAULT 0,
  asset_key TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS public.user_unlocks (
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  accessory_id TEXT NOT NULL REFERENCES public.character_accessories(id) ON DELETE CASCADE,
  unlocked_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (user_id, accessory_id)
);

-- Seed default accessories
INSERT INTO public.character_accessories (id, name, slot, cost_points, min_streak, asset_key) VALUES
  ('scarf_pastel', 'Syal Pastel Hangat', 'scarf', 30, 3, 'acc_scarf_pastel'),
  ('hat_beret', 'Topi Baret Lumi', 'hat', 50, 7, 'acc_hat_beret'),
  ('glasses_round', 'Kacamata Bulat', 'glasses', 40, 5, 'acc_glasses_round'),
  ('aura_firefly', 'Cahaya Kunang-kunang', 'aura', 100, 14, 'acc_aura_firefly')
ON CONFLICT (id) DO NOTHING;

-- ============================================================================
-- PostGIS RPC Functions
-- ============================================================================

-- A. Get verified/pending reports nearby
CREATE OR REPLACE FUNCTION public.get_reports_nearby(
  p_lat DOUBLE PRECISION,
  p_lng DOUBLE PRECISION,
  p_radius_m INTEGER DEFAULT 2000,
  p_category TEXT DEFAULT NULL,
  p_time_filter TEXT DEFAULT 'all' -- 'all', 'day', 'night'
)
RETURNS TABLE (
  id UUID,
  source_type TEXT,
  category TEXT,
  description TEXT,
  photo_storage_path TEXT,
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  address_text TEXT,
  ai_trust_score INTEGER,
  ai_status TEXT,
  ai_urgency TEXT,
  incident_hour INTEGER,
  distance_m DOUBLE PRECISION,
  expires_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ
) LANGUAGE sql STABLE AS $$
  SELECT
    r.id, r.source_type, r.category, r.description, r.photo_storage_path,
    r.lat, r.lng, r.address_text, r.ai_trust_score, r.ai_status, r.ai_urgency,
    r.incident_hour,
    ST_Distance(r.location, ST_SetSRID(ST_MakePoint(p_lng, p_lat), 4326)::geography) AS distance_m,
    r.expires_at, r.created_at
  FROM public.incident_reports r
  WHERE r.ai_status IN ('terverifikasi', 'perlu_dicek')
    AND r.expires_at > NOW()
    AND ST_DWithin(r.location, ST_SetSRID(ST_MakePoint(p_lng, p_lat), 4326)::geography, p_radius_m)
    AND (p_category IS NULL OR r.category = p_category)
    AND (
      p_time_filter = 'all'
      OR (p_time_filter = 'night' AND (r.incident_hour >= 18 OR r.incident_hour < 6))
      OR (p_time_filter = 'day' AND r.incident_hour >= 6 AND r.incident_hour < 18)
    )
  ORDER BY r.created_at DESC
  LIMIT 100;
$$;

-- B. Check how many hazard points intersect a route GeoJSON LineString
CREATE OR REPLACE FUNCTION public.check_route_risk(
  p_route_geojson TEXT,
  p_buffer_m INTEGER DEFAULT 150
)
RETURNS TABLE (
  report_id UUID,
  category TEXT,
  ai_urgency TEXT,
  ai_trust_score INTEGER,
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  address_text TEXT
) LANGUAGE sql STABLE AS $$
  SELECT
    r.id, r.category, r.ai_urgency, r.ai_trust_score, r.lat, r.lng, r.address_text
  FROM public.incident_reports r
  WHERE r.ai_status IN ('terverifikasi', 'perlu_dicek')
    AND r.expires_at > NOW()
    AND ST_DWithin(
      r.location,
      ST_GeomFromGeoJSON(p_route_geojson)::geography,
      p_buffer_m
    );
$$;

-- C. Get nearby emergency directory places
CREATE OR REPLACE FUNCTION public.get_directory_nearby(
  p_lat DOUBLE PRECISION,
  p_lng DOUBLE PRECISION,
  p_radius_m INTEGER DEFAULT 5000,
  p_category TEXT DEFAULT NULL
)
RETURNS TABLE (
  id UUID,
  name TEXT,
  category TEXT,
  phone TEXT,
  address TEXT,
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  distance_m DOUBLE PRECISION
) LANGUAGE sql STABLE AS $$
  SELECT
    d.id, d.name, d.category, d.phone, d.address, d.lat, d.lng,
    ST_Distance(d.location, ST_SetSRID(ST_MakePoint(p_lng, p_lat), 4326)::geography) AS distance_m
  FROM public.emergency_directory d
  WHERE d.location IS NOT NULL
    AND ST_DWithin(d.location, ST_SetSRID(ST_MakePoint(p_lng, p_lat), 4326)::geography, p_radius_m)
    AND (p_category IS NULL OR d.category = p_category)
  ORDER BY distance_m ASC
  LIMIT 50;
$$;

-- ============================================================================
-- Row Level Security (RLS)
-- ============================================================================
ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.emergency_contacts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.safety_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.location_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.evidence_recordings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.incident_reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.report_reactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.community_tips ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.tip_reactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.emergency_directory ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.character_accessories ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_unlocks ENABLE ROW LEVEL SECURITY;

-- Profiles: users only read/write their own profile
CREATE POLICY "profiles_own" ON public.profiles
  FOR ALL USING (auth.uid() = id) WITH CHECK (auth.uid() = id);

-- Contacts: users only manage their own contacts
CREATE POLICY "contacts_own" ON public.emergency_contacts
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

-- Sessions, location points, evidence: owner only (web link uses backend service role with share_token)
CREATE POLICY "sessions_own" ON public.safety_sessions
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE POLICY "loc_points_own" ON public.location_points
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE POLICY "evidence_own" ON public.evidence_recordings
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

-- Incident reports & tips: authenticated users can read valid ones, insert own
CREATE POLICY "reports_read_public" ON public.incident_reports
  FOR SELECT USING (ai_status IN ('terverifikasi', 'perlu_dicek') OR auth.uid() = user_id);

CREATE POLICY "reports_insert_own" ON public.incident_reports
  FOR INSERT WITH CHECK (auth.uid() = user_id);

CREATE POLICY "tips_read_public" ON public.community_tips
  FOR SELECT USING (ai_filtered_ok = TRUE OR auth.uid() = user_id);

CREATE POLICY "tips_insert_own" ON public.community_tips
  FOR INSERT WITH CHECK (auth.uid() = user_id);

-- Structured reactions: read all, insert/update own
CREATE POLICY "report_reactions_read" ON public.report_reactions
  FOR SELECT USING (TRUE);

CREATE POLICY "report_reactions_own" ON public.report_reactions
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE POLICY "tip_reactions_read" ON public.tip_reactions
  FOR SELECT USING (TRUE);

CREATE POLICY "tip_reactions_own" ON public.tip_reactions
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

-- Directory & Shop accessories: public read-only (written by backend service role)
CREATE POLICY "directory_public_read" ON public.emergency_directory
  FOR SELECT USING (TRUE);

CREATE POLICY "accessories_public_read" ON public.character_accessories
  FOR SELECT USING (TRUE);

-- User unlocks: owner only
CREATE POLICY "user_unlocks_own" ON public.user_unlocks
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

-- Storage buckets (run via Supabase dashboard or SQL if storage schema is active)
INSERT INTO storage.buckets (id, name, public) VALUES ('lumi-evidence', 'lumi-evidence', false)
ON CONFLICT (id) DO NOTHING;

INSERT INTO storage.buckets (id, name, public) VALUES ('lumi-reports', 'lumi-reports', false)
ON CONFLICT (id) DO NOTHING;
