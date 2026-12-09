-- ============================================================================
-- 003: Kunci PIN sementara
--
-- Sebelumnya 5x PIN salah mengunci sesi SELAMANYA: pengguna yang lupa PIN terjebak
-- di layar SOS dan hanya bisa dipulihkan manual di database. Sekarang tiap 5x salah
-- mengunci sementara (10 menit, lalu 30, lalu 60). SOS tetap aktif selama terkunci.
-- Jalankan sekali di Supabase: SQL Editor -> tempel -> Run.
-- ============================================================================
ALTER TABLE public.safety_sessions
  ADD COLUMN IF NOT EXISTS cancel_pin_locked_until TIMESTAMPTZ;
