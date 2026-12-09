package id.its.lumi.widgets

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import id.its.lumi.core.C
import id.its.lumi.core.Fonts
import id.its.lumi.core.Ic
import id.its.lumi.core.dp
import id.its.lumi.core.motionOn
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

fun parseColorOr(hex: String, fallback: Int = C.BUTTER): Int = runCatching { Color.parseColor(hex) }.getOrDefault(fallback)

/** Lerp warna ARGB sederhana. */
fun blend(a: Int, b: Int, t: Float): Int {
    fun ch(s: Int) = ((a shr s and 0xFF) + ((b shr s and 0xFF) - (a shr s and 0xFF)) * t).toInt() and 0xFF
    return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

enum class Mood { CALM, HAPPY, SLEEPY }

/** Karakter yang bisa dipilih di Profil. id sama dengan enum `shape` di backend. */
data class CharacterKind(val id: String, val name: String, val defaultColor: String, val blurb: String)

val CHARACTERS = listOf(
    CharacterKind("round_lantern", "Lumi", "#FFE08A", "Lentera bulat yang setia menemani."),
    CharacterKind("tall_lantern", "Nyala", "#FFD3BA", "Lentera jangkung, kalem dan teliti."),
    CharacterKind("star_lantern", "Bintang", "#FFE9A8", "Bintang kecil yang selalu bersinar."),
    CharacterKind("surabaya_shark_buddy", "Suro", "#BFD9F2", "Hiu mungil, sahabat dari Surabaya."),
    CharacterKind("cloud_buddy", "Awan", "#EEEBFB", "Awan lembut yang menenangkan."),
)

/** Aksesori: satu per slot. minStreak = terbuka setelah streak kebiasaan aman sekian hari. */
data class Accessory(val id: String, val name: String, val slot: String, val minStreak: Int)

val ACCESSORIES = listOf(
    Accessory("bow_ribbon", "Pita", "head", 0),
    Accessory("leaf_sprout", "Tunas", "head", 0),
    Accessory("hat_beret", "Baret", "head", 7),
    Accessory("glasses_round", "Kacamata", "face", 5),
    Accessory("scarf_pastel", "Syal", "neck", 3),
    Accessory("aura_firefly", "Kunang-kunang", "aura", 14),
)

/** Titik acuan wajah dan aksesori untuk tiap bentuk (koordinat 0-100). */
private class Rig(val eyeY: Float, val eyeDx: Float, val cheekY: Float, val cheekDx: Float, val mouthY: Float,
                  val headX: Float, val headY: Float, val neckY: Float, val neckW: Float, val limbs: Boolean)

private fun rigOf(shape: String) = when (shape) {
    "tall_lantern" -> Rig(52f, 8f, 60f, 15f, 59f, 50f, 17f, 74f, 40f, true)
    "star_lantern" -> Rig(58f, 7f, 65f, 14f, 64.5f, 50f, 24f, 74f, 30f, false)
    "surabaya_shark_buddy" -> Rig(58f, 11f, 66f, 19f, 66f, 36f, 40f, 76f, 56f, true)
    "cloud_buddy" -> Rig(63f, 9f, 70f, 17f, 69f, 50f, 33f, 80f, 44f, true)
    else -> Rig(57.8f, 11f, 66.75f, 19f, 66f, 50f, 25f, 80f, 54f, true)
}

/**
 * Karakter Lumi dan teman-temannya. Digambar dengan kode, jadi warna, bentuk,
 * dan aksesori pilihan pengguna langsung terpakai di semua layar.
 * Gerak: mengambang pelan, berkedip, memantul + berkilau saat diketuk, "z" saat tidur.
 * Semua gerak berhenti kalau animasi sistem dimatikan. Tidak dipakai di layar SOS.
 */
class LumiMascotView(
    ctx: Context,
    var bodyColor: Int = C.BUTTER,
    var stage: Int = 1,
    var mood: Mood = Mood.CALM,
    var shape: String = "round_lantern",
    var accessories: List<String> = emptyList(),
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val born = SystemClock.uptimeMillis()
    private var hopStart = -10_000L

    init {
        contentDescription = "Karakter " + (CHARACTERS.firstOrNull { it.id == shape }?.name ?: "Lumi")
        setOnClickListener { hop() }
    }

    /** Memantul + berkilau (dipakai juga saat pengguna mengganti pilihan di kustomisasi). */
    fun hop() {
        hopStart = SystemClock.uptimeMillis()
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val t = (now - born) / 1000f
        val live = motionOn()
        val u = min(width, height) / 100f
        val rig = rigOf(shape)
        c.save()
        c.translate((width - 100 * u) / 2f, (height - 100 * u) / 2f)
        c.scale(u, u)

        val hp = ((now - hopStart) / 520f).coerceIn(0f, 1f)
        val hop = if (hp < 1f) sin(OvershootInterpolator(1.6f).getInterpolation(hp) * PI.toFloat()) * 9f else 0f
        val bob = if (live) sin(t * 2f * PI.toFloat() / 3.2f) * 1.6f else 0f
        val squash = if (live) 1f + sin(t * 2f * PI.toFloat() / 3.2f + 1.2f) * 0.012f else 1f
        val happy = mood == Mood.HAPPY || hp < 1f

        p.shader = null
        p.color = 0x1A1C2A36
        val sh = 1f - (hop + abs(bob)) / 30f
        c.drawOval(RectF(50 - 20 * sh, 93f, 50 + 20 * sh, 97f), p)

        c.translate(0f, -hop - bob)
        c.scale(1f / squash, squash, 50f, 92f)

        val glowR = 40f + stage.coerceIn(1, 4) * 3.5f
        p.shader = RadialGradient(50f, 60f, glowR, (bodyColor and 0x00FFFFFF) or 0x66000000, bodyColor and 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(50f, 60f, glowR, p)
        p.shader = null

        if (ACC_AURA in accessories) aura(c, t, live)

        // Bayangan tubuh: lentera ke arah kuning tua; hiu dan awan ke arah biru supaya tidak kusam.
        val deep = when (shape) {
            "round_lantern", "star_lantern" -> blend(bodyColor, C.BUTTER_DEEP, 0.75f)
            "tall_lantern" -> blend(bodyColor, C.BUTTER_DEEP, 0.35f)
            else -> blend(bodyColor, 0xFF3D6A91.toInt(), 0.35f)
        }
        val limbColor = blend(bodyColor, 0xFF1C2A36.toInt(), 0.12f)
        if (rig.limbs) {
            p.color = limbColor
            c.drawOval(RectF(35f, 85f, 46f, 92f), p)
            c.drawOval(RectF(54f, 85f, 65f, 92f), p)
            val wave = if (happy && live) sin(t * 14f) * 8f else 0f
            val ay = rig.cheekY - 2f
            c.save(); c.rotate(-20f - wave, 22f, ay); c.drawOval(RectF(14f, ay - 4f, 26f, ay + 4f), p); c.restore()
            c.save(); c.rotate(20f + wave, 78f, ay); c.drawOval(RectF(74f, ay - 4f, 86f, ay + 4f), p); c.restore()
        }

        drawBody(c, deep)

        if (ACC_SCARF in accessories) scarf(c, rig)

        // Mata
        val blink = live && (t % 4.6f) > 4.48f
        val lx = 50f - rig.eyeDx; val rx = 50f + rig.eyeDx; val ey = rig.eyeY
        if (mood == Mood.SLEEPY || blink) {
            stroke.color = C.INK; stroke.strokeWidth = 2f
            c.drawArc(RectF(lx - 4, ey - 3, lx + 4, ey + 3), 10f, 160f, false, stroke)
            c.drawArc(RectF(rx - 4, ey - 3, rx + 4, ey + 3), 10f, 160f, false, stroke)
        } else if (happy) {
            stroke.color = C.INK; stroke.strokeWidth = 2.2f
            c.drawArc(RectF(lx - 4, ey - 4, lx + 4, ey + 4), 200f, 140f, false, stroke)
            c.drawArc(RectF(rx - 4, ey - 4, rx + 4, ey + 4), 200f, 140f, false, stroke)
        } else {
            p.color = C.INK
            c.drawOval(RectF(lx - 4.2f, ey - 5.2f, lx + 4.2f, ey + 5.2f), p)
            c.drawOval(RectF(rx - 4.2f, ey - 5.2f, rx + 4.2f, ey + 5.2f), p)
            p.color = Color.WHITE
            c.drawCircle(lx + 1.6f, ey - 2.2f, 1.6f, p)
            c.drawCircle(rx + 1.6f, ey - 2.2f, 1.6f, p)
        }
        if (ACC_GLASSES in accessories) {
            stroke.color = C.INK; stroke.strokeWidth = 1.5f
            c.drawCircle(lx, ey, 7f, stroke); c.drawCircle(rx, ey, 7f, stroke)
            c.drawLine(lx + 7f, ey, rx - 7f, ey, stroke)
        }
        // Pipi + mulut
        p.color = (C.BLUSH and 0x00FFFFFF) or 0xBB000000.toInt()
        c.drawOval(RectF(50 - rig.cheekDx - 5, rig.cheekY - 2.75f, 50 - rig.cheekDx + 5, rig.cheekY + 2.75f), p)
        c.drawOval(RectF(50 + rig.cheekDx - 5, rig.cheekY - 2.75f, 50 + rig.cheekDx + 5, rig.cheekY + 2.75f), p)
        val my = rig.mouthY
        if (happy) {
            p.color = C.INK
            c.drawPath(Path().apply { moveTo(45f, my); quadTo(50f, my + 8f, 55f, my); close() }, p)
            p.color = 0xFFFF8A80.toInt()
            c.drawCircle(50f, my + 3.5f, 1.8f, p)
        } else {
            stroke.color = C.INK; stroke.strokeWidth = 1.8f
            c.drawArc(RectF(46.5f, my - 3f, 53.5f, my + 3f), 20f, 140f, false, stroke)
        }

        headAccessory(c, rig)
        c.restore()

        if (hp < 1f || (mood == Mood.HAPPY && live)) {
            val a = if (hp < 1f) 1f - hp else (0.5f + 0.5f * sin(t * 3f))
            c.save()
            c.translate((width - 100 * u) / 2f, (height - 100 * u) / 2f)
            c.scale(u, u)
            sparkle(c, 12f, 30f - hp * 8f, 5f, a)
            sparkle(c, 88f, 24f - hp * 10f, 4f, a)
            sparkle(c, 86f, 50f - hp * 6f, 3f, a * 0.8f)
            c.restore()
        }
        if (mood == Mood.SLEEPY && live) {
            p.color = C.LILAC_FG
            p.typeface = Fonts.bold
            for (i in 0 until 2) {
                val zp = ((t / 2.4f) + i * 0.5f) % 1f
                p.alpha = ((1 - zp) * 255).toInt()
                p.textSize = (10f + zp * 6f) * u
                c.drawText("z", width / 2f + (22f + zp * 10f) * u, height / 2f - (20f + zp * 22f) * u, p)
            }
            p.alpha = 255
        }
        if (live || hp < 1f) postInvalidateOnAnimation()
    }

    private fun bodyShader(top: Float, bottom: Float, deep: Int) =
        LinearGradient(0f, top, 0f, bottom, intArrayOf(blend(bodyColor, Color.WHITE, 0.45f), bodyColor, deep), null, Shader.TileMode.CLAMP)

    private fun drawBody(c: Canvas, deep: Int) {
        when (shape) {
            "tall_lantern" -> {
                stroke.color = C.PRIMARY_STRONG; stroke.strokeWidth = 2.6f
                c.drawArc(RectF(43f, 9f, 57f, 21f), 180f, 180f, false, stroke)
                p.shader = bodyShader(24f, 90f, deep)
                c.drawRoundRect(RectF(28f, 24f, 72f, 90f), 20f, 20f, p)
                p.shader = null
                p.color = 0x55FFFFFF; c.drawOval(RectF(33f, 30f, 43f, 38f), p)
                stroke.color = (C.BUTTER_DEEP and 0x00FFFFFF) or 0x66000000; stroke.strokeWidth = 1.2f
                c.drawLine(40f, 26f, 40f, 88f, stroke); c.drawLine(60f, 26f, 60f, 88f, stroke)
                p.color = C.PRIMARY; c.drawRoundRect(RectF(36f, 17f, 64f, 25f), 4f, 4f, p)
                c.drawRoundRect(RectF(38f, 88f, 62f, 93f), 2.5f, 2.5f, p)
            }
            "star_lantern" -> {
                val path = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 40f else 21f
                    val a = (-90f + i * 36f) * PI.toFloat() / 180f
                    val x = 50f + r * kotlin.math.cos(a); val y = 61f + r * sin(a)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                // Bintang tidak punya tangan/kaki, jadi warna cat sisa gambar sebelumnya (transparan) ikut terpakai.
                // Set opak dulu supaya warna tubuh tampil penuh.
                p.color = Color.WHITE
                p.shader = bodyShader(21f, 95f, deep)
                p.pathEffect = android.graphics.CornerPathEffect(9f)
                c.drawPath(path, p)
                p.pathEffect = null; p.shader = null
                p.color = 0x55FFFFFF; c.drawOval(RectF(42f, 34f, 50f, 40f), p)
            }
            "surabaya_shark_buddy" -> {
                val fin = Path().apply { moveTo(42f, 42f); quadTo(50f, 30f, 56f, 18f); quadTo(60f, 32f, 64f, 42f); close() }
                val tail = Path().apply { moveTo(78f, 66f); lineTo(95f, 54f); quadTo(90f, 66f, 94f, 78f); close() }
                p.color = deep
                c.drawPath(fin, p); c.drawPath(tail, p)
                p.shader = bodyShader(36f, 92f, deep)
                c.drawRoundRect(RectF(16f, 36f, 84f, 91f), 30f, 30f, p)
                p.shader = null
                p.color = 0x99FFFFFF.toInt(); c.drawOval(RectF(30f, 64f, 70f, 89f), p)
                stroke.color = (deep and 0x00FFFFFF) or 0x99000000.toInt(); stroke.strokeWidth = 1.4f
                for (dx in listOf(0f, 3.5f)) c.drawArc(RectF(70f + dx, 56f, 78f + dx, 68f), 120f, 120f, false, stroke)
            }
            "cloud_buddy" -> {
                val cloud = Path().apply {
                    addCircle(34f, 64f, 17f, Path.Direction.CW)
                    addCircle(50f, 52f, 21f, Path.Direction.CW)
                    addCircle(67f, 63f, 17f, Path.Direction.CW)
                    addRoundRect(RectF(22f, 60f, 78f, 88f), 16f, 16f, Path.Direction.CW)
                }
                p.shader = bodyShader(31f, 88f, blend(bodyColor, C.LILAC, 0.6f))
                c.drawPath(cloud, p)
                p.shader = null
                stroke.color = (C.LILAC_FG and 0x00FFFFFF) or 0x33000000; stroke.strokeWidth = 1.2f
                c.drawPath(cloud, stroke)
                p.color = 0x77FFFFFF; c.drawOval(RectF(38f, 38f, 50f, 45f), p)
            }
            else -> {
                p.shader = bodyShader(31f, 90f, deep)
                c.drawRoundRect(RectF(19f, 31f, 81f, 90f), 30f, 30f, p)
                p.shader = null
                p.color = 0x55FFFFFF; c.drawOval(RectF(28f, 38f, 42f, 46f), p)
                stroke.color = C.PRIMARY_STRONG; stroke.strokeWidth = 2.6f
                c.drawArc(RectF(43f, 17f, 57f, 30f), 180f, 180f, false, stroke)
                p.color = C.PRIMARY
                c.drawRoundRect(RectF(35f, 25f, 65f, 34f), 4.5f, 4.5f, p)
            }
        }
    }

    private fun headAccessory(c: Canvas, r: Rig) {
        val x = r.headX; val y = r.headY
        when {
            ACC_BOW in accessories -> {
                p.color = 0xFFF08A7E.toInt()
                val bx = x + 12f
                c.drawPath(Path().apply { moveTo(bx, y); lineTo(bx - 9f, y - 6f); quadTo(bx - 11f, y, bx - 9f, y + 6f); close() }, p)
                c.drawPath(Path().apply { moveTo(bx, y); lineTo(bx + 9f, y - 6f); quadTo(bx + 11f, y, bx + 9f, y + 6f); close() }, p)
                p.color = 0xFFD9675B.toInt(); c.drawCircle(bx, y, 2.6f, p)
            }
            ACC_LEAF in accessories -> {
                stroke.color = 0xFF4E9A6B.toInt(); stroke.strokeWidth = 1.8f
                c.drawLine(x, y, x, y - 9f, stroke)
                p.color = 0xFF6DBE8C.toInt()
                c.save(); c.rotate(-35f, x, y - 9f); c.drawOval(RectF(x, y - 13f, x + 12f, y - 6f), p); c.restore()
                c.save(); c.rotate(30f, x, y - 7f); c.drawOval(RectF(x - 9f, y - 10f, x, y - 5f), p); c.restore()
            }
            ACC_BERET in accessories -> {
                p.color = 0xFF3D6A91.toInt()
                c.drawOval(RectF(x - 16f, y - 9f, x + 14f, y + 2f), p)
                c.drawCircle(x - 1f, y - 9.5f, 2.2f, p)
            }
        }
    }

    private fun scarf(c: Canvas, r: Rig) {
        p.color = 0xFFE8857A.toInt()
        val half = r.neckW / 2f
        c.drawRoundRect(RectF(50f - half, r.neckY - 3.5f, 50f + half, r.neckY + 3.5f), 3.5f, 3.5f, p)
        c.save(); c.rotate(12f, 50f + half - 8f, r.neckY)
        c.drawRoundRect(RectF(50f + half - 12f, r.neckY, 50f + half - 5f, r.neckY + 13f), 3f, 3f, p)
        c.restore()
        p.color = 0xFFD9675B.toInt()
        c.drawRect(RectF(50f + half - 11f, r.neckY + 10f, 50f + half - 6f, r.neckY + 11.2f), p)
    }

    private fun aura(c: Canvas, t: Float, live: Boolean) {
        for (i in 0 until 4) {
            val a = (if (live) t * 0.8f else 0f) + i * PI.toFloat() / 2f
            val x = 50f + kotlin.math.cos(a) * 44f
            val y = 58f + sin(a) * 30f
            p.color = (C.BUTTER_DEEP and 0x00FFFFFF) or 0x44000000; c.drawCircle(x, y, 5f, p)
            p.color = C.BUTTER_DEEP; c.drawCircle(x, y, 2f, p)
        }
    }

    private fun sparkle(c: Canvas, x: Float, y: Float, r: Float, alpha: Float) {
        p.shader = null
        p.color = C.BUTTER_DEEP
        p.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        c.drawPath(Path().apply {
            moveTo(x, y - r); quadTo(x, y, x + r, y); quadTo(x, y, x, y + r); quadTo(x, y, x - r, y); quadTo(x, y, x, y - r); close()
        }, p)
        p.alpha = 255
    }

    private companion object {
        const val ACC_BOW = "bow_ribbon"
        const val ACC_LEAF = "leaf_sprout"
        const val ACC_BERET = "hat_beret"
        const val ACC_GLASSES = "glasses_round"
        const val ACC_SCARF = "scarf_pastel"
        const val ACC_AURA = "aura_firefly"
    }
}

/**
 * Kunang-kunang yang melayang pelan. Mengisi area kosong (pita atas, empty state)
 * dengan gerak lembut yang sesuai tema lentera. Tidak menerima sentuhan.
 */
class FirefliesView(ctx: Context, private val count: Int = 9, private val color: Int = C.BUTTER_DEEP, seed: Int = 7) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rnd = java.util.Random(seed.toLong())
    private val flies = List(count) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat() * 6.28f, 0.6f + rnd.nextFloat() * 0.8f) }
    private val born = SystemClock.uptimeMillis()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - born) / 1000f
        val live = motionOn()
        val r = dp(2.2).toFloat()
        for (f in flies) {
            val fx = f[0]; val fy = f[1]; val ph = f[2]; val sp = f[3]
            val x = fx * width + (if (live) sin(t * 0.35f * sp + ph) * dp(18) else 0f)
            val y = fy * height + (if (live) cos(t * 0.27f * sp + ph * 1.3f) * dp(12) else 0f)
            val tw = if (live) 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 1.6f * sp + ph)) else 0.7f
            p.color = color
            p.alpha = (tw * 60).toInt()
            c.drawCircle(x, y, r * 3.2f, p)
            p.alpha = (tw * 230).toInt()
            c.drawCircle(x, y, r, p)
        }
        if (live) postInvalidateOnAnimation()
    }
}

/** Cincin progres hitung mundur (lingkaran besar ala mockup), dengan denyut halus saat aktif. */
class RingView(ctx: Context, private val track: Int = C.BG, private val color: Int = C.PRIMARY) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var shown = 0f
    private var anim: ValueAnimator? = null
    var pulse = false

    fun setProgress(v: Float) {
        val target = v.coerceIn(0f, 1f)
        if (!motionOn()) { shown = target; invalidate(); return }
        anim?.cancel()
        anim = ValueAnimator.ofFloat(shown, target).apply {
            duration = 420
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val sw = dp(12).toFloat()
        val pad = sw / 2 + dp(10)
        val rect = RectF(pad, pad, width - pad, height - pad)
        if (pulse && motionOn()) {
            val t = (SystemClock.uptimeMillis() % 2600) / 2600f
            p.strokeWidth = dp(2).toFloat()
            p.color = color
            p.alpha = ((1 - t) * 70).toInt()
            val grow = t * dp(10)
            c.drawOval(RectF(rect.left - grow, rect.top - grow, rect.right + grow, rect.bottom + grow), p)
            postInvalidateOnAnimation()
        }
        p.alpha = 255
        p.strokeWidth = sw
        p.color = track
        c.drawOval(rect, p)
        p.color = color
        if (shown > 0f) c.drawArc(rect, -90f, 360f * shown, false, p)
    }
}

/**
 * Tombol SOS yang harus ditahan 0,8 detik. Isi gelap merambat selama ditahan supaya
 * jelas tombolnya bekerja; ketukan biasa tidak memicu apa pun (cegah salah pencet di saku).
 */
@SuppressLint("ViewConstructor")
class SosHoldButton(ctx: Context, private val label: String, private val onFire: () -> Unit, private val onTapHint: () -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var fill = 0f
    private var anim: ValueAnimator? = null

    init {
        contentDescription = "SOS. Tahan untuk mengirim tanda darurat"
        isClickable = true
        setOnLongClickListener { false }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                anim?.cancel()
                anim = ValueAnimator.ofFloat(fill, 1f).apply {
                    duration = ((1f - fill) * 800).toLong()
                    addUpdateListener { fill = it.animatedValue as Float; invalidate() }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        private var cancelled = false
                        override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                        override fun onAnimationEnd(a: android.animation.Animator) {
                            if (!cancelled) {
                                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                fill = 0f; invalidate(); onFire()
                            }
                        }
                    })
                    start()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (fill < 0.15f && e.actionMasked == MotionEvent.ACTION_UP) onTapHint()
                anim?.cancel()
                fill = 0f
                invalidate()
            }
        }
        return true
    }

    // Pembaca layar: aksi "klik" langsung membuka hitung mundur (yang tetap bisa dibatalkan).
    override fun performClick(): Boolean { super.performClick(); onFire(); return true }

    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = C.DANGER
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        if (fill > 0f) {
            c.save()
            c.clipRect(0f, 0f, width * fill, height.toFloat())
            p.color = C.DANGER_DEEP
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
            c.restore()
        }
        p.color = Color.WHITE
        p.typeface = Fonts.icons
        p.textSize = dp(22).toFloat()
        val iconW = p.measureText(Ic.SOS)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bold; textSize = dp(15).toFloat(); color = Color.WHITE }
        val textW = tp.measureText(label)
        val total = iconW + dp(6) + textW
        val x0 = (width - total) / 2f
        val base = height / 2f - (tp.descent() + tp.ascent()) / 2f
        c.drawText(Ic.SOS, x0, height / 2f - (p.descent() + p.ascent()) / 2f, p)
        c.drawText(label, x0 + iconW + dp(6), base, tp)
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(resolveSize(dp(112), w), resolveSize(dp(48), h))
    }
}