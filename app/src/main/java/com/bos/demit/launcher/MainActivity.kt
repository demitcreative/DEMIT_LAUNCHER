package com.bos.demit.launcher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import kotlin.math.abs

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable
)

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private val allApps = mutableListOf<AppEntry>()
    private val filteredApps = mutableListOf<AppEntry>()
    private lateinit var drawerAdapter: AppGridAdapter
    private lateinit var rvApps: RecyclerView

    private lateinit var tvBattery: TextView
    private lateinit var pbBattery: ProgressBar
    private lateinit var tvNet: TextView
    private lateinit var tvTermuxStatus: TextView
    private lateinit var tvDaemonDot: View
    private lateinit var tvDaemonLabel: TextView
    private lateinit var termuxCard: LinearLayout
    private lateinit var clockCard: LinearLayout
    private lateinit var quickStrip: LinearLayout
    private lateinit var secClock: TextClock
    private lateinit var dateClock: TextClock
    private lateinit var clock: TextClock
    private lateinit var termuxTitle: TextView
    private lateinit var swipeHint: TextView
    private lateinit var dockContainer: LinearLayout
    private lateinit var homeShortcutsLayer: FrameLayout
    private lateinit var rootContainerRef: FrameLayout
    private lateinit var glowTop: View
    private lateinit var glowBottom: View
    private lateinit var glowMid: View
    private lateinit var tvAppCount: TextView
    private lateinit var btnSort: TextView

    private lateinit var drawerOverlay: LinearLayout
    private lateinit var settingsOverlay: FrameLayout
    private lateinit var gestureDetector: GestureDetector
    private val uiHandler = Handler(Looper.getMainLooper())

    // Preferences state
    private var accentColor = 0xFF38BDF8.toInt()
    private var drawerCols = 4
    private var iconStyle = 0 // 0=macOS Squircle, 1=Circle, 2=Original
    private var iconSizeDp = 50 // 42=Small, 50=Normal, 58=Large
    private var showTermuxHub = true
    private var showQuickStrip = true
    private var showGlow = true
    private var showDrawerLabels = true
    private var showSeconds = true
    private var sortAsc = true
    private var torchOn = false
    private var pinnedDock = mutableListOf<String>()

    private val liveTicker = object : Runnable {
        override fun run() {
            refreshTermuxStatus()
            refreshNetworkStatus()
            uiHandler.postDelayed(this, 3000)
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
            val bolt = if (charging) "⚡" else "🔋"
            tvBattery.text = "$bolt $pct%  •  ${temp}°C"
            pbBattery.progress = pct
            val barColor = when {
                pct >= 50 -> accentColor
                pct >= 20 -> 0xFFFACC15.toInt()
                else -> 0xFFEF4444.toInt()
            }
            pbBattery.progressDrawable.setColorFilter(barColor, android.graphics.PorterDuff.Mode.SRC_IN)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            val err = android.util.Log.getStackTraceString(e)
            try {
                java.io.File("/sdcard/Download/launcher_crash.txt").writeText(err)
            } catch (_: Exception) {}
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LauncherCrash", err))
            } catch (_: Exception) {}
            android.os.Process.killProcess(android.os.Process.myPid())
        }

        prefs = getSharedPreferences("demit_launcher_prefs", Context.MODE_PRIVATE)
        loadPrefs()

        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val d = resources.displayMetrics.density

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                val diffY = e2.y - e1.y
                val diffX = e2.x - e1.x
                if (abs(diffY) > abs(diffX) && abs(diffY) > 110 && abs(velocityY) > 110) {
                    if (diffY < 0 && drawerOverlay.visibility != View.VISIBLE && settingsOverlay.visibility != View.VISIBLE) {
                        showDrawer(true)
                        return true
                    } else if (diffY > 0 && drawerOverlay.visibility == View.VISIBLE) {
                        showDrawer(false)
                        return true
                    }
                }
                return false
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (drawerOverlay.visibility != View.VISIBLE) {
                    showSettings(settingsOverlay.visibility != View.VISIBLE)
                    return true
                }
                return false
            }
        })

        val root = FrameLayout(this).apply {
            setBackgroundColor(0x52040814.toInt())
        }

        // === 3 AMBIENT NEON GLOW ORBS ===
        glowTop = View(this)
        root.addView(glowTop, FrameLayout.LayoutParams((360 * d).toInt(), (360 * d).toInt()).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = (-90 * d).toInt()
            marginEnd = (-80 * d).toInt()
        })
        ObjectAnimator.ofFloat(glowTop, View.ALPHA, 0.35f, 0.95f).apply {
            duration = 3200
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        glowMid = View(this)
        root.addView(glowMid, FrameLayout.LayoutParams((280 * d).toInt(), (280 * d).toInt()).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            marginStart = (-110 * d).toInt()
        })
        ObjectAnimator.ofFloat(glowMid, View.ALPHA, 0.2f, 0.65f).apply {
            duration = 5200
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        glowBottom = View(this)
        root.addView(glowBottom, FrameLayout.LayoutParams((340 * d).toInt(), (340 * d).toInt()).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            bottomMargin = (-70 * d).toInt()
            marginEnd = (-60 * d).toInt()
        })
        ObjectAnimator.ofFloat(glowBottom, View.ALPHA, 0.3f, 0.85f).apply {
            duration = 4100
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        // === 1. HOME SCREEN ===
        rootContainerRef = root
        homeShortcutsLayer = FrameLayout(this)
        val homeLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * d).toInt(), (38 * d).toInt(), (18 * d).toInt(), (20 * d).toInt())
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
        }
        val osBadge = TextView(this).apply {
            text = "◆ DEMIT OS  •  V1.1.5"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setTextColor(0xFFE2E8F0.toInt())
            setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
            background = makeGlass3D(14 * d, 0x99111C33.toInt(), 0x77091020.toInt(), 0x6638BDF8)
        }
        topBar.addView(osBadge)
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val btnSettings = TextView(this).apply {
            text = "⚙"
            textSize = 18f
            setTextColor(0xFFE2E8F0.toInt())
            gravity = Gravity.CENTER
            elevation = 8 * d
            setPadding((11 * d).toInt(), (5 * d).toInt(), (11 * d).toInt(), (5 * d).toInt())
            background = makeGlass3D(14 * d, 0x99111C33.toInt(), 0x77091020.toInt(), 0x8838BDF8.toInt())
            attachPressEffect(this)
            setOnClickListener { showSettings(true) }
        }
        topBar.addView(btnSettings)
        homeLayout.addView(topBar)

        // Glass Card Jam 3D
        clockCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((22 * d).toInt(), (18 * d).toInt(), (22 * d).toInt(), (16 * d).toInt())
            elevation = 24 * d
        }
        attachPressEffect(clockCard)

        val clockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }

        clock = TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "hh:mm"
            textSize = 54f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFFFFFF.toInt())
        }

        secClock = TextClock(this).apply {
            format24Hour = ":ss"
            format12Hour = ":ss"
            textSize = 20f
            typeface = Typeface.MONOSPACE
            setPadding((2 * d).toInt(), 0, 0, (10 * d).toInt())
        }
        clockRow.addView(clock)
        clockRow.addView(secClock)

        dateClock = TextClock(this).apply {
            format24Hour = "EEEE, dd MMM yyyy"
            format12Hour = "EEEE, dd MMM yyyy"
            textSize = 13f
            letterSpacing = 0.05f
            gravity = Gravity.CENTER
        }

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt())
        }

        tvBattery = TextView(this).apply {
            text = "🔋 --%  •  --°C"
            textSize = 11.5f
            setTextColor(0xFFE2E8F0.toInt())
        }

        tvNet = TextView(this).apply {
            text = "  •  NET --"
            textSize = 11.5f
        }
        statusRow.addView(tvBattery)
        statusRow.addView(tvNet)

        pbBattery = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 50
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (4.5f * d).toInt()
            ).apply { topMargin = (2 * d).toInt() }
        }

        clockCard.addView(clockRow)
        clockCard.addView(dateClock)
        clockCard.addView(statusRow)
        clockCard.addView(pbBattery)
        homeLayout.addView(clockCard)

        // === QUICK CONTROL STRIP ===
        quickStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (10 * d).toInt(), 0, 0)
        }
        fun makeQuickBtn(icon: String, desc: String, onClick: (TextView) -> Unit): TextView {
            return TextView(this).apply {
                text = icon
                textSize = 16f
                gravity = Gravity.CENTER
                contentDescription = desc
                elevation = 8 * d
                setTextColor(0xFFE2E8F0.toInt())
                setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
                background = makeGlass3D(16 * d, 0xB816243F.toInt(), 0x990C1426.toInt(), 0x5538BDF8)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((3 * d).toInt(), 0, (3 * d).toInt(), 0)
                }
                attachPressEffect(this)
                setOnClickListener { onClick(this) }
            }
        }
        quickStrip.addView(makeQuickBtn("📶", "WiFi") {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        })
        quickStrip.addView(makeQuickBtn("🔦", "Senter") { btn ->
            toggleFlashlight(btn)
        })
        quickStrip.addView(makeQuickBtn("🔊", "Volume") {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        })
        quickStrip.addView(makeQuickBtn("🛠", "Setelan HP") {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        })
        quickStrip.addView(makeQuickBtn("↻", "Refresh") {
            loadInstalledApps()
            refreshTermuxStatus()
            Toast.makeText(this, "Launcher diperbarui", Toast.LENGTH_SHORT).show()
        })
        homeLayout.addView(quickStrip)

        // === TERMUX HUB CARD 3D ===
        termuxCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
            elevation = 28 * d
        }
        attachPressEffect(termuxCard)

        val termuxLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (12 * d).toInt() }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        termuxTitle = TextView(this).apply {
            text = "⚡ TERMUX HUB"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        tvDaemonDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((7 * d).toInt(), (7 * d).toInt()).apply {
                marginEnd = (5 * d).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF64748B.toInt())
            }
        }

        tvDaemonLabel = TextView(this).apply {
            text = "OFF"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF94A3B8.toInt())
            setPadding(0, 0, (10 * d).toInt(), 0)
        }

        val btnRefresh = TextView(this).apply {
            text = "↻"
            textSize = 16f
            setTextColor(0xFF93C5FD.toInt())
            setPadding((6 * d).toInt(), 0, (8 * d).toInt(), 0)
            setOnClickListener {
                refreshTermuxStatus()
                Toast.makeText(this@MainActivity, "Status diperbarui", Toast.LENGTH_SHORT).show()
            }
        }

        val btnCopy = TextView(this).apply {
            text = "COPY"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFE2E8F0.toInt())
            setPadding((8 * d).toInt(), (3 * d).toInt(), (8 * d).toInt(), (3 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 8 * d
                setColor(0xFF1E293B.toInt())
                setStroke((1 * d).toInt(), 0x6638BDF8)
            }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("TermuxStatus", tvTermuxStatus.text))
                Toast.makeText(this@MainActivity, "Log disalin!", Toast.LENGTH_SHORT).show()
            }
        }

        headerRow.addView(termuxTitle)
        headerRow.addView(tvDaemonDot)
        headerRow.addView(tvDaemonLabel)
        headerRow.addView(btnRefresh)
        headerRow.addView(btnCopy)

        tvTermuxStatus = TextView(this).apply {
            text = "Memuat status..."
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFE2E8F0.toInt())
            maxLines = 4
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * d
                setColor(0x77050A14.toInt())
                setStroke((1 * d).toInt(), 0x22FFFFFF)
            }
        }
        val statusLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = (8 * d).toInt()
            bottomMargin = (10 * d).toInt()
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        fun makeTermuxBtn(label: String, topColor: Int, botColor: Int, strokeColor: Int, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
                elevation = 4 * d
                setPadding((6 * d).toInt(), (9 * d).toInt(), (6 * d).toInt(), (9 * d).toInt())
                background = makeGlass3D(13 * d, topColor, botColor, strokeColor)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2.5f * d).toInt(), 0, (2.5f * d).toInt(), 0)
                }
                attachPressEffect(this)
                setOnClickListener { onClick() }
            }
        }

        btnRow.addView(makeTermuxBtn("Termux", 0xFF283548.toInt(), 0xFF151E2E.toInt(), 0x6638BDF8) {
            packageManager.getLaunchIntentForPackage("com.termux")?.let { startActivity(it) }
        })
        btnRow.addView(makeTermuxBtn("demit.sh", 0xFF0EA5E9.toInt(), 0xFF0369A1.toInt(), 0xAA7DD3FC.toInt()) {
            runTermuxCommand("/data/data/com.termux/files/usr/bin/bash", arrayOf("-lc", "~/demit.sh"), false)
        })
        btnRow.addView(makeTermuxBtn("Daemon", 0xFF14B8A6.toInt(), 0xFF0F766E.toInt(), 0xAA5EEAD4.toInt()) {
            runTermuxCommand("/data/data/com.termux/files/usr/bin/bash", arrayOf("-lc", "nohup ~/.demit/daemon.sh >/dev/null 2>&1 &"), true)
        })
        btnRow.addView(makeTermuxBtn("ls APK", 0xFF475569.toInt(), 0xFF1E293B.toInt(), 0x66CBD5E1) {
            showLatestApks()
        })

        termuxCard.addView(headerRow)
        termuxCard.addView(tvTermuxStatus, statusLp)
        termuxCard.addView(btnRow)
        homeLayout.addView(termuxCard, termuxLp)

        // Spacer
        homeLayout.addView(View(this), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        swipeHint = TextView(this).apply {
            text = "⌃  SWIPE ATAS  •  APP DRAWER"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
            setOnClickListener { showDrawer(true) }
        }
        homeLayout.addView(swipeHint)

        // macOS Floating Dock 3D
        dockContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            elevation = 28 * d
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        }
        
        // Aman di atas Navigation Bar / Gesture Bar
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(dockContainer) { v, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val dpx = v.resources.displayMetrics.density
            val lp = v.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                lp.bottomMargin = nav.bottom + (10 * dpx).toInt()
                v.layoutParams = lp
            } else {
                v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, nav.bottom + (12 * dpx).toInt())
            }
            insets
        }


        homeLayout.addView(dockContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        root.addView(homeLayout, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // === 2. APP DRAWER OVERLAY ===
        drawerOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(0xEE060B18.toInt())
            setPadding((16 * d).toInt(), (42 * d).toInt(), (16 * d).toInt(), (20 * d).toInt())
        }

        val drawerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).toInt())
        }

        val etSearch = EditText(this).apply {
            hint = "Cari aplikasi..."
            setHintTextColor(0xFF94A3B8.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            setSingleLine(true)
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            background = makeGlass3D(22 * d, 0xCC1E293B.toInt(), 0xCC0F172A.toInt(), 0x6638BDF8)
        }
        drawerHeader.addView(etSearch, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        btnSort = TextView(this).apply {
            text = "A-Z"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFE2E8F0.toInt())
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (6 * d).toInt() }
            background = makeGlass3D(12 * d, 0xCC1E293B.toInt(), 0xCC0F172A.toInt(), 0x6638BDF8)
            setOnClickListener {
                sortAsc = !sortAsc
                btnSort.text = if (sortAsc) "A-Z" else "Z-A"
                applyFilterAndSort(etSearch.text.toString())
            }
        }
        drawerHeader.addView(btnSort)

        val btnCloseDrawer = TextView(this).apply {
            text = "✕"
            textSize = 18f
            setTextColor(0xFF38BDF8.toInt())
            setPadding((12 * d).toInt(), (8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt())
            setOnClickListener { showDrawer(false) }
        }
        drawerHeader.addView(btnCloseDrawer)
        drawerOverlay.addView(drawerHeader)

        tvAppCount = TextView(this).apply {
            text = "0 aplikasi • Tahan ikon untuk opsi cepat"
            textSize = 10.5f
            setTextColor(0xFF94A3B8.toInt())
            setPadding((6 * d).toInt(), 0, 0, (8 * d).toInt())
        }
        
                androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(drawerOverlay) { v, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val dpx = v.resources.displayMetrics.density
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, nav.bottom + (14 * dpx).toInt())
            insets
        }
        drawerOverlay.addView(tvAppCount)

        rvApps = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, drawerCols)
        }
        drawerAdapter = AppGridAdapter(
            filteredApps,
            showDrawerLabels,
            iconStyle,
            iconSizeDp,
            onClick = { app, view -> launchWithBounce(app.packageName, view) },
            onLongClick = { app -> showAppOptions(app) }
        )
        rvApps.adapter = drawerAdapter
        drawerOverlay.addView(rvApps, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyFilterAndSort(s?.toString() ?: "")
            }
        })

        root.addView(homeShortcutsLayer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(drawerOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // === 3. SETTINGS OVERLAY LENGKAP (Scrollable) ===
        buildSettingsOverlay(d)
        root.addView(settingsOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        setContentView(root)
        applyThemeAndPrefs()
        loadInstalledApps()
        try { try { registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) {} } catch (_: Exception) {}
    }

    private fun toggleFlashlight(btn: TextView) {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val camId = cm.cameraIdList.firstOrNull() ?: return
            torchOn = !torchOn
            cm.setTorchMode(camId, torchOn)
            btn.setTextColor(if (torchOn) 0xFFFACC15.toInt() else 0xFFE2E8F0.toInt())
            Toast.makeText(this, if (torchOn) "Senter ON" else "Senter OFF", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Senter gagal: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLatestApks() {
        try {
            val dl = File("/sdcard/Download")
            val apks = dl.listFiles()?.filter { it.name.endsWith(".apk", ignoreCase = true) }
                ?.sortedByDescending { it.lastModified() }
                ?.take(4)
                ?: emptyList()
            tvTermuxStatus.text = if (apks.isEmpty()) {
                "Tidak ada file .apk di Download"
            } else {
                apks.joinToString("\n") {
                    val mb = String.format("%.1fM", it.length() / (1024f * 1024f))
                    "• ${it.name} ($mb)"
                }
            }
        } catch (_: Exception) {
            tvTermuxStatus.text = "Gagal baca /sdcard/Download"
        }
    }

    private fun showAppOptions(app: AppEntry) {
        val inDock = app.packageName in pinnedDock
        val items = arrayOf("Taruh di Home Screen", 
            "Buka ${app.label}",
            if (inDock) "Lepas dari Dock" else "Pin ke Dock",
            "Info Aplikasi"
        )
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> addShortcutToHome(app)
                    1 -> packageManager.getLaunchIntentForPackage(app.packageName)?.let { startActivity(it) }
                    2 -> {
                        if (inDock) {
                            pinnedDock.remove(app.packageName)
                            Toast.makeText(this, "${app.label} dilepas dari Dock", Toast.LENGTH_SHORT).show()
                        } else {
                            if (pinnedDock.size >= 5) pinnedDock.removeAt(0)
                            pinnedDock.add(app.packageName)
                            Toast.makeText(this, "${app.label} di-pin ke Dock", Toast.LENGTH_SHORT).show()
                        }
                        prefs.edit().putString("pinned_dock", pinnedDock.joinToString(",")).apply()
                        buildMacOsDock()
                    }
                    3 -> {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${app.packageName}")
                        }
                        startActivity(intent)
                    }
                }
            }
            .show()
    }

    private fun applyFilterAndSort(query: String) {
        val q = query.trim().lowercase()
        val list = if (q.isEmpty()) allApps.toList()
        else allApps.filter { it.label.lowercase().contains(q) }
        val sorted = if (sortAsc) list.sortedBy { it.label.lowercase() }
        else list.sortedByDescending { it.label.lowercase() }
        filteredApps.clear()
        filteredApps.addAll(sorted)
        tvAppCount.text = "${filteredApps.size} aplikasi • Tahan ikon untuk opsi cepat"
        drawerAdapter.notifyDataSetChanged()
        if (::homeShortcutsLayer.isInitialized) loadHomeShortcuts()
    }

    private fun makeGlass3D(radiusPx: Float, topCol: Int, botCol: Int, rimCol: Int): LayerDrawable {
        val d = resources.displayMetrics.density
        val shadow = GradientDrawable().apply {
            cornerRadius = radiusPx
            setColor(0x88000000.toInt())
        }
        val body = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(topCol, botCol)
        ).apply {
            cornerRadius = radiusPx
            setStroke((1.5f * d).toInt(), rimCol)
        }
        val innerHighlight = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x55FFFFFF, 0x0DFFFFFF, 0x00FFFFFF)
        ).apply {
            cornerRadius = radiusPx
        }
        val topRim = GradientDrawable().apply {
            cornerRadius = radiusPx
            setColor(0x00000000)
            setStroke((1 * d).toInt(), 0x44FFFFFF)
        }
        return LayerDrawable(arrayOf(shadow, body, innerHighlight, topRim)).apply {
            setLayerInset(0, (1 * d).toInt(), (5 * d).toInt(), (1 * d).toInt(), 0)
            setLayerInset(1, 0, 0, 0, (5 * d).toInt())
            setLayerInset(2, (2 * d).toInt(), (1.5f * d).toInt(), (2 * d).toInt(), (24 * d).toInt())
            setLayerInset(3, (1.5f * d).toInt(), (1.5f * d).toInt(), (1.5f * d).toInt(), (6 * d).toInt())
        }
    }

    private fun loadPrefs() {
        accentColor = prefs.getInt("accent_color", 0xFF38BDF8.toInt())
        drawerCols = prefs.getInt("drawer_cols", 4)
        iconStyle = prefs.getInt("icon_style", 0)
        iconSizeDp = prefs.getInt("icon_size_dp", 50)
        showTermuxHub = prefs.getBoolean("show_termux_hub", true)
        showQuickStrip = prefs.getBoolean("show_quick_strip", true)
        showGlow = prefs.getBoolean("show_glow", true)
        showDrawerLabels = prefs.getBoolean("show_drawer_labels", true)
        showSeconds = prefs.getBoolean("show_seconds", true)
        val savedDock = prefs.getString("pinned_dock", "") ?: ""
        pinnedDock = if (savedDock.isNotBlank()) {
            savedDock.split(",").filter { it.isNotBlank() }.toMutableList()
        } else {
            mutableListOf("com.termux", "com.bos.demit.filemanager", "com.whatsapp", "com.android.chrome", "com.bos.demit.island")
        }
    }

    private fun applyThemeAndPrefs() {
        val d = resources.displayMetrics.density
        val strokeAlpha = (accentColor and 0x00FFFFFF) or (0x99 shl 24)
        val glowCenter = (accentColor and 0x00FFFFFF) or (0x4D shl 24)
        val glowOuter = accentColor and 0x00FFFFFF

        clock.setShadowLayer(24f, 0f, 0f, strokeAlpha)
        secClock.setTextColor(accentColor)
        secClock.visibility = if (showSeconds) View.VISIBLE else View.GONE
        dateClock.setTextColor(accentColor)
        tvNet.setTextColor(accentColor)
        termuxTitle.setTextColor(accentColor)
        swipeHint.setTextColor((accentColor and 0x00FFFFFF) or (0xCC shl 24))

        clockCard.background = makeGlass3D(30 * d, 0xCC182746.toInt(), 0xAA0A1224.toInt(), strokeAlpha)
        termuxCard.background = makeGlass3D(26 * d, 0xC414223D.toInt(), 0xA60A1222.toInt(), strokeAlpha)
        termuxCard.visibility = if (showTermuxHub) View.VISIBLE else View.GONE
        quickStrip.visibility = if (showQuickStrip) View.VISIBLE else View.GONE
        dockContainer.background = makeGlass3D(32 * d, 0xD41D2F52.toInt(), 0xCC0B1324.toInt(), strokeAlpha)

        glowTop.visibility = if (showGlow) View.VISIBLE else View.GONE
        glowMid.visibility = if (showGlow) View.VISIBLE else View.GONE
        glowBottom.visibility = if (showGlow) View.VISIBLE else View.GONE

        fun makeOrb(rad: Float) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = rad * d
            colors = intArrayOf(glowCenter, glowOuter)
        }
        glowTop.background = makeOrb(260f)
        glowMid.background = makeOrb(210f)
        glowBottom.background = makeOrb(250f)

        (rvApps.layoutManager as? GridLayoutManager)?.spanCount = drawerCols
        drawerAdapter.showLabels = showDrawerLabels
        drawerAdapter.iconStyle = iconStyle
        drawerAdapter.iconSizeDp = iconSizeDp
        drawerAdapter.notifyDataSetChanged()
        buildMacOsDock()
    }

    private fun buildSettingsOverlay(d: Float) {
        settingsOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(0xD8040914.toInt())
            setPadding((20 * d).toInt(), (42 * d).toInt(), (20 * d).toInt(), (32 * d).toInt())
        }

        val scroll = ScrollView(this)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            elevation = 24 * d
            setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (20 * d).toInt())
            background = makeGlass3D(26 * d, 0xF2152038.toInt(), 0xF00B1221.toInt(), 0x8838BDF8.toInt())
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (12 * d).toInt())
        }
        val title = TextView(this).apply {
            text = "⚙ PENGATURAN LENGKAP"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = TextView(this).apply {
            text = "✕"
            textSize = 18f
            setTextColor(0xFF94A3B8.toInt())
            setPadding((8 * d).toInt(), 0, 0, 0)
            setOnClickListener { showSettings(false) }
        }
        titleRow.addView(title)
        titleRow.addView(btnClose)
        card.addView(titleRow)

        fun addSection(label: String) {
            card.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF93C5FD.toInt())
                setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt())
            })
        }

        fun makeChoiceBtn(textLabel: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = textLabel
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
                setPadding((8 * d).toInt(), (9 * d).toInt(), (8 * d).toInt(), (9 * d).toInt())
                background = makeGlass3D(12 * d, 0xFF26354D.toInt(), 0xFF162033.toInt(), 0x5538BDF8)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (5 * d).toInt()
                }
                setOnClickListener { onClick() }
            }
        }

        // Accent Color
        addSection("Warna Aksen Neon")
        val colorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        val colors = listOf(
            0xFF38BDF8.toInt(), // Cyan
            0xFFA855F7.toInt(), // Ungu
            0xFF22C55E.toInt(), // Hijau
            0xFFEF4444.toInt(), // Merah
            0xFFFACC15.toInt()  // Emas
        )
        for (c in colors) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams((32 * d).toInt(), (32 * d).toInt()).apply {
                    marginEnd = (12 * d).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke((2 * d).toInt(), 0xAAFFFFFF.toInt())
                }
                setOnClickListener {
                    accentColor = c
                    prefs.edit().putInt("accent_color", c).apply()
                    applyThemeAndPrefs()
                }
            }
            colorRow.addView(dot)
        }
        card.addView(colorRow)

        // Icon Style (macOS Squircle / Circle / Original)
        addSection("Bentuk Ikon Aplikasi")
        val styleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        styleRow.addView(makeChoiceBtn("macOS") {
            iconStyle = 0
            prefs.edit().putInt("icon_style", 0).apply()
            applyThemeAndPrefs()
            Toast.makeText(this, "Gaya ikon: macOS Squircle", Toast.LENGTH_SHORT).show()
        })
        styleRow.addView(makeChoiceBtn("Bulat") {
            iconStyle = 1
            prefs.edit().putInt("icon_style", 1).apply()
            applyThemeAndPrefs()
            Toast.makeText(this, "Gaya ikon: Bulat", Toast.LENGTH_SHORT).show()
        })
        styleRow.addView(makeChoiceBtn("Original") {
            iconStyle = 2
            prefs.edit().putInt("icon_style", 2).apply()
            applyThemeAndPrefs()
            Toast.makeText(this, "Gaya ikon: Original", Toast.LENGTH_SHORT).show()
        })
        card.addView(styleRow)

        // Icon Size
        addSection("Ukuran Ikon")
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        for ((lbl, sz) in listOf("Kecil" to 42, "Normal" to 50, "Besar" to 58)) {
            sizeRow.addView(makeChoiceBtn(lbl) {
                iconSizeDp = sz
                prefs.edit().putInt("icon_size_dp", sz).apply()
                applyThemeAndPrefs()
                Toast.makeText(this, "Ukuran ikon: $lbl", Toast.LENGTH_SHORT).show()
            })
        }
        card.addView(sizeRow)

        // Columns picker
        addSection("Kolom App Drawer")
        val colRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (10 * d).toInt())
        }
        for (n in listOf(3, 4, 5)) {
            colRow.addView(makeChoiceBtn("$n Kolom") {
                drawerCols = n
                prefs.edit().putInt("drawer_cols", n).apply()
                applyThemeAndPrefs()
                Toast.makeText(this, "App Drawer: $n kolom", Toast.LENGTH_SHORT).show()
            })
        }
        card.addView(colRow)

        // Toggles
        addSection("Tampilan & Modul")
        fun addSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
            val sw = Switch(this).apply {
                text = label
                textSize = 12.5f
                setTextColor(0xFFE2E8F0.toInt())
                isChecked = checked
                setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
                setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
            }
            card.addView(sw)
        }

        addSwitch("Tampilkan Termux Hub", showTermuxHub) {
            showTermuxHub = it
            prefs.edit().putBoolean("show_termux_hub", it).apply()
            applyThemeAndPrefs()
        }
        addSwitch("Quick Control Strip", showQuickStrip) {
            showQuickStrip = it
            prefs.edit().putBoolean("show_quick_strip", it).apply()
            applyThemeAndPrefs()
        }
        addSwitch("Detik pada Jam", showSeconds) {
            showSeconds = it
            prefs.edit().putBoolean("show_seconds", it).apply()
            applyThemeAndPrefs()
        }
        addSwitch("Ambient Neon Glow", showGlow) {
            showGlow = it
            prefs.edit().putBoolean("show_glow", it).apply()
            applyThemeAndPrefs()
        }
        addSwitch("Label Nama di App Drawer", showDrawerLabels) {
            showDrawerLabels = it
            prefs.edit().putBoolean("show_drawer_labels", it).apply()
            applyThemeAndPrefs()
        }

        // Reset button
        val btnReset = TextView(this).apply {
            text = "↺  Reset ke Default"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFCA5A5.toInt())
            gravity = Gravity.CENTER
            setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
            background = makeGlass3D(14 * d, 0x667F1D1D, 0x55450A0A, 0x88EF4444.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (14 * d).toInt() }
            setOnClickListener {
                prefs.edit().clear().apply()
                loadPrefs()
                applyThemeAndPrefs()
                showSettings(false)
                Toast.makeText(this@MainActivity, "Pengaturan di-reset!", Toast.LENGTH_SHORT).show()
            }
        }
        card.addView(btnReset)

        scroll.addView(card)
        settingsOverlay.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
    }

    private fun attachPressEffect(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(85).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).setInterpolator(OvershootInterpolator()).start()
            }
            false
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(liveTicker)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(liveTicker)
    }

    private fun refreshNetworkStatus() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork
            val caps = cm.getNetworkCapabilities(net)
            tvNet.text = when {
                caps == null -> "  •  OFFLINE"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "  •  WiFi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "  •  4G/5G"
                else -> "  •  ONLINE"
            }
        } catch (_: Exception) {
            tvNet.text = ""
        }
    }

    private fun refreshTermuxStatus() {
        try {
            val f = File("/sdcard/Download/DEMIT_BUILD/status.txt")
            if (f.exists()) {
                val lines = f.readLines().filter { it.isNotBlank() }.takeLast(3)
                tvTermuxStatus.text = if (lines.isNotEmpty()) lines.joinToString("\n") else "IDLE"
            } else {
                tvTermuxStatus.text = "IDLE (belum ada status.txt)"
            }
        } catch (_: Exception) {
            tvTermuxStatus.text = "IDLE / izin storage belum aktif"
        }

        try {
            val hb = File("/sdcard/Download/DEMIT_BUILD/daemon.heartbeat")
            val alive = hb.exists() && (System.currentTimeMillis() - hb.lastModified()) < 15000
            (tvDaemonDot.background as? GradientDrawable)?.setColor(
                if (alive) 0xFF22C55E.toInt() else 0xFFEF4444.toInt()
            )
            tvDaemonLabel.text = if (alive) "DAEMON ON" else "DAEMON OFF"
            tvDaemonLabel.setTextColor(if (alive) 0xFF4ADE80.toInt() else 0xFFF87171.toInt())
        } catch (_: Exception) {}
    }

    private fun runTermuxCommand(execPath: String, args: Array<String>, background: Boolean) {
        try {
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                setClassName("com.termux", "com.termux.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", execPath)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            Toast.makeText(this, if (background) "Perintah dikirim ke background" else "Membuka di Termux...", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal kirim ke Termux: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDrawer(show: Boolean) {
        if (::rootContainerRef.isInitialized && ::dockContainer.isInitialized && drawerOverlay.width > 0 && drawerOverlay.height > 0) {
            if (show) {
                drawerOverlay.visibility = View.VISIBLE
                GenieAnimationHelper.animate(rootContainerRef, drawerOverlay, dockContainer, true, 300L)
            } else {
                GenieAnimationHelper.animate(rootContainerRef, drawerOverlay, dockContainer, false, 260L)
            }
            return
        }
        if (show) {
            drawerOverlay.alpha = 0f
            drawerOverlay.translationY = 90f
            drawerOverlay.visibility = View.VISIBLE
            drawerOverlay.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220)
                .setInterpolator(OvershootInterpolator(0.8f))
                .start()
        } else {
            drawerOverlay.animate()
                .alpha(0f)
                .translationY(90f)
                .setDuration(160)
                .withEndAction { drawerOverlay.visibility = View.GONE }
                .start()
        }
    }

    private fun showSettings(show: Boolean) {
        if (show) {
            settingsOverlay.alpha = 0f
            settingsOverlay.visibility = View.VISIBLE
            settingsOverlay.animate().alpha(1f).setDuration(180).start()
        } else {
            settingsOverlay.animate().alpha(0f).setDuration(150)
                .withEndAction { settingsOverlay.visibility = View.GONE }.start()
        }
    }

    override fun onBackPressed() {
        when {
            settingsOverlay.visibility == View.VISIBLE -> showSettings(false)
            drawerOverlay.visibility == View.VISIBLE -> showDrawer(false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(liveTicker)
        try { unregisterReceiver(batteryReceiver) } catch (_: Exception) {}
    }

    private fun loadInstalledApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val list = pm.queryIntentActivities(intent, 0)
        allApps.clear()
        for (ri in list) {
            val pkg = ri.activityInfo.packageName
            if (pkg == packageName) continue
            allApps.add(AppEntry(ri.loadLabel(pm).toString(), pkg, ri.loadIcon(pm)))
        }
        allApps.sortBy { it.label.lowercase() }
        applyFilterAndSort("")
        buildMacOsDock()
    }

    private fun buildMacOsDock() {
        val d = resources.displayMetrics.density
        dockContainer.removeAllViews()
        val dockApps = mutableListOf<AppEntry>()
        for (pkg in pinnedDock) allApps.find { it.packageName == pkg }?.let { dockApps.add(it) }
        for (app in allApps) {
            if (dockApps.size >= 5) break
            if (dockApps.none { it.packageName == app.packageName }) dockApps.add(app)
        }
        val activeDots = setOf("com.termux", "com.bos.demit.filemanager", "com.bos.demit.island")
        val tileSize = ((iconSizeDp + 4) * d).toInt()
        for (app in dockApps) {
            val itemWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val tile = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(tileSize, tileSize)
                elevation = 8 * d
                background = when (iconStyle) {
                    0 -> makeGlass3D(16 * d, 0xCC243554.toInt(), 0xAA0F172A.toInt(), 0x55FFFFFF)
                    1 -> GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x991E293B.toInt())
                        setStroke((1 * d).toInt(), 0x55FFFFFF)
                    }
                    else -> null
                }
                setPadding((7 * d).toInt(), (7 * d).toInt(), (7 * d).toInt(), (7 * d).toInt())
                setOnClickListener { launchWithBounce(app.packageName, it) }
                setOnLongClickListener {
                    showAppOptions(app)
                    true
                }
            }
            val iv = ImageView(this).apply {
                setImageDrawable(app.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            tile.addView(iv)
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams((5 * d).toInt(), (5 * d).toInt()).apply {
                    topMargin = (4 * d).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (app.packageName in activeDots) accentColor else 0x00000000)
                }
            }
            itemWrap.addView(tile)
            itemWrap.addView(dot)
            dockContainer.addView(itemWrap, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun launchWithBounce(pkg: String, view: View) {
        view.animate()
            .scaleX(1.24f)
            .scaleY(1.24f)
            .setDuration(110)
            .setInterpolator(OvershootInterpolator())
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
                    ?: Toast.makeText(this, "Tidak bisa buka $pkg", Toast.LENGTH_SHORT).show()
            }
            .start()
    }

    private fun saveHomeShortcuts(map: List<Triple<String, Float, Float>>) {
        val encoded = map.joinToString(";") { "${it.first}|${it.second}|${it.third}" }
        prefs.edit().putString("home_shortcuts_v1", encoded).apply()
    }

    private fun readHomeShortcuts(): MutableList<Triple<String, Float, Float>> {
        val raw = prefs.getString("home_shortcuts_v1", "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return raw.split(";").mapNotNull { part ->
            val t = part.split("|")
            if (t.size == 3) {
                val x = t[1].toFloatOrNull()
                val y = t[2].toFloatOrNull()
                if (x != null && y != null) Triple(t[0], x, y) else null
            } else null
        }.toMutableList()
    }

    private fun addShortcutToHome(app: AppEntry) {
        val list = readHomeShortcuts()
        if (list.any { it.first == app.packageName }) {
            Toast.makeText(this, "${app.label} sudah ada di Home Screen", Toast.LENGTH_SHORT).show()
            return
        }
        val d = resources.displayMetrics.density
        val startX = resources.displayMetrics.widthPixels * 0.4f - 28 * d
        val startY = resources.displayMetrics.heightPixels * 0.45f
        list.add(Triple(app.packageName, startX, startY))
        saveHomeShortcuts(list)
        loadHomeShortcuts()
        Toast.makeText(this, "Ditambahkan! Tahan & geser di Home Screen", Toast.LENGTH_SHORT).show()
    }

    private fun loadHomeShortcuts() {
        homeShortcutsLayer.removeAllViews()
        val d = resources.displayMetrics.density
        val list = readHomeShortcuts()
        val sz = (iconSizeDp * d).toInt()
        for (item in list) {
            val pkg = item.first
            val app = allApps.find { it.packageName == pkg } ?: continue
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                x = item.second
                y = item.third
            }
            val iv = ImageView(this).apply {
                setImageDrawable(app.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val tv = TextView(this).apply {
                text = app.label
                textSize = 11f
                setTextColor(0xFFFFFFFF.toInt())
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setShadowLayer(4f, 0f, 1f, 0xCC000000.toInt())
            }
            wrap.addView(iv, LinearLayout.LayoutParams(sz, sz))
            wrap.addView(tv, LinearLayout.LayoutParams((72 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))

            var dX = 0f
            var dY = 0f
            var downTime = 0L
            var dragging = false
            var moved = false
            wrap.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dX = v.x - ev.rawX
                        dY = v.y - ev.rawY
                        downTime = System.currentTimeMillis()
                        dragging = false
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val nx = ev.rawX + dX
                        val ny = ev.rawY + dY
                        if (dragging || Math.abs(nx - v.x) > 10 * d || Math.abs(ny - v.y) > 10 * d) {
                            if (System.currentTimeMillis() - downTime >= 160L || dragging) {
                                dragging = true
                                moved = true
                                v.alpha = 0.85f
                                v.scaleX = 1.08f
                                v.scaleY = 1.08f
                                v.x = nx.coerceIn(0f, (resources.displayMetrics.widthPixels - v.width).toFloat().coerceAtLeast(0f))
                                v.y = ny.coerceIn(0f, (resources.displayMetrics.heightPixels - v.height).toFloat().coerceAtLeast(0f))
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 1f
                        v.scaleX = 1f
                        v.scaleY = 1f
                        if (moved && dragging) {
                            val cur = readHomeShortcuts()
                            val idx = cur.indexOfFirst { it.first == pkg }
                            if (idx >= 0) {
                                cur[idx] = Triple(pkg, v.x, v.y)
                                saveHomeShortcuts(cur)
                            }
                        } else if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            val held = System.currentTimeMillis() - downTime
                            if (held > 650L) {
                                androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                                    .setTitle(app.label)
                                    .setMessage("Hapus shortcut dari Home Screen?")
                                    .setPositiveButton("Hapus") { _, _ ->
                                        val cur = readHomeShortcuts().filterNot { it.first == pkg }
                                        saveHomeShortcuts(cur)
                                        loadHomeShortcuts()
                                    }
                                    .setNegativeButton("Batal", null)
                                    .show()
                            } else {
                                launchWithBounce(pkg, v)
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
            homeShortcutsLayer.addView(wrap, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
    }

}

class AppGridAdapter(
    private val items: List<AppEntry>,
    var showLabels: Boolean,
    var iconStyle: Int,
    var iconSizeDp: Int,
    private val onClick: (AppEntry, View) -> Unit,
    private val onLongClick: (AppEntry) -> Unit
) : RecyclerView.Adapter<AppGridAdapter.VH>() {

    class VH(val root: LinearLayout, val tile: FrameLayout, val icon: ImageView, val label: TextView) :
        RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val d = parent.resources.displayMetrics.density
        val root = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt())
        }
        val tile = FrameLayout(parent.context).apply {
            elevation = 4 * d
            setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
        }
        val icon = ImageView(parent.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        tile.addView(icon)
        val label = TextView(parent.context).apply {
            textSize = 11f
            setTextColor(0xFFE2E8F0.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        root.addView(tile)
        root.addView(label)
        return VH(root, tile, icon, label)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = items[position]
        val d = holder.itemView.resources.displayMetrics.density
        val sz = (iconSizeDp * d).toInt()
        holder.tile.layoutParams = LinearLayout.LayoutParams(sz, sz)
        holder.tile.background = when (iconStyle) {
            0 -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xCC243554.toInt(), 0xAA0F172A.toInt())
            ).apply {
                cornerRadius = 15 * d
                setStroke((1 * d).toInt(), 0x44FFFFFF)
            }
            1 -> GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x991E293B.toInt())
                setStroke((1 * d).toInt(), 0x44FFFFFF)
            }
            else -> null
        }
        holder.icon.setImageDrawable(app.icon)
        holder.label.text = app.label
        holder.label.visibility = if (showLabels) View.VISIBLE else View.GONE
        holder.root.setOnClickListener { onClick(app, holder.tile) }
        holder.root.setOnLongClickListener {
            onLongClick(app)
            true
        }
    }
}
