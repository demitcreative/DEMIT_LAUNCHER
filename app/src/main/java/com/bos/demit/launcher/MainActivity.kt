package com.bos.demit.launcher

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable
)

class BatteryRingView(context: Context) : View(context) {
    var level: Int = 80
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
        }
    var isCharging: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x33FFFFFF
        strokeCap = Paint.Cap.ROUND
    }
    private val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val stroke = 5.5f * d
        bgPaint.strokeWidth = stroke
        fgPaint.strokeWidth = stroke
        fgPaint.color = when {
            isCharging -> 0xFF34D399.toInt()
            level <= 20 -> 0xFFFF453A.toInt()
            level <= 45 -> 0xFFFFD60A.toInt()
            else -> 0xFF30D158.toInt()
        }

        val pad = stroke / 2f + 2f * d
        rect.set(pad, pad, width - pad, height - pad)
        canvas.drawOval(rect, bgPaint)
        val sweep = (level / 100f) * 360f
        canvas.drawArc(rect, -90f, sweep, false, fgPaint)

        textPaint.textSize = 13f * d
        val y = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText("$level%", width / 2f, y, textPaint)
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private val allApps = mutableListOf<AppEntry>()
    private val filteredApps = mutableListOf<AppEntry>()
    private var pinnedDock = mutableListOf<String>()

    private lateinit var rootFrame: FrameLayout
    private lateinit var pagerScroll: HorizontalScrollView
    private lateinit var pagesRow: LinearLayout
    private lateinit var dotsRow: LinearLayout
    private lateinit var searchPill: TextView
    private lateinit var dockContainer: LinearLayout
    private lateinit var spotlightOverlay: LinearLayout
    private lateinit var spotlightInput: EditText
    private lateinit var spotlightRv: RecyclerView
    private lateinit var spotlightAdapter: SpotlightAdapter

    private var clockTv: TextView? = null
    private var dateTv: TextView? = null
    private var batteryRing: BatteryRingView? = null
    private var batteryLabelTv: TextView? = null

    private var currentPage = 0
    private var totalPages = 1 // termasuk App Library di halaman paling kanan
    private val cols = 4
    private val rows = 5
    private val perPage = cols * rows
    private val firstPageAppRows = 3 // sisa 2 baris atas untuk widget jam/battery/album

    // 0 = Normal, 1 = Dark, 2 = Tinted Blue-Glass
    private var iconMode = 0

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            clockHandler.postDelayed(this, 15_000L)
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            if (level >= 0 && scale > 0) {
                val pct = (level * 100f / scale).roundToInt()
                batteryRing?.level = pct
                batteryRing?.isCharging = charging
                batteryLabelTv?.text = if (charging) "Charging" else "Battery"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            val err = android.util.Log.getStackTraceString(e)
            try { File("/sdcard/Download/launcher_crash.txt").writeText(err) } catch (_: Exception) {}
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LauncherCrash", err))
            } catch (_: Exception) {}
            android.os.Process.killProcess(android.os.Process.myPid())
        }

        prefs = getSharedPreferences("demit_ios_prefs", Context.MODE_PRIVATE)
        iconMode = prefs.getInt("icon_mode", 0)
        loadDockPrefs()

        // True edge-to-edge wallpaper transparency ala iOS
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

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(0x1E000000)
        }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        pagerScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        pagesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        pagerScroll.addView(pagesRow)
        setupPagerSnapAndSpotlight()
        mainCol.addView(pagerScroll)

        // Bottom Chrome: Dots + Liquid Glass Search Pill + Liquid Glass Dock
        val bottomChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((14 * d).toInt(), (4 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        }

        dotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        bottomChrome.addView(dotsRow)

        searchPill = TextView(this).apply {
            text = "⌕  Search"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xF2FFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding((18 * d).toInt(), (6 * d).toInt(), (18 * d).toInt(), (6 * d).toInt())
            background = makeLiquidGlass(20 * d, 0x42FFFFFF, 0x70FFFFFF, d)
            elevation = 4 * d
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (14 * d).toInt() }
            setOnClickListener { openSpotlight(true) }
            setOnLongClickListener {
                cycleIconMode()
                true
            }
        }
        bottomChrome.addView(searchPill)

        dockContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding((14 * d).toInt(), (13 * d).toInt(), (14 * d).toInt(), (13 * d).toInt())
            background = makeLiquidGlass(34 * d, 0x3DFFFFFF, 0x80FFFFFF.toInt(), d)
            elevation = 10 * d
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        bottomChrome.addView(dockContainer)
        mainCol.addView(bottomChrome)

        ViewCompat.setOnApplyWindowInsetsListener(mainCol) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            pagerScroll.setPadding(0, sys.top + (12 * d).toInt(), 0, 0)
            bottomChrome.setPadding(
                (14 * d).toInt(),
                (4 * d).toInt(),
                (14 * d).toInt(),
                sys.bottom + (8 * d).toInt()
            )
            insets
        }

        rootFrame.addView(mainCol)
        buildSpotlightOverlay(d)
        rootFrame.addView(spotlightOverlay)

        setContentView(rootFrame)
        loadInstalledApps()
        try {
            registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Exception) {}
        clockHandler.post(clockTick)
    }

    override fun onDestroy() {
        super.onDestroy()
        clockHandler.removeCallbacks(clockTick)
        try { unregisterReceiver(batteryReceiver) } catch (_: Exception) {}
    }

    private fun makeLiquidGlass(radius: Float, fillColor: Int, rimColor: Int, d: Float): LayerDrawable {
        val base = GradientDrawable().apply {
            cornerRadius = radius
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            colors = intArrayOf(
                Color.argb(
                    (Color.alpha(fillColor) + 34).coerceAtMost(255),
                    Color.red(fillColor),
                    Color.green(fillColor),
                    Color.blue(fillColor)
                ),
                fillColor
            )
            setStroke((0.9f * d).toInt().coerceAtLeast(1), rimColor)
        }
        val innerHighlight = GradientDrawable().apply {
            cornerRadius = radius
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            colors = intArrayOf(0x38FFFFFF, 0x05FFFFFF, 0x00FFFFFF)
        }
        return LayerDrawable(arrayOf(base, innerHighlight))
    }

    private fun cycleIconMode() {
        iconMode = (iconMode + 1) % 3
        prefs.edit().putInt("icon_mode", iconMode).apply()
        val label = when (iconMode) {
            1 -> "iOS Mode: Dark Icons"
            2 -> "iOS Mode: Tinted Glass"
            else -> "iOS Mode: Light Icons"
        }
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
        buildHomePages()
        buildIosDock()
    }

    private fun updateClock() {
        val now = Date()
        clockTv?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        dateTv?.text = SimpleDateFormat("EEEE, d MMM", Locale.getDefault()).format(now)
    }

    private fun setupPagerSnapAndSpotlight() {
        var downX = 0f
        var downY = 0f
        pagerScroll.setOnTouchListener { _, event ->
            val screenW = resources.displayMetrics.widthPixels
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = downX - event.x
                    val dy = event.y - downY
                    // Swipe down di mana saja untuk Spotlight Search
                    if (dy > 130 && abs(dy) > abs(dx) * 1.4f && spotlightOverlay.visibility != View.VISIBLE) {
                        openSpotlight(true)
                        return@setOnTouchListener true
                    }
                    val threshold = screenW * 0.16f
                    var target = (pagerScroll.scrollX.toFloat() / screenW).roundToInt()
                    if (abs(dx) > threshold) {
                        target = if (dx > 0) currentPage + 1 else currentPage - 1
                    }
                    target = target.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                    currentPage = target
                    pagerScroll.post {
                        pagerScroll.smoothScrollTo(target * screenW, 0)
                    }
                    updateDots()
                    return@setOnTouchListener true
                }
            }
            false
        }
    }

    private fun loadDockPrefs() {
        val saved = prefs.getString("pinned_dock", "") ?: ""
        pinnedDock = if (saved.isNotBlank()) {
            saved.split(",").filter { it.isNotBlank() }.toMutableList()
        } else {
            mutableListOf(
                "com.google.android.dialer",
                "com.android.chrome",
                "com.whatsapp",
                "com.android.camera"
            )
        }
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
        filteredApps.clear()
        filteredApps.addAll(allApps)
        if (::spotlightAdapter.isInitialized) spotlightAdapter.notifyDataSetChanged()

        buildHomePages()
        buildIosDock()
    }

    private fun buildWidgetHeader(d: Float): LinearLayout {
        val stack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (14 * d).toInt()
            }
        }

        // Kiri: Clock + Date Liquid Glass Widget
        val clockCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
            background = makeLiquidGlass(24 * d, 0x360E1525, 0x60FFFFFF, d)
            elevation = 6 * d
            layoutParams = LinearLayout.LayoutParams(0, (124 * d).toInt(), 1.15f).apply {
                marginEnd = (10 * d).toInt()
            }
            setOnLongClickListener {
                cycleIconMode()
                true
            }
        }
        dateTv = TextView(this).apply {
            textSize = 11.5f
            setTextColor(0xCCFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.04f
        }
        clockTv = TextView(this).apply {
            textSize = 34f
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(6f, 0f, 2f, 0x55000000)
        }
        val albumMini = TextView(this).apply {
            text = "♫  Now Playing  •  Idle"
            textSize = 10.5f
            setTextColor(0xB8FFFFFF.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        clockCard.addView(dateTv)
        clockCard.addView(clockTv)
        clockCard.addView(albumMini)
        updateClock()

        // Kanan: Battery Ring Liquid Glass Widget
        val batCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
            background = makeLiquidGlass(24 * d, 0x360E1525, 0x60FFFFFF, d)
            elevation = 6 * d
            layoutParams = LinearLayout.LayoutParams(0, (124 * d).toInt(), 0.85f)
        }
        batteryRing = BatteryRingView(this).apply {
            layoutParams = LinearLayout.LayoutParams((68 * d).toInt(), (68 * d).toInt())
        }
        batteryLabelTv = TextView(this).apply {
            text = "Battery"
            textSize = 11f
            setTextColor(0xDDFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        batCard.addView(batteryRing)
        batCard.addView(batteryLabelTv)

        stack.addView(clockCard)
        stack.addView(batCard)
        return stack
    }

    private fun buildHomePages() {
        val d = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        pagesRow.removeAllViews()

        val dockSet = pinnedDock.toSet()
        val homeApps = allApps.filterNot { it.packageName in dockSet }

        val firstPageCapacity = firstPageAppRows * cols
        val remaining = (homeApps.size - firstPageCapacity).coerceAtLeast(0)
        val extraPages = if (remaining > 0) ceil(remaining.toDouble() / perPage).toInt() else 0
        val appPageCount = 1 + extraPages
        totalPages = appPageCount + 1 // +1 halaman paling kanan: App Library
        if (currentPage >= totalPages) currentPage = totalPages - 1

        val iconSize = (58 * d).toInt()
        var cursor = 0

        for (p in 0 until appPageCount) {
            val pageGrid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * d).toInt(), (8 * d).toInt(), (18 * d).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    screenW,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
            }

            val rowsForPage = if (p == 0) {
                pageGrid.addView(buildWidgetHeader(d))
                firstPageAppRows
            } else {
                rows
            }

            for (r in 0 until rowsForPage) {
                val rowLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
                    )
                }
                for (c in 0 until cols) {
                    if (cursor < homeApps.size) {
                        val app = homeApps[cursor++]
                        rowLayout.addView(makeIosIconCell(app, iconSize, true))
                    } else {
                        rowLayout.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    }
                }
                pageGrid.addView(rowLayout)
            }
            pagesRow.addView(pageGrid)
        }

        // Halaman paling kanan: App Library 2x2 kategori
        pagesRow.addView(buildAppLibraryPage(screenW, d))
        updateDots()
    }

    private fun buildAppLibraryPage(screenW: Int, d: Float): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * d).toInt(), (8 * d).toInt(), (18 * d).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                screenW,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Top Search Bar App Library
        val bar = TextView(this).apply {
            text = "⌕  App Library"
            textSize = 14f
            setTextColor(0xDDFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            background = makeLiquidGlass(18 * d, 0x42FFFFFF, 0x60FFFFFF, d)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (14 * d).toInt() }
            setOnClickListener { openSpotlight(true) }
        }
        page.addView(bar)

        val categories = listOf(
            "Social" to allApps.filter {
                val n = (it.label + it.packageName).lowercase()
                n.contains("whats") || n.contains("insta") || n.contains("tele") || n.contains("tiktok") || n.contains("face") || n.contains("disc") || n.contains("x.")
            },
            "Media & Music" to allApps.filter {
                val n = (it.label + it.packageName).lowercase()
                n.contains("you") || n.contains("spot") || n.contains("music") || n.contains("video") || n.contains("photo") || n.contains("cam") || n.contains("gal")
            },
            "Dev & Tools" to allApps.filter {
                val n = (it.label + it.packageName).lowercase()
                n.contains("termux") || n.contains("git") || n.contains("file") || n.contains("set") || n.contains("calc") || n.contains("clock") || n.contains("chrome")
            },
            "Recently Added" to allApps
        )

        for (pairIdx in categories.indices step 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (14 * d).toInt() }
            }
            for (k in 0..1) {
                val (title, items) = categories[pairIdx + k]
                val cardWrap = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (k == 0) marginEnd = (10 * d).toInt()
                    }
                }
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                    background = makeLiquidGlass(24 * d, 0x36FFFFFF, 0x60FFFFFF, d)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (142 * d).toInt()
                    )
                }
                val miniSize = (46 * d).toInt()
                for (r in 0..1) {
                    val mr = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
                        )
                    }
                    for (c in 0..1) {
                        val idx = r * 2 + c
                        if (idx < items.size) {
                            mr.addView(makeIosIconCell(items[idx], miniSize, false))
                        } else {
                            mr.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                        }
                    }
                    box.addView(mr)
                }
                val tv = TextView(this).apply {
                    text = title
                    textSize = 11.5f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                    setShadowLayer(4f, 0f, 1f, 0xAA000000.toInt())
                    setPadding(0, (6 * d).toInt(), 0, 0)
                }
                cardWrap.addView(box)
                cardWrap.addView(tv)
                row.addView(cardWrap)
            }
            page.addView(row)
        }
        return page
    }

    private fun makeIosIconCell(app: AppEntry, iconSize: Int, showLabel: Boolean): LinearLayout {
        val d = resources.displayMetrics.density
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding((2 * d).toInt(), (3 * d).toInt(), (2 * d).toInt(), (3 * d).toInt())
        }

        val tileBgColor = when (iconMode) {
            1 -> 0xFF1C1C1E.toInt() // iOS Dark Icons
            2 -> 0xFF102238.toInt() // iOS Tinted Glass
            else -> 0xFFFFFFFF.toInt()
        }

        val tile = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
            elevation = 5 * d
            background = GradientDrawable().apply {
                cornerRadius = iconSize * 0.235f
                setColor(tileBgColor)
                if (iconMode != 0) setStroke((0.8f * d).toInt().coerceAtLeast(1), 0x44FFFFFF)
            }
            clipToOutline = true
        }

        val iv = ImageView(this).apply {
            setImageDrawable(app.icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            if (iconMode == 2) {
                setColorFilter(0xFF7DD3FC.toInt(), android.graphics.PorterDuff.Mode.MULTIPLY)
            } else {
                clearColorFilter()
            }
        }
        tile.addView(iv)
        wrap.addView(tile)

        if (showLabel) {
            val tv = TextView(this).apply {
                text = app.label
                textSize = 11f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setShadowLayer(4f, 0f, 1.5f, 0xAA000000.toInt())
                setPadding((2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt(), 0)
            }
            wrap.addView(tv)
        }

        wrap.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.90f).scaleY(0.90f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(190).setInterpolator(OvershootInterpolator(1.45f)).start()
            }
            false
        }
        wrap.setOnClickListener { launchWithIosZoom(app.packageName, tile) }
        wrap.setOnLongClickListener {
            showAppOptions(app)
            true
        }
        return wrap
    }

    private fun buildIosDock() {
        val d = resources.displayMetrics.density
        dockContainer.removeAllViews()
        val dockApps = mutableListOf<AppEntry>()
        for (pkg in pinnedDock) {
            allApps.find { it.packageName == pkg }?.let { dockApps.add(it) }
        }
        for (app in allApps) {
            if (dockApps.size >= 4) break
            if (dockApps.none { it.packageName == app.packageName }) dockApps.add(app)
        }
        val iconSize = (58 * d).toInt()
        for (app in dockApps) {
            dockContainer.addView(makeIosIconCell(app, iconSize, false))
        }
    }

    private fun updateDots() {
        val d = resources.displayMetrics.density
        dotsRow.removeAllViews()
        for (i in 0 until totalPages) {
            val active = i == currentPage
            val isLibrary = i == totalPages - 1
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ((if (active) 7 else 6) * d).toInt(),
                    ((if (active) 7 else 6) * d).toInt()
                ).apply {
                    marginStart = (4 * d).toInt()
                    marginEnd = (4 * d).toInt()
                }
                background = GradientDrawable().apply {
                    shape = if (isLibrary) GradientDrawable.RECTANGLE else GradientDrawable.OVAL
                    cornerRadius = 2 * d
                    setColor(if (active) 0xFFFFFFFF.toInt() else 0x66FFFFFF)
                }
            }
            dotsRow.addView(dot)
        }
    }

    private fun launchWithIosZoom(pkg: String, view: View) {
        view.animate()
            .scaleX(1.24f)
            .scaleY(1.24f)
            .setDuration(110)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                packageManager.getLaunchIntentForPackage(pkg)?.let {
                    startActivity(it)
                    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                } ?: Toast.makeText(this, "Tidak bisa membuka $pkg", Toast.LENGTH_SHORT).show()
            }
            .start()
    }

    private fun showAppOptions(app: AppEntry) {
        val inDock = app.packageName in pinnedDock
        val items = arrayOf(
            "Buka ${app.label}",
            if (inDock) "Lepas dari Dock" else "Pin ke Dock",
            "Ganti Mode Ikon (Light/Dark/Tinted)",
            "Info Aplikasi"
        )
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> packageManager.getLaunchIntentForPackage(app.packageName)?.let { startActivity(it) }
                    1 -> {
                        if (inDock) {
                            pinnedDock.remove(app.packageName)
                        } else {
                            if (pinnedDock.size >= 4) pinnedDock.removeAt(0)
                            pinnedDock.add(app.packageName)
                        }
                        prefs.edit().putString("pinned_dock", pinnedDock.joinToString(",")).apply()
                        buildHomePages()
                        buildIosDock()
                    }
                    2 -> cycleIconMode()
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

    private fun buildSpotlightOverlay(d: Float) {
        spotlightOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(0xDE0B0F1A.toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPadding((16 * d).toInt(), (48 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (12 * d).toInt())
        }

        spotlightInput = EditText(this).apply {
            hint = "Search apps..."
            setHintTextColor(0xAAFFFFFF.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            setSingleLine(true)
            setPadding((16 * d).toInt(), (11 * d).toInt(), (16 * d).toInt(), (11 * d).toInt())
            background = makeLiquidGlass(18 * d, 0x33FFFFFF, 0x55FFFFFF, d)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(spotlightInput)

        val cancelBtn = TextView(this).apply {
            text = "Cancel"
            textSize = 14f
            setTextColor(0xFF60A5FA.toInt())
            setPadding((12 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt())
            setOnClickListener { openSpotlight(false) }
        }
        topRow.addView(cancelBtn)
        spotlightOverlay.addView(topRow)

        spotlightRv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 4)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        spotlightAdapter = SpotlightAdapter(filteredApps) { app, view ->
            openSpotlight(false)
            launchWithIosZoom(app.packageName, view)
        }
        spotlightRv.adapter = spotlightAdapter
        spotlightOverlay.addView(spotlightRv)

        spotlightInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                filteredApps.clear()
                if (q.isEmpty()) filteredApps.addAll(allApps)
                else filteredApps.addAll(allApps.filter { it.label.lowercase().contains(q) })
                spotlightAdapter.notifyDataSetChanged()
            }
        })
    }

    private fun openSpotlight(open: Boolean) {
        if (open) {
            spotlightInput.setText("")
            spotlightOverlay.alpha = 0f
            spotlightOverlay.translationY = -40f
            spotlightOverlay.visibility = View.VISIBLE
            spotlightOverlay.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            spotlightOverlay.animate()
                .alpha(0f)
                .translationY(-30f)
                .setDuration(160)
                .withEndAction { spotlightOverlay.visibility = View.GONE }
                .start()
        }
    }

    override fun onBackPressed() {
        if (spotlightOverlay.visibility == View.VISIBLE) {
            openSpotlight(false)
        }
    }
}

class SpotlightAdapter(
    private val items: List<AppEntry>,
    private val onClick: (AppEntry, View) -> Unit
) : RecyclerView.Adapter<SpotlightAdapter.VH>() {

    class VH(val root: LinearLayout, val tile: FrameLayout, val icon: ImageView, val label: TextView) :
        RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val d = parent.resources.displayMetrics.density
        val root = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt())
        }
        val sz = (56 * d).toInt()
        val tile = FrameLayout(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = GradientDrawable().apply {
                cornerRadius = sz * 0.235f
                setColor(Color.WHITE)
            }
            clipToOutline = true
        }
        val icon = ImageView(parent.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        tile.addView(icon)
        val label = TextView(parent.context).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (5 * d).toInt(), 0, 0)
        }
        root.addView(tile)
        root.addView(label)
        return VH(root, tile, icon, label)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = items[position]
        holder.icon.setImageDrawable(app.icon)
        holder.label.text = app.label
        holder.root.setOnClickListener { onClick(app, holder.tile) }
    }
}
