package id.its.lumi.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import id.its.lumi.core.Async
import id.its.lumi.core.C
import id.its.lumi.core.Env
import id.its.lumi.core.Fonts
import id.its.lumi.core.dp
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/**
 * Peta tile OpenStreetMap ringan (pengganti library peta, ~250 baris).
 * Geser, cubit untuk zoom, ketuk dua kali, marker, dan garis rute.
 * Ikuti kebijakan tile OSM: User-Agent jelas dan cache; untuk rilis publik pakai penyedia tile (TILE_URL).
 */
class TileMapView(ctx: Context) : View(ctx) {
    class Marker(val lat: Double, val lng: Double, val icon: String, val filled: Boolean, val label: String, val onTap: () -> Unit)
    class Line(val points: List<DoubleArray>, val color: Int, val widthDp: Float)

    var centerLat = -7.2575; private set
    var centerLng = 112.7521; private set
    var zoom = 14.0; private set
    var markers: List<Marker> = emptyList(); set(v) { field = v; invalidate() }
    var lines: List<Line> = emptyList(); set(v) { field = v; invalidate() }
    var me: DoubleArray? = null; set(v) { field = v; invalidate() }

    private val tiles = LruCache<String, Bitmap>(80)
    private val loading = HashSet<String>()
    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        // Tile dibuat sedikit pudar dan hangat supaya marker tetap paling menonjol.
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.45f) })
        alpha = 235
    }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    init {
        contentDescription = "Peta laporan sekitar"
    }

    fun moveTo(lat: Double, lng: Double, z: Double = zoom) {
        centerLat = lat; centerLng = lng; zoom = z.coerceIn(3.0, 19.0); invalidate()
    }

    /** Pas-kan semua titik ke layar. */
    fun fit(points: List<DoubleArray>) {
        if (points.isEmpty() || width == 0) return
        val minLat = points.minOf { it[0] }; val maxLat = points.maxOf { it[0] }
        val minLng = points.minOf { it[1] }; val maxLng = points.maxOf { it[1] }
        var z = 18.0
        while (z > 3) {
            val w = (lngToX(maxLng, z) - lngToX(minLng, z))
            val h = (latToY(minLat, z) - latToY(maxLat, z))
            if (w < width - dp(80) && h < height - dp(80)) break
            z -= 0.5
        }
        moveTo((minLat + maxLat) / 2, (minLng + maxLng) / 2, z)
    }

    // ---------- Proyeksi Web Mercator ----------
    private fun world(z: Double) = 256.0 * 2.0.pow(z)
    private fun lngToX(lng: Double, z: Double) = (lng + 180) / 360 * world(z)
    private fun latToY(lat: Double, z: Double): Double {
        val r = Math.toRadians(lat)
        return (1 - ln(tan(r) + 1 / kotlin.math.cos(r)) / PI) / 2 * world(z)
    }
    private fun xToLng(x: Double, z: Double) = x / world(z) * 360 - 180
    private fun yToLat(y: Double, z: Double) = Math.toDegrees(atan(kotlin.math.sinh(PI * (1 - 2 * y / world(z)))))

    private fun screenX(lng: Double) = (lngToX(lng, zoom) - lngToX(centerLng, zoom) + width / 2).toFloat()
    private fun screenY(lat: Double) = (latToY(lat, zoom) - latToY(centerLat, zoom) + height / 2).toFloat()

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFFF2EFE8.toInt())
        val tz = floor(zoom).toInt().coerceIn(3, 19)
        val scale = 2.0.pow(zoom - tz)
        val cx = lngToX(centerLng, tz.toDouble())
        val cy = latToY(centerLat, tz.toDouble())
        val size = 256 * scale
        val left = cx - width / 2 / scale
        val top = cy - height / 2 / scale
        val n = 1 shl tz
        for (tx in floor(left / 256).toInt()..floor((left + width / scale) / 256).toInt()) {
            for (ty in floor(top / 256).toInt()..floor((top + height / scale) / 256).toInt()) {
                if (ty < 0 || ty >= n) continue
                val wx = ((tx % n) + n) % n
                val key = "$tz/$wx/$ty"
                val sx = ((tx * 256 - left) * scale).toFloat()
                val sy = ((ty * 256 - top) * scale).toFloat()
                val bmp = tiles.get(key)
                if (bmp != null) c.drawBitmap(bmp, null, RectF(sx, sy, sx + size.toFloat() + 0.5f, sy + size.toFloat() + 0.5f), tilePaint)
                else load(key)
            }
        }
        for (l in lines) {
            if (l.points.size < 2) continue
            linePaint.color = l.color
            linePaint.strokeWidth = dp(l.widthDp).toFloat()
            val path = Path()
            l.points.forEachIndexed { i, pt -> if (i == 0) path.moveTo(screenX(pt[1]), screenY(pt[0])) else path.lineTo(screenX(pt[1]), screenY(pt[0])) }
            c.drawPath(path, linePaint)
        }
        val r = dp(18).toFloat()
        for (m in markers) {
            val x = screenX(m.lng); val y = screenY(m.lat)
            p.color = 0x22000000; c.drawCircle(x, y + dp(2), r + dp(3), p)
            p.color = if (m.filled) 0xFFFFFFFF.toInt() else C.PRIMARY; c.drawCircle(x, y, r + dp(3), p)
            p.color = if (m.filled) C.PRIMARY else 0xFFFFFFFF.toInt(); c.drawCircle(x, y, r, p)
            p.color = if (m.filled) 0xFFFFFFFF.toInt() else C.PRIMARY
            p.typeface = Fonts.icons; p.textSize = dp(18).toFloat(); p.textAlign = Paint.Align.CENTER
            c.drawText(m.icon, x, y - (p.descent() + p.ascent()) / 2, p)
        }
        // Titik "kamu" digambar paling atas supaya tidak tertutup marker laporan di lokasi yang sama.
        me?.let {
            val x = screenX(it[1]); val y = screenY(it[0])
            p.color = 0x221C2A36; c.drawCircle(x, y, dp(18).toFloat(), p)
            p.color = 0xFFFFFFFF.toInt(); c.drawCircle(x, y, dp(11).toFloat(), p)
            p.color = C.INK; c.drawCircle(x, y, dp(7).toFloat(), p)
        }
        p.textAlign = Paint.Align.LEFT
        p.typeface = Fonts.regular; p.textSize = dp(10).toFloat(); p.color = 0xCC1C2A36.toInt()
        c.drawText("© OpenStreetMap contributors", dp(8).toFloat(), height - dp(8).toFloat(), p)
    }

    private fun load(key: String) {
        if (!loading.add(key)) return
        val (z, x, y) = key.split('/')
        val url = Env.tileUrl.replace("{z}", z).replace("{x}", x).replace("{y}", y)
        Async.run({
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.setRequestProperty("User-Agent", "Lumi/0.1 (Android; ITS student project)")
            conn.connectTimeout = 10_000; conn.readTimeout = 10_000
            conn.inputStream.use { BitmapFactory.decodeStream(it) }.also { conn.disconnect() }
        }) { r ->
            loading.remove(key)
            r.getOrNull()?.let { tiles.put(key, it); invalidate() }
        }
    }

    // ---------- Gestur ----------
    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val x = lngToX(centerLng, zoom) + dx
            val y = latToY(centerLat, zoom) + dy
            centerLng = xToLng(x, zoom); centerLat = yToLat(y, zoom).coerceIn(-85.0, 85.0)
            invalidate(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { moveTo(centerLat, centerLng, zoom + 1); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val hit = markers.minByOrNull { hypot((screenX(it.lng) - e.x).toDouble(), (screenY(it.lat) - e.y).toDouble()) }
            if (hit != null && hypot((screenX(hit.lng) - e.x).toDouble(), (screenY(hit.lat) - e.y).toDouble()) < dp(28)) {
                hit.onTap(); return true
            }
            return false
        }
    })

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom = (zoom + ln(d.scaleFactor.toDouble()) / ln(2.0)).coerceIn(3.0, 19.0)
            invalidate(); return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scaler.onTouchEvent(e)
        if (!scaler.isInProgress) gestures.onTouchEvent(e)
        return true
    }
}