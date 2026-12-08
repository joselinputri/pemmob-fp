package id.its.lumi

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import id.its.lumi.core.C
import id.its.lumi.core.Fonts
import id.its.lumi.core.MATCH
import id.its.lumi.core.Motion
import id.its.lumi.core.dp
import id.its.lumi.core.flp
import id.its.lumi.core.motionOn
import id.its.lumi.screens.CheckInOverlay
import id.its.lumi.screens.FakeCallScreen
import id.its.lumi.screens.OnboardingScreen
import id.its.lumi.screens.ShellScreen
import id.its.lumi.screens.SosActiveScreen
import id.its.lumi.screens.SosCountdownScreen
import id.its.lumi.screens.SplashScreen
import id.its.lumi.sensors.ShakeDetector
import id.its.lumi.state.AppState

/** Satu layar. Dibangun lewat kode; [refresh] dipanggil saat AppState berubah. */
abstract class Screen(val act: MainActivity) {
    val ctx: Context get() = act
    lateinit var view: View
    abstract fun build(): View
    open fun refresh() {}
    open fun onShow() {}
    open fun onHide() {}
    /** true kalau layar menangani tombol kembali sendiri. */
    open fun onBack(): Boolean = false
}

/**
 * Satu Activity dengan tumpukan layar sendiri (tanpa Fragment/AndroidX), supaya APK kecil
 * dan transisi bisa diatur: layar baru naik 24 dp sambil memudar.
 */
class MainActivity : Activity() {
    private lateinit var host: FrameLayout
    private lateinit var overlayHost: FrameLayout
    private val stack = ArrayList<Screen>()
    private var rootKind = ""
    private val perms = HashMap<Int, (Boolean) -> Unit>()
    private var shake: ShakeDetector? = null
    private val onState: () -> Unit = { route(); stack.forEach { it.refresh() }; checkIn.refresh() }
    private lateinit var checkIn: CheckInOverlay
    private var pendingAction: String? = null

    var topInset = 0; private set
    var bottomInset = 0; private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.load(this)
        edgeToEdge()
        val statusId = resources.getIdentifier("status_bar_height", "dimen", "android")
        topInset = if (statusId > 0) resources.getDimensionPixelSize(statusId) else dp(24)
        host = FrameLayout(this)
        overlayHost = FrameLayout(this)
        val root = FrameLayout(this).apply {
            setBackgroundColor(C.BG)
            addView(host.flp(MATCH, MATCH))
            addView(overlayHost.flp(MATCH, MATCH))
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars())
                    topInset = b.top; bottomInset = b.bottom
                } else {
                    @Suppress("DEPRECATION")
                    run { topInset = insets.systemWindowInsetTop; bottomInset = insets.systemWindowInsetBottom }
                }
                // Bilah navigasi bawah: satu tempat saja, supaya tidak ada konten yang tertutup.
                host.setPadding(0, 0, 0, bottomInset)
                insets
            }
        }
        setContentView(root)
        checkIn = CheckInOverlay(this, overlayHost)
        shake = ShakeDetector(this) { if (AppState.onboarded && AppState.session?.isSos != true) push(SosCountdownScreen(this, "shake")) }
        pendingAction = intent?.action
        AppState.listen(onState)
        route()
        if (!AppState.ready) AppState.bootstrap()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingAction = intent.action; route()
    }

    /** Layar akar mengikuti status: splash, onboarding, Shell, atau SOS aktif. */
    private fun route() {
        val kind = when {
            !AppState.ready -> "splash"
            AppState.session?.isSos == true -> "sos"
            !AppState.onboarded -> "onboarding"
            else -> "shell"
        }
        if (kind != rootKind) {
            rootKind = kind
            setRoot(
                when (kind) {
                    "splash" -> SplashScreen(this)
                    "sos" -> SosActiveScreen(this)
                    "onboarding" -> OnboardingScreen(this)
                    else -> ShellScreen(this)
                }
            )
        }
        // Pintasan launcher (tahan ikon Lumi) dan tombol SOS tersembunyi di telepon palsu.
        if (kind == "shell" && pendingAction != null) {
            when (pendingAction) {
                ACTION_SOS -> push(SosCountdownScreen(this, "shortcut"))
                ACTION_FAKE_CALL -> push(FakeCallScreen(this))
            }
            pendingAction = null
        }
    }

    private fun setRoot(s: Screen) {
        stack.forEach { it.onHide() }
        stack.clear()
        host.removeAllViews()
        s.view = s.build()
        host.addView(s.view.flp(MATCH, MATCH))
        stack += s
        s.onShow()
        if (motionOn()) { s.view.alpha = 0f; s.view.animate().alpha(1f).setDuration(Motion.SLOW).start() }
    }

    fun push(s: Screen) {
        val prev = stack.lastOrNull()
        s.view = s.build()
        if (s.view.background == null) s.view.setBackgroundColor(C.BG)
        host.addView(s.view.flp(MATCH, MATCH))
        stack += s
        s.onShow()
        prev?.onHide()
        if (motionOn()) {
            s.view.alpha = 0f
            s.view.translationY = dp(24).toFloat()
            s.view.animate().alpha(1f).translationY(0f).setDuration(Motion.BASE).setInterpolator(DecelerateInterpolator(1.6f))
                .withEndAction { prev?.view?.visibility = View.INVISIBLE }.start()
        } else prev?.view?.visibility = View.INVISIBLE
    }

    fun pop() {
        if (stack.size <= 1) return
        val top = stack.removeAt(stack.size - 1)
        top.onHide()
        val prev = stack.last()
        prev.view.visibility = View.VISIBLE
        prev.onShow()
        prev.refresh()
        val v = top.view
        if (motionOn()) v.animate().alpha(0f).translationY(dp(24).toFloat()).setDuration(Motion.FAST).withEndAction { host.removeView(v) }.start()
        else host.removeView(v)
    }

    /** Ganti layar teratas (mis. Mulai perjalanan -> layar perjalanan). */
    fun replaceTop(s: Screen) {
        if (stack.size > 1) {
            val top = stack.removeAt(stack.size - 1)
            top.onHide()
            host.removeView(top.view)
        }
        push(s)
    }

    @Deprecated("Activity tanpa AndroidX")
    override fun onBackPressed() {
        val top = stack.lastOrNull()
        if (top?.onBack() == true) return
        if (stack.size > 1) pop() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---------- Hasil activity lain (kamera) ----------
    private val results = HashMap<Int, (Boolean) -> Unit>()

    fun launchForResult(i: Intent, done: (Boolean) -> Unit) {
        val code = 500 + results.size
        results[code] = done
        runCatching { @Suppress("DEPRECATION") startActivityForResult(i, code) }.onFailure { results.remove(code); done(false) }
    }

    @Deprecated("Activity tanpa AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        results.remove(requestCode)?.invoke(resultCode == RESULT_OK)
    }

    // ---------- Izin ----------
    fun withPermissions(vararg names: String, done: (Boolean) -> Unit) {
        val missing = names.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return done(true)
        val code = (perms.size + 1) * 7
        perms[code] = done
        requestPermissions(missing.toTypedArray(), code)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        perms.remove(requestCode)?.invoke(grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED })
    }

    fun withLocation(done: (Boolean) -> Unit) = withPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, done = done)

    override fun onResume() {
        super.onResume()
        isResumed = true
        shake?.start()
    }

    override fun onPause() {
        isResumed = false
        shake?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        AppState.unlisten(onState)
        super.onDestroy()
    }

    private fun edgeToEdge() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    companion object {
        const val ACTION_SOS = "id.its.lumi.action.SOS"
        const val ACTION_FAKE_CALL = "id.its.lumi.action.FAKE_CALL"
        @Volatile var isResumed = false
    }
}
