-- Migration 002: Tambah kolom kunci PIN sementara untuk Mode Tahan-Freeze
ALTER TABLE public.safety_sessions
ADD COLUMN IF NOT EXISTS cancel_pin_locked_until TIMESTAMPTZ;
