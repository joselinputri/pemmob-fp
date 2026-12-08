-- ============================================================================
-- 002: Pengerasan keamanan
--
-- App Flutter memegang anon key + JWT pengguna, jadi siapa pun bisa memanggil
-- PostgREST Supabase langsung, melewati backend. Policy di 001 memberi hak
-- tulis ke kolom yang seharusnya hanya diisi backend:
--   * incident_reports: insert dengan ai_status 'terverifikasi' & skor bebas
--     (melewati validasi AI, bisa mengisi peta dengan laporan palsu)
--   * community_tips: insert dengan ai_filtered_ok = true (melewati filter)
--   * profiles: update points, reputation_score (reputasi menaikkan skor laporan)
--   * user_unlocks: buka aksesori tanpa poin
--   * safety_sessions: baca cancel_pin_hash, ubah status sesi
-- Backend memakai service role (melewati RLS), jadi app tidak butuh hak tulis
-- apa pun. Policy tulis dihapus; baca dibatasi ke data milik sendiri.
-- ============================================================================

-- Kolom baru yang dipakai backend
ALTER TABLE public.safety_sessions ADD COLUMN IF NOT EXISTS cancel_pin_attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE public.profiles ADD COLUMN IF NOT EXISTS habit_log JSONB NOT NULL DEFAULT '{}'::jsonb;

-- Profiles: hanya baca milik sendiri
DROP POLICY IF EXISTS "profiles_own" ON public.profiles;
CREATE POLICY "profiles_read_own" ON public.profiles
  FOR SELECT USING (auth.uid() = id);

-- Kontak: hanya baca milik sendiri (tulis lewat backend /api/onboarding)
DROP POLICY IF EXISTS "contacts_own" ON public.emergency_contacts;
CREATE POLICY "contacts_read_own" ON public.emergency_contacts
  FOR SELECT USING (auth.uid() = user_id);

-- Sesi, titik lokasi, bukti: tidak ada akses langsung sama sekali.
-- (Sesi menyimpan cancel_pin_hash; link pantau memakai backend + share_token.)
DROP POLICY IF EXISTS "sessions_own" ON public.safety_sessions;
DROP POLICY IF EXISTS "loc_points_own" ON public.location_points;
DROP POLICY IF EXISTS "evidence_own" ON public.evidence_recordings;

-- Laporan & tips: tulis hanya lewat backend.
DROP POLICY IF EXISTS "reports_insert_own" ON public.incident_reports;
DROP POLICY IF EXISTS "tips_insert_own" ON public.community_tips;

-- Reaksi: baca semua; tulis lewat backend.
DROP POLICY IF EXISTS "report_reactions_own" ON public.report_reactions;
DROP POLICY IF EXISTS "tip_reactions_own" ON public.tip_reactions;

-- Unlock aksesori: hanya baca milik sendiri (beli lewat backend yang cek poin).
DROP POLICY IF EXISTS "user_unlocks_own" ON public.user_unlocks;
CREATE POLICY "user_unlocks_read_own" ON public.user_unlocks
  FOR SELECT USING (auth.uid() = user_id);

-- Laporan & tips: app membacanya lewat backend (/api/reports/nearby, /api/tips),
-- jadi baca langsung juga ditutup. Ini mencegah koordinat & hash foto pelapor
-- (reporter_lat/lng, image_phash) terbaca lewat PostgREST.
DROP POLICY IF EXISTS "reports_read_public" ON public.incident_reports;
DROP POLICY IF EXISTS "tips_read_public" ON public.community_tips;
