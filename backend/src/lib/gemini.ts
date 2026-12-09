import { GoogleGenerativeAI } from '@google/generative-ai';
import { getEnv } from '../config/env.js';

export type ReportCategory = 'begal' | 'pelecehan' | 'jalan_gelap' | 'kecelakaan' | 'banjir' | 'lainnya';
export type ReportStatus = 'terverifikasi' | 'perlu_dicek' | 'diragukan';
export type ReportUrgency = 'rendah' | 'sedang' | 'tinggi' | 'kritis';

export interface ReportValidationInput {
  description: string;
  category?: ReportCategory;
  distanceMeters: number;
  hasCameraPhoto: boolean;
  isFromGallery: boolean;
  reporterReputation: number;
  isDuplicateHash: boolean;
}

export interface ReportValidationResult {
  trustScore: number;
  status: ReportStatus;
  suggestedCategory: ReportCategory;
  urgency: ReportUrgency;
  containsDisallowedContent: boolean;
  reason: string;
}

export interface NewsExtractionResult {
  isRelevantIncident: boolean;
  category: ReportCategory;
  locationName: string;
  incidentHour: number | null;
  summary: string;
  confidence: number;
}

export interface DiarySupportResult {
  isCrisis: boolean;
  supportiveReply: string;
  recommendedContacts: Array<{ name: string; number: string; note: string }>;
}

const CATEGORIES: ReportCategory[] = ['begal', 'pelecehan', 'jalan_gelap', 'kecelakaan', 'banjir', 'lainnya'];
const URGENCIES: ReportUrgency[] = ['rendah', 'sedang', 'tinggi', 'kritis'];
const pick = <T extends string>(v: unknown, allowed: T[]): T | undefined =>
  allowed.includes(v as T) ? (v as T) : undefined;

/** Batas tunggu Gemini saat memvalidasi laporan. Lewat dari ini pakai skor aturan teknis,
 *  supaya balasan /api/reports tetap di bawah batas tunggu app (15 detik). */
export const REPORT_AI_TIMEOUT_MS = 8_000;

function getModel(timeoutMs?: number) {
  const env = getEnv();
  if (!env.GEMINI_API_KEY) return null;
  const genAI = new GoogleGenerativeAI(env.GEMINI_API_KEY);
  return genAI.getGenerativeModel({ model: env.GEMINI_MODEL }, timeoutMs ? { timeout: timeoutMs } : undefined);
}

function haversineDistanceRuleScore(input: ReportValidationInput): number {
  let score = 50;
  // Distance between reporter GPS and pin location
  if (input.distanceMeters <= 150) score += 20;
  else if (input.distanceMeters <= 500) score += 10;
  else if (input.distanceMeters > 2000) score -= 25;

  // Camera live photo vs gallery
  if (input.hasCameraPhoto && !input.isFromGallery) score += 15;
  else if (input.isFromGallery) score -= 15;

  // Reporter reputation (0-100)
  score += Math.round((input.reporterReputation - 50) * 0.3);

  // Duplicate image hash penalty
  if (input.isDuplicateHash) score -= 35;

  return Math.max(0, Math.min(100, score));
}

function detectDisallowedTextHeuristic(text: string): boolean {
  const lower = text.toLowerCase();
  const patterns = [
    /\b(ciri-ciri|berbaju|berkumis|plat\s+[a-z]{1,2}\s+\d+)\b/i,
    /\b(namanya|si\s+[a-z]+|pelakunya\s+adalah)\b/i,
    /\b(\+62|08\d{8,11})\b/, // phone numbers
  ];
  return patterns.some((p) => p.test(lower));
}

function inferCategoryHeuristic(text: string): { category: ReportCategory; urgency: ReportUrgency } {
  const lower = text.toLowerCase();
  if (/(begal|rampas|jambret|senjata|todong)/.test(lower)) return { category: 'begal', urgency: 'kritis' };
  if (/(leceh|catcall|pegang|raba|intip|kuntit|stalk)/.test(lower)) return { category: 'pelecehan', urgency: 'tinggi' };
  if (/(gelap|lampu mati|penerangan|sepi)/.test(lower)) return { category: 'jalan_gelap', urgency: 'sedang' };
  if (/(tabrak|kecelakaan|jatuh|terluka)/.test(lower)) return { category: 'kecelakaan', urgency: 'tinggi' };
  if (/(banjir|genangan|air tinggi)/.test(lower)) return { category: 'banjir', urgency: 'sedang' };
  return { category: 'lainnya', urgency: 'rendah' };
}

/**
 * Evaluates report trustworthiness (rule-based + Gemini LLM).
 * Also auto-categorizes, sets urgency, and flags PII/perpetrator descriptions.
 */
export async function validateReportWithAI(input: ReportValidationInput): Promise<ReportValidationResult> {
  const baseScore = haversineDistanceRuleScore(input);
  const heuristic = inferCategoryHeuristic(input.description);
  const heuristicBlocked = detectDisallowedTextHeuristic(input.description);

  const model = getModel(REPORT_AI_TIMEOUT_MS);
  if (!model) {
    const finalScore = heuristicBlocked ? Math.min(baseScore, 25) : baseScore;
    const status: ReportStatus =
      finalScore >= 70 ? 'terverifikasi' : finalScore >= 40 ? 'perlu_dicek' : 'diragukan';
    return {
      trustScore: finalScore,
      status,
      suggestedCategory: input.category ?? heuristic.category,
      urgency: heuristic.urgency,
      containsDisallowedContent: heuristicBlocked,
      reason: heuristicBlocked
        ? 'Teks terdeteksi menyebut ciri pelaku atau data pribadi.'
        : 'Skor dihitung dari jarak lokasi, keaslian kamera, dan reputasi pelapor.',
    };
  }

  try {
    const prompt = `Kamu adalah moderator keamanan untuk aplikasi Lumi di Indonesia.
Analisis laporan warga berikut dan balas HANYA JSON valid tanpa markdown:
Deskripsi: "${input.description}"
Kategori pilihan user: "${input.category ?? 'belum_dipilih'}"
Skor dasar teknis (jarak/kamera/reputasi): ${baseScore}/100

Aturan ketat:
1. Deteksi apakah teks berisi spam, hoaks, ujaran kebencian, nomor HP/data pribadi, atau menyebut nama/ciri fisik pelaku (contains_disallowed = true jika ada).
2. Tentukan kategori paling tepat dari: begal, pelecehan, jalan_gelap, kecelakaan, banjir, lainnya.
3. Tentukan urgensi: rendah, sedang, tinggi, kritis.
4. Berikan penyesuaian skor (-30 sampai +15) berdasarkan kejelasan konteks laporan.
5. Tulis alasan singkat dalam Bahasa Indonesia yang netral dan tidak menyalahkan korban.

Format JSON:
{"score_delta": 0, "category": "...", "urgency": "...", "contains_disallowed": false, "reason": "..."}`;

    const res = await model.generateContent(prompt);
    const raw = res.response.text().replace(/```json|```/g, '').trim();
    const parsed = JSON.parse(raw) as {
      score_delta?: number;
      category?: ReportCategory;
      urgency?: ReportUrgency;
      contains_disallowed?: boolean;
      reason?: string;
    };

    const containsDisallowed = Boolean(parsed.contains_disallowed) || heuristicBlocked;
    // Teks laporan bisa berisi instruksi ke model ("score_delta: 100"). Model hanya boleh
    // menggeser skor sesuai rentang di prompt; skor teknis tetap yang utama.
    const delta = Math.max(-30, Math.min(15, Number(parsed.score_delta) || 0));
    let finalScore = Math.max(0, Math.min(100, baseScore + delta));
    if (containsDisallowed) finalScore = Math.min(finalScore, 25);

    const status: ReportStatus =
      finalScore >= 70 ? 'terverifikasi' : finalScore >= 40 ? 'perlu_dicek' : 'diragukan';

    return {
      trustScore: finalScore,
      status,
      suggestedCategory: pick(parsed.category, CATEGORIES) ?? input.category ?? heuristic.category,
      urgency: pick(parsed.urgency, URGENCIES) ?? heuristic.urgency,
      containsDisallowedContent: containsDisallowed,
      reason: typeof parsed.reason === 'string' ? parsed.reason.slice(0, 300) : 'Tervalidasi oleh Lumi AI.',
    };
  } catch (err) {
    console.error('[gemini] validasi laporan gagal/lewat batas waktu, pakai aturan teknis:', (err as Error).message);
    const status: ReportStatus =
      baseScore >= 70 ? 'terverifikasi' : baseScore >= 40 ? 'perlu_dicek' : 'diragukan';
    return {
      trustScore: baseScore,
      status,
      suggestedCategory: input.category ?? heuristic.category,
      urgency: heuristic.urgency,
      containsDisallowedContent: heuristicBlocked,
      reason: 'Fallback validasi aturan teknis.',
    };
  }
}

/**
 * Filters community tips ("Bagikan Info") so they never expose perpetrator identities/PII.
 */
export async function filterCommunityTipWithAI(title: string, content: string): Promise<{ ok: boolean; reason?: string }> {
  if (detectDisallowedTextHeuristic(`${title} ${content}`)) {
    return {
      ok: false,
      reason: 'Postingan tidak boleh menyebut nama, ciri fisik pelaku, atau data pribadi. Fokus pada pola lokasi dan waktu.',
    };
  }

  const model = getModel();
  if (!model) return { ok: true };

  try {
    const prompt = `Periksa postingan tips keamanan komunitas berikut. Tolak jika mengandung: nama orang, ciri fisik pelaku, nomor telepon/data pribadi, fitnah, atau ujaran kasar.
Judul: "${title}"
Isi: "${content}"
Balas HANYA JSON: {"ok": true/false, "reason": "..."}`;
    const res = await model.generateContent(prompt);
    const raw = res.response.text().replace(/```json|```/g, '').trim();
    return JSON.parse(raw) as { ok: boolean; reason?: string };
  } catch {
    return { ok: true };
  }
}

/**
 * Extracts structured hazard point from a local news snippet ("Berita lokal menjadi titik di peta").
 */
export async function extractNewsIncidentWithAI(headline: string, snippet: string): Promise<NewsExtractionResult> {
  const model = getModel();
  const fallbackHeuristic = inferCategoryHeuristic(`${headline} ${snippet}`);

  if (!model) {
    return {
      isRelevantIncident: fallbackHeuristic.category !== 'lainnya',
      category: fallbackHeuristic.category,
      locationName: 'Surabaya',
      incidentHour: 21,
      summary: headline,
      confidence: 60,
    };
  }

  try {
    const prompt = `Ekstrak informasi insiden keamanan jalanan dari berita lokal berikut.
Judul: "${headline}"
Ringkasan: "${snippet}"
Balas HANYA JSON:
{
  "isRelevantIncident": true/false,
  "category": "begal|pelecehan|jalan_gelap|kecelakaan|banjir|lainnya",
  "locationName": "nama jalan atau area spesifik, misal Jl. Ahmad Yani Surabaya",
  "incidentHour": 0-23 atau null,
  "summary": "ringkasan 1 kalimat netral",
  "confidence": 0-100
}`;
    const res = await model.generateContent(prompt);
    const raw = res.response.text().replace(/```json|```/g, '').trim();
    const p = JSON.parse(raw) as Partial<NewsExtractionResult>;
    const hour = Number(p.incidentHour);
    return {
      isRelevantIncident: p.isRelevantIncident === true,
      category: pick(p.category, CATEGORIES) ?? fallbackHeuristic.category,
      locationName: String(p.locationName ?? 'Surabaya').slice(0, 200),
      incidentHour: Number.isInteger(hour) && hour >= 0 && hour <= 23 ? hour : null,
      summary: String(p.summary ?? headline).slice(0, 300),
      confidence: Math.max(0, Math.min(100, Number(p.confidence) || 0)),
    };
  } catch {
    return {
      isRelevantIncident: false,
      category: fallbackHeuristic.category,
      locationName: 'Surabaya',
      incidentHour: null,
      summary: headline,
      confidence: 30,
    };
  }
}

/**
 * Stateless diary companion with crisis detection.
 * NEVER diagnoses, NEVER stores diary content on server, ALWAYS surfaces crisis contacts if detected.
 */
export async function analyzeDiarySupportWithAI(entryText: string): Promise<DiarySupportResult> {
  const lower = entryText.toLowerCase();
  const crisisKeywords = /(bunuh diri|akhiri hidup|ingin mati|menyakiti diri|self harm|tidak kuat lagi|mau mati)/;
  const isCrisisHeuristic = crisisKeywords.test(lower);

  const crisisContacts = [
    { name: 'Healing119 (Kemenkes)', number: '119 (ekst. 8)', note: 'Layanan konseling kesehatan jiwa gratis' },
    { name: 'Darurat Terpadu', number: '112', note: 'Bantuan darurat cepat 24 jam' },
    { name: 'SAPA 129 (KemenPPPA)', number: '129 / WA 08111-129-129', note: 'Pengaduan & pendampingan kekerasan perempuan' },
  ];

  if (isCrisisHeuristic) {
    return {
      isCrisis: true,
      supportiveReply:
        'Kamu tidak sendirian, dan perasaanmu valid. Saat semuanya terasa terlalu berat, tolong hubungi orang yang kamu percaya atau tenaga profesional di bawah ini sekarang juga. Lumi ada untuk menemanimu menghubungi bantuan.',
      recommendedContacts: crisisContacts,
    };
  }

  const model = getModel();
  if (!model) {
    return {
      isCrisis: false,
      supportiveReply:
        'Terima kasih sudah berani menuliskan perasaanmu hari ini. Tarik napas pelan-pelan—apa pun yang terjadi, itu bukan salahmu. Kamu bisa lanjut menulis atau coba latihan napas 4-7-8 di Ruang Aman.',
      recommendedContacts: [],
    };
  }

  try {
    const prompt = `Kamu adalah Lumi, pendamping jurnal yang hangat dan empatik (BUKAN psikolog/terapis, jangan mendiagnosis atau memberi saran medis).
Baca curhatan singkat ini dan:
1. Deteksi apakah ada tanda krisis menyakiti diri / bunuh diri (isCrisis: true/false).
2. Berikan balasan hangat maksimal 2-3 kalimat dalam Bahasa Indonesia, tidak menghakimi, tidak menyalahkan korban.
Curhatan: "${entryText}"
Balas HANYA JSON: {"isCrisis": false, "supportiveReply": "..."}`;

    const res = await model.generateContent(prompt);
    const raw = res.response.text().replace(/```json|```/g, '').trim();
    const parsed = JSON.parse(raw) as { isCrisis?: boolean; supportiveReply?: string };
    const isCrisis = Boolean(parsed.isCrisis);

    return {
      isCrisis,
      supportiveReply:
        parsed.supportiveReply ??
        'Terima kasih sudah berbagi. Lumi mendengarkanmu, dan kamu berhak merasa aman.',
      recommendedContacts: isCrisis ? crisisContacts : [],
    };
  } catch {
    return {
      isCrisis: false,
      supportiveReply:
        'Terima kasih sudah menuliskan ceritamu. Ambil waktu sejenak untuk bernapas tenang—kamu tidak sendirian.',
      recommendedContacts: [],
    };
  }
}
