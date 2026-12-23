package com.bos.demit.launcher

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import android.widget.ScrollView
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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable
)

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

    private var currentPage = 0
    private var totalPages = 1
    private val cols = 4
    private val rows = 5
    private val perPage = cols * rows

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
            setBackgroundColor(0x22000000)
        }

        // Main Vertical Container (Home Pager + Search Pill + Dots + iOS Dock)
        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Horizontal Snap Pager
        pagerScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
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
        setupPagerSnap()
        mainCol.addView(pagerScroll)

        // iOS Dots Indicator + Search Pill
        val bottomChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((14 * d).toInt(), (4 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        }

        dotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (10 * d).toInt())
        }
        bottomChrome.addView(dotsRow)

        searchPill = TextView(this).apply {
            text = "⌕  Search"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xEEFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding((18 * d).toInt(), (6 * d).toInt(), (18 * d).toInt(), (6 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 20 * d
                setColor(0x55FFFFFF)
                setStroke((0.8f * d).toInt(), 0x44FFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (14 * d).toInt() }
            setOnClickListener { openSpotlight(true) }
        }
        bottomChrome.addView(searchPill)

        // iOS Floating Glass Dock
        dockContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 34 * d
                setColor(0x52FFFFFF)
                setStroke((0.8f * d).toInt(), 0x55FFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        bottomChrome.addView(dockContainer)
        mainCol.addView(bottomChrome)

        // Safe Insets (Status Bar & Navigation Bar)
        ViewCompat.setOnApplyWindowInsetsListener(mainCol) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            pagerScroll.setPadding(0, sys.top + (18 * d).toInt(), 0, 0)
            bottomChrome.setPadding(
                (14 * d).toInt(),
                (4 * d).toInt(),
                (14 * d).toInt(),
                sys.bottom + (10 * d).toInt()
            )
            insets
        }

        rootFrame.addView(mainCol)

        // Spotlight Search Overlay
        buildSpotlightOverlay(d)
        rootFrame.addView(spotlightOverlay)

        setContentView(rootFrame)
        loadInstalledApps()
    }

    private fun setupPagerSnap() {
        var downX = 0f
        pagerScroll.setOnTouchListener { v, event ->
            val screenW = resources.displayMetrics.widthPixels
            when (event.action) {
                MotionEvent.ACTION_DOWN -> downX = event.x
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val delta = downX - event.x
                    val threshold = screenW * 0.18f
                    var target = (pagerScroll.scrollX.toFloat() / screenW).roundToInt()
                    if (abs(delta) > threshold) {
                        target = if (delta > 0) currentPage + 1 else currentPage - 1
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

    private fun buildHomePages() {
        val d = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        pagesRow.removeAllViews()

        val dockSet = pinnedDock.toSet()
        val homeApps = allApps.filterNot { it.packageName in dockSet }
        totalPages = ceil(homeApps.size.toDouble() / perPage).toInt().coerceAtLeast(1)
        if (currentPage >= totalPages) currentPage = totalPages - 1

        val iconSize = (60 * d).toInt()

        for (p in 0 until totalPages) {
            val pageGrid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    screenW,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
            }

            val start = p * perPage
            val end = (start + perPage).coerceAtMost(homeApps.size)
            val pageItems = homeApps.subList(start, end)

            for (r in 0 until rows) {
                val rowLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
                    )
                }
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    if (idx < pageItems.size) {
                        val app = pageItems[idx]
                        rowLayout.addView(makeIosIconCell(app, iconSize, true))
                    } else {
                        rowLayout.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    }
                }
                pageGrid.addView(rowLayout)
            }
            pagesRow.addView(pageGrid)
        }
        updateDots()
    }

    private fun makeIosIconCell(app: AppEntry, iconSize: Int, showLabel: Boolean): LinearLayout {
        val d = resources.displayMetrics.density
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt())
        }

        val tile = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
            elevation = 6 * d
            background = GradientDrawable().apply {
                cornerRadius = iconSize * 0.23f // iOS squircle curve
                setColor(0xFFFFFFFF.toInt())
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
        }
        tile.addView(iv)
        wrap.addView(tile)

        if (showLabel) {
            val tv = TextView(this).apply {
                text = app.label
                textSize = 11.2f
                setTextColor(0xFFFFFFFF.toInt())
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
                    v.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(OvershootInterpolator(1.4f)).start()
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
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ((if (active) 7 else 6) * d).toInt(),
                    ((if (active) 7 else 6) * d).toInt()
                ).apply {
                    marginStart = (4 * d).toInt()
                    marginEnd = (4 * d).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (active) 0xFFFFFFFF.toInt() else 0x66FFFFFF)
                }
            }
            dotsRow.addView(dot)
        }
    }

    private fun launchWithIosZoom(pkg: String, view: View) {
        view.animate()
            .scaleX(1.22f)
            .scaleY(1.22f)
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
                    2 -> {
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
            setBackgroundColor(0xDC0B0F1A.toInt())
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
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            setSingleLine(true)
            setPadding((16 * d).toInt(), (11 * d).toInt(), (16 * d).toInt(), (11 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 18 * d
                setColor(0x33FFFFFF)
            }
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
                cornerRadius = sz * 0.23f
                setColor(0xFFFFFFFF.toInt())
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
            setTextColor(0xFFFFFFFF.toInt())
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
