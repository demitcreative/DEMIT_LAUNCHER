package com.bos.demit.launcher

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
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

    private val allApps = mutableListOf<AppEntry>()
    private val filteredApps = mutableListOf<AppEntry>()
    private lateinit var drawerAdapter: AppGridAdapter
    private lateinit var tvBattery: TextView
    private lateinit var tvTermuxStatus: TextView
    private lateinit var drawerOverlay: LinearLayout
    private lateinit var dockContainer: LinearLayout
    private lateinit var gestureDetector: GestureDetector

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
            tvBattery.text = "🔋 $pct%  •  🌡️ ${temp}°C"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        val d = resources.displayMetrics.density

        // Gesture Swipe Up (buka drawer) & Swipe Down (tutup drawer)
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
                if (abs(diffY) > abs(diffX) && abs(diffY) > 120 && abs(velocityY) > 120) {
                    if (diffY < 0 && drawerOverlay.visibility != View.VISIBLE) {
                        showDrawer(true)
                        return true
                    } else if (diffY > 0 && drawerOverlay.visibility == View.VISIBLE) {
                        showDrawer(false)
                        return true
                    }
                }
                return false
            }
        })

        val root = FrameLayout(this).apply {
            setBackgroundColor(0x66060B18.toInt())
        }

        // === 1. HOME SCREEN ===
        val homeLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (48 * d).toInt(), (20 * d).toInt(), (28 * d).toInt())
        }

        // Glass Card Jam & Status Baterai (upgraded neon border)
        val clockCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((22 * d).toInt(), (20 * d).toInt(), (22 * d).toInt(), (20 * d).toInt())
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0x99111C33.toInt(), 0x800B1222.toInt())
            ).apply {
                cornerRadius = 28 * d
                setStroke((1.4f * d).toInt(), 0x7738BDF8)
            }
        }

        val clock = TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "hh:mm"
            textSize = 52f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setShadowLayer(16f, 0f, 0f, 0x8838BDF8.toInt())
        }

        val dateClock = TextClock(this).apply {
            format24Hour = "EEEE, dd MMM yyyy"
            format12Hour = "EEEE, dd MMM yyyy"
            textSize = 14f
            setTextColor(0xFF93C5FD.toInt())
            gravity = Gravity.CENTER
        }

        tvBattery = TextView(this).apply {
            text = "🔋 --%  •  🌡️ --°C"
            textSize = 12f
            setTextColor(0xFFE2E8F0.toInt())
            gravity = Gravity.CENTER
            setPadding(0, (8 * d).toInt(), 0, 0)
        }

        clockCard.addView(clock)
        clockCard.addView(dateClock)
        clockCard.addView(tvBattery)
        homeLayout.addView(clockCard)

        // === TERMUX HUB CARD (v1.0.3 upgraded) ===
        val termuxCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0x990F172A.toInt(), 0x880B1325.toInt())
            ).apply {
                cornerRadius = 24 * d
                setStroke((1.2f * d).toInt(), 0x6638BDF8)
            }
        }
        val termuxLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (14 * d).toInt() }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val termuxTitle = TextView(this).apply {
            text = "⚡ TERMUX HUB"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(0xFF38BDF8.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnRefresh = TextView(this).apply {
            text = "↻"
            textSize = 16f
            setTextColor(0xFF93C5FD.toInt())
            setPadding((8 * d).toInt(), 0, (10 * d).toInt(), 0)
            setOnClickListener {
                refreshTermuxStatus()
                Toast.makeText(this@MainActivity, "Status diperbarui", Toast.LENGTH_SHORT).show()
            }
        }

        val btnCopy = TextView(this).apply {
            text = "COPY"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFE2E8F0.toInt())
            setPadding((8 * d).toInt(), (3 * d).toInt(), (8 * d).toInt(), (3 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 8 * d
                setColor(0xFF1E293B.toInt())
                setStroke((1 * d).toInt(), 0x4438BDF8)
            }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("TermuxStatus", tvTermuxStatus.text))
                Toast.makeText(this@MainActivity, "Status disalin!", Toast.LENGTH_SHORT).show()
            }
        }

        headerRow.addView(termuxTitle)
        headerRow.addView(btnRefresh)
        headerRow.addView(btnCopy)

        tvTermuxStatus = TextView(this).apply {
            text = "Memuat status..."
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFE2E8F0.toInt())
            maxLines = 3
            setPadding(0, (8 * d).toInt(), 0, (10 * d).toInt())
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        fun makeTermuxBtn(label: String, color: Int, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
                setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 14 * d
                    setColor(color)
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((3 * d).toInt(), 0, (3 * d).toInt(), 0)
                }
                setOnClickListener { onClick() }
            }
        }

        btnRow.addView(makeTermuxBtn("Termux", 0xFF1E293B.toInt()) {
            packageManager.getLaunchIntentForPackage("com.termux")?.let { startActivity(it) }
        })
        btnRow.addView(makeTermuxBtn("demit.sh", 0xFF0284C7.toInt()) {
            runTermuxCommand("/data/data/com.termux/files/usr/bin/bash", arrayOf("-lc", "~/demit.sh"), false)
        })
        btnRow.addView(makeTermuxBtn("Daemon", 0xFF0F766E.toInt()) {
            runTermuxCommand("/data/data/com.termux/files/usr/bin/bash", arrayOf("-lc", "nohup ~/.demit/daemon.sh >/dev/null 2>&1 &"), true)
        })

        termuxCard.addView(headerRow)
        termuxCard.addView(tvTermuxStatus)
        termuxCard.addView(btnRow)
        homeLayout.addView(termuxCard, termuxLp)

        // Spacer
        homeLayout.addView(View(this), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        // Petunjuk Swipe Up (tipis & elegan)
        val swipeHint = TextView(this).apply {
            text = "⌃  SWIPE ATAS UNTUK SEMUA APLIKASI"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.1f
            setTextColor(0xAA93C5FD.toInt())
            gravity = Gravity.CENTER
            setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            setOnClickListener { showDrawer(true) }
        }
        homeLayout.addView(swipeHint)

        // macOS Floating Dock (upgraded neon glass)
        dockContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xAA16223B.toInt(), 0xAA0C1426.toInt())
            ).apply {
                cornerRadius = 30 * d
                setStroke((1.4f * d).toInt(), 0x7738BDF8)
            }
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
            setBackgroundColor(0xEB070D1B.toInt())
            setPadding((16 * d).toInt(), (44 * d).toInt(), (16 * d).toInt(), (20 * d).toInt())
        }

        val drawerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (12 * d).toInt())
        }

        val etSearch = EditText(this).apply {
            hint = "Cari aplikasi..."
            setHintTextColor(0xFF94A3B8.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            setSingleLine(true)
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 22 * d
                setColor(0xFF162033.toInt())
                setStroke((1.2f * d).toInt(), 0x5538BDF8)
            }
        }
        drawerHeader.addView(etSearch, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val btnCloseDrawer = TextView(this).apply {
            text = "✕"
            textSize = 18f
            setTextColor(0xFF38BDF8.toInt())
            setPadding((14 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
            setOnClickListener { showDrawer(false) }
        }
        drawerHeader.addView(btnCloseDrawer)
        drawerOverlay.addView(drawerHeader)

        val rvApps = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 4)
        }
        drawerAdapter = AppGridAdapter(filteredApps) { app, view ->
            launchWithBounce(app.packageName, view)
        }
        rvApps.adapter = drawerAdapter
        drawerOverlay.addView(rvApps, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                filteredApps.clear()
                filteredApps.addAll(
                    if (q.isEmpty()) allApps
                    else allApps.filter { it.label.lowercase().contains(q) }
                )
                drawerAdapter.notifyDataSetChanged()
            }
        })

        root.addView(drawerOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        setContentView(root)
        loadInstalledApps()
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        refreshTermuxStatus()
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

    override fun onBackPressed() {
        if (drawerOverlay.visibility == View.VISIBLE) showDrawer(false)
    }

    override fun onDestroy() {
        super.onDestroy()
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
        filteredApps.clear()
        filteredApps.addAll(allApps)
        drawerAdapter.notifyDataSetChanged()
        buildMacOsDock()
    }

    private fun buildMacOsDock() {
        val d = resources.displayMetrics.density
        dockContainer.removeAllViews()
        val preferred = listOf("com.termux", "com.bos.demit.filemanager", "com.whatsapp", "com.android.chrome", "com.bos.demit.island")
        val dockApps = mutableListOf<AppEntry>()
        for (pkg in preferred) allApps.find { it.packageName == pkg }?.let { dockApps.add(it) }
        for (app in allApps) {
            if (dockApps.size >= 5) break
            if (dockApps.none { it.packageName == app.packageName }) dockApps.add(app)
        }
        val activeDots = setOf("com.termux", "com.bos.demit.filemanager", "com.bos.demit.island")
        for (app in dockApps) {
            val itemWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val iv = ImageView(this).apply {
                setImageDrawable(app.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
                layoutParams = LinearLayout.LayoutParams((52 * d).toInt(), (52 * d).toInt())
                setOnClickListener { launchWithBounce(app.packageName, it) }
            }
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams((5 * d).toInt(), (5 * d).toInt()).apply {
                    topMargin = (2 * d).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (app.packageName in activeDots) 0xFF38BDF8.toInt() else 0x00000000)
                }
            }
            itemWrap.addView(iv)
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
}

class AppGridAdapter(
    private val items: List<AppEntry>,
    private val onClick: (AppEntry, View) -> Unit
) : RecyclerView.Adapter<AppGridAdapter.VH>() {

    class VH(val root: LinearLayout, val icon: ImageView, val label: TextView) :
        RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val d = parent.resources.displayMetrics.density
        val root = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt())
        }
        val icon = ImageView(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt())
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val label = TextView(parent.context).apply {
            textSize = 11f
            setTextColor(0xFFE2E8F0.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        root.addView(icon)
        root.addView(label)
        return VH(root, icon, label)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = items[position]
        holder.icon.setImageDrawable(app.icon)
        holder.label.text = app.label
        holder.root.setOnClickListener { onClick(app, holder.icon) }
    }
}
