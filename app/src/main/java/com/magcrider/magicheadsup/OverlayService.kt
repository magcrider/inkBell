package com.magicbit.inkbell

import android.app.*
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.graphics.Typeface
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.view.*
import android.widget.*
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.*

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private val ui = Handler(Looper.getMainLooper())

    private var iconView: View? = null
    private var panelView: View? = null
    private var isPanelVisible = false
    private val groupExpanded = mutableMapOf<String, Boolean>()
    private var fontScale = 1.0f
    private val iconCache = mutableMapOf<String, android.graphics.drawable.Drawable>()

    companion object {
        const val CHANNEL_ID = "inkbell"
        const val NOTIF_ID = 1
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "SHOW_PANEL" -> ui.post { if (isPanelVisible) hidePanel() else showPanel() }
            "UPDATE_SETTINGS" -> ui.post { applyIconVisibility() }
        }
        return START_STICKY
    }

    private fun applyIconVisibility() {
        val prefs = getSharedPreferences("inkbell_prefs", MODE_PRIVATE)
        val show = prefs.getBoolean("show_icon", false)
        val iconExists = iconView != null
        if (show && !iconExists) {
            addFloatingIcon()
        } else if (!show && iconExists) {
            iconView?.let { runCatching { wm.removeView(it) } }
            iconView = null
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        runCatching {
            startForeground(NOTIF_ID, buildForegroundNotif(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        }
        val prefs = getSharedPreferences("inkbell_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("show_icon", false)) runCatching { addFloatingIcon() }
        NotificationRepository.onChange = { ui.post { onNotificationsChanged() } }
    }

    override fun onDestroy() {
        NotificationRepository.onChange = null
        ui.removeCallbacksAndMessages(null)
        panelView?.let { runCatching { wm.removeView(it) }; panelView = null; isPanelVisible = false }
        iconView?.let { runCatching { wm.removeView(it) }; iconView = null }
        super.onDestroy()
    }

    private val refreshRunnable = Runnable {
        if (isPanelVisible) refreshPanelList()
    }

    private fun onNotificationsChanged() {
        // Debounce: rapid bursts of notifications collapse into one rebuild
        ui.removeCallbacks(refreshRunnable)
        ui.postDelayed(refreshRunnable, 150)
    }

    // ── Floating icon ──────────────────────────────────────────────────────────

    private fun addFloatingIcon() {
        // Clean up any stale reference before adding (handles force-kill restarts)
        iconView?.let { runCatching { wm.removeView(it) } }
        iconView = null
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_icon, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 16; y = 200 }
        setupDrag(view, params)
        view.setOnClickListener { if (isPanelVisible) hidePanel() else showPanel() }
        iconView = view
        wm.addView(view, params)
    }

    private fun setupDrag(view: View, params: WindowManager.LayoutParams) {
        var startX = 0f; var startY = 0f; var moved = false
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startX = e.rawX; startY = e.rawY; moved = false; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX; val dy = e.rawY - startY
                    if (!moved && (kotlin.math.abs(dx) > 8 || kotlin.math.abs(dy) > 8)) moved = true
                    if (moved) {
                        params.x -= dx.toInt(); params.y += dy.toInt()
                        wm.updateViewLayout(view, params)
                        startX = e.rawX; startY = e.rawY
                    }
                    moved
                }
                MotionEvent.ACTION_UP -> moved
                else -> false
            }
        }
    }

    // ── Panel ──────────────────────────────────────────────────────────────────

    private fun showPanel() {
        if (isPanelVisible) return
        panelView?.let { runCatching { wm.removeView(it) }; panelView = null }
        val scaleValues = floatArrayOf(0.85f, 1.0f, 1.15f, 1.3f, 1.5f, 1.7f, 2.0f)
        val idx = getSharedPreferences("inkbell_prefs", MODE_PRIVATE).getInt("font_scale_index", 2)
        fontScale = scaleValues[idx.coerceIn(0, scaleValues.size - 1)]
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )

        view.isFocusable = true; view.isFocusableInTouchMode = true; view.requestFocus()
        view.setOnKeyListener { _, code, e ->
            if (code == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
                hidePanel(); true
            } else false
        }

        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vX: Float, vY: Float): Boolean {
                if (vY < -600) { hidePanel(); return true }
                return false
            }
        })
        view.setOnTouchListener { _, e -> gd.onTouchEvent(e) }
        view.findViewById<View>(R.id.panel_card).setOnClickListener { }

        panelView = view
        populateList(view.findViewById(R.id.notification_list))

        wm.addView(view, params)
        isPanelVisible = true
    }

    private fun refreshPanelList() {
        val list = panelView?.findViewById<LinearLayout>(R.id.notification_list) ?: return
        populateList(list)
    }

    private fun populateList(container: LinearLayout) {
        container.removeAllViews()
        val all = NotificationRepository.getAll()

        if (all.isEmpty()) {
            val tv = TextView(this).apply {
                text = getString(R.string.no_notifications)
                textSize = 16f; setTextColor(Color.parseColor("#FF666666"))
                setPadding(dp(16), dp(32), dp(16), dp(32))
                gravity = Gravity.CENTER
            }
            container.addView(tv)
            addManageButton(container)
            return
        }

        val alerting = all.filter { !it.isSilent }.groupBy { it.packageName }
        val silent = all.filter { it.isSilent }.groupBy { it.packageName }

        alerting.forEach { (pkg, items) ->
            container.addView(buildGroupCard(pkg, items, container))
        }

        if (silent.isNotEmpty()) {
            container.addView(buildSectionLabel("Silent"))
            silent.forEach { (pkg, items) ->
                container.addView(buildGroupCard(pkg, items, container))
            }
        }

        addManageButton(container)
    }

    // ── Group card (3-column: icon | content | time+caret) ────────────────────

    private fun buildGroupCard(
        pkg: String,
        items: List<NotificationItem>,
        listContainer: LinearLayout
    ): View {
        val expanded = groupExpanded.getOrDefault(pkg, true)
        val isSingle = items.size == 1

        // Outer card: HORIZONTAL — 3 columns
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = dp(16).toFloat()
            }
            elevation = dp(2).toFloat()
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), 0, dp(16), dp(12)) }
        }

        // Column 1: App icon, vertically centered to full card height
        val iconImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                gravity = Gravity.CENTER_VERTICAL
                setMargins(dp(12), dp(10), dp(8), dp(10))
            }
        }
        loadIcon(pkg, iconImg)
        card.addView(iconImg)

        // Column 2: Notification content (weight=1)
        val contentCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
        }
        when {
            isSingle -> contentCol.addView(buildNotifContent(items[0]))
            expanded -> items.forEachIndexed { i, item ->
                contentCol.addView(buildNotifContent(item))
                if (i < items.size - 1) contentCol.addView(buildSeparator())
            }
            else -> {
                // Collapsed: bold title previews
                val topPad = dp(8)
                items.take(3).forEachIndexed { i, item ->
                    val spannable = SpannableStringBuilder()
                        .append(item.title, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        .append("  ${item.text}")
                    contentCol.addView(TextView(this).apply {
                        text = spannable
                        textSize = 13f * fontScale
                        setTextColor(Color.parseColor("#FF333333"))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, if (i == 0) topPad else dp(2), dp(8), dp(2))
                    })
                }
                val spacer = View(this)
                spacer.layoutParams = LinearLayout.LayoutParams(1, dp(8))
                contentCol.addView(spacer)
            }
        }
        card.addView(contentCol)

        // Column 3: Caret badge on top, time below — top-aligned, fixed width
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumWidth = dp(52)
            layoutParams = LinearLayout.LayoutParams(
                dp(52),
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(4), dp(10), dp(12), dp(10))
            }
        }
        if (!isSingle) {
            val tvCount = TextView(this).apply {
                text = "${items.size} ${if (expanded) "▲" else "▼"}"
                textSize = 12f * fontScale
                setTextColor(Color.parseColor("#FF555555"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FFE0E0E0"))
                    cornerRadius = dp(12).toFloat()
                }
                setPadding(dp(10), dp(3), dp(10), dp(3))
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { groupExpanded[pkg] = !expanded; refreshPanelList() }
            }
            rightCol.addView(tvCount)
        }
        rightCol.addView(TextView(this).apply {
            text = relativeTime(items.maxOf { it.timestamp })
            textSize = 11f * fontScale
            setTextColor(Color.parseColor("#FF999999"))
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, 0) }
        })
        card.addView(rightCol)

        // Tap collapsed card anywhere to expand
        if (!isSingle && !expanded) {
            card.setOnClickListener { groupExpanded[pkg] = true; refreshPanelList() }
        }
        // Swipe icon or right column area to dismiss entire group
        setupGroupSwipe(card, listContainer, items)

        return card
    }

    private fun loadIcon(pkg: String, imageView: ImageView) {
        iconCache[pkg]?.let { imageView.setImageDrawable(it); return }
        // Synchronous load — packageManager.getApplicationIcon reads from system cache, very fast
        val d = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
        d?.let { iconCache[pkg] = it; imageView.setImageDrawable(it) }
    }

    private fun buildNotifContent(item: NotificationItem): View {
        val row = LayoutInflater.from(this).inflate(R.layout.item_notification, null, false)
        row.findViewById<TextView>(R.id.tv_title).also { it.text = item.title; it.textSize = 14f * fontScale }
        row.findViewById<TextView>(R.id.tv_text).also { it.text = item.text; it.textSize = 13f * fontScale }
        setupItemSwipe(row,
            onDismiss = {
                (row.parent as? ViewGroup)?.removeView(row)
                NotificationService.instance?.dismiss(item.key)
            },
            onTap = {
                openNotification(item)
                NotificationService.instance?.dismiss(item.key)
                hidePanel()
            }
        )
        return row
    }

    private fun buildSeparator(): View {
        val v = View(this)
        v.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
        ).apply { setMargins(0, 0, 0, 0) }
        v.setBackgroundColor(Color.parseColor("#FFE8E8E8"))
        return v
    }

    private fun buildSectionLabel(text: String): View {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 13f * fontScale
        tv.setTextColor(Color.WHITE)
        tv.setPadding(dp(16), dp(12), dp(16), dp(4))
        return tv
    }

    private fun addManageButton(container: LinearLayout) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), dp(4), dp(16), dp(16)) }
        }

        fun cardButton(label: String, startMargin: Int, endMargin: Int, onClick: () -> Unit) =
            Button(this).apply {
                text = label
                textSize = 13f * fontScale
                setTextColor(Color.parseColor("#FF333333"))
                background = GradientDrawable().apply {
                    setColor(Color.WHITE); cornerRadius = dp(16).toFloat()
                }
                elevation = dp(2).toFloat()
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(startMargin, 0, endMargin, 0) }
                setOnClickListener { onClick() }
            }

        row.addView(cardButton(getString(R.string.manage), 0, dp(6)) {
            startActivity(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            hidePanel()
        })
        row.addView(cardButton(getString(R.string.settings), dp(6), 0) {
            startActivity(Intent(this@OverlayService, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("show_settings", true)
            })
            hidePanel()
        })
        container.addView(row)
    }

    private fun hidePanel() {
        val view = panelView ?: return
        runCatching { wm.removeView(view) }
        panelView = null
        isPanelVisible = false
    }

    // ── Swipe gestures ─────────────────────────────────────────────────────────

    // Swipe individual notification row
    private fun setupItemSwipe(card: View, onDismiss: () -> Unit, onTap: () -> Unit) {
        var startX = 0f; var isDragging = false
        var dismissed = false
        card.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startX = e.rawX; isDragging = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX
                    if (!isDragging && kotlin.math.abs(dx) > 16) {
                        isDragging = true
                        scrollViewParent(v)?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (isDragging) {
                        v.translationX = dx
                        v.alpha = 1f - minOf(kotlin.math.abs(dx) / (v.width.coerceAtLeast(1) * 0.6f), 1f)
                    }
                    isDragging
                }
                MotionEvent.ACTION_CANCEL -> {
                    // View removed mid-gesture — reset cleanly, never dismiss
                    scrollViewParent(v)?.requestDisallowInterceptTouchEvent(false)
                    v.translationX = 0f; v.alpha = 1f; isDragging = false
                    true
                }
                MotionEvent.ACTION_UP -> {
                    scrollViewParent(v)?.requestDisallowInterceptTouchEvent(false)
                    if (isDragging) {
                        val threshold = v.width.coerceAtLeast(1) * 0.35f
                        if (kotlin.math.abs(v.translationX) > threshold && !dismissed) {
                            dismissed = true
                            v.visibility = View.INVISIBLE
                            runCatching { onDismiss() }
                        } else {
                            v.translationX = 0f; v.alpha = 1f
                        }
                        isDragging = false
                    } else {
                        onTap()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // Swipe entire group card to dismiss all notifications in the group
    private fun setupGroupSwipe(
        card: View,
        listContainer: LinearLayout,
        items: List<NotificationItem>
    ) {
        var startX = 0f; var isDragging = false
        card.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startX = e.rawX; isDragging = false; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX
                    if (!isDragging && kotlin.math.abs(dx) > 16) {
                        isDragging = true
                        scrollViewParent(v)?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (isDragging) {
                        v.translationX = dx
                        v.alpha = 1f - minOf(kotlin.math.abs(dx) / (v.width * 0.6f), 1f)
                    }
                    isDragging
                }
                MotionEvent.ACTION_CANCEL -> {
                    scrollViewParent(v)?.requestDisallowInterceptTouchEvent(false)
                    v.translationX = 0f; v.alpha = 1f; isDragging = false; false
                }
                MotionEvent.ACTION_UP -> {
                    scrollViewParent(v)?.requestDisallowInterceptTouchEvent(false)
                    val wasD = isDragging; isDragging = false
                    if (wasD && kotlin.math.abs(v.translationX) > v.width.coerceAtLeast(1) * 0.35f) {
                        v.visibility = View.INVISIBLE
                        runCatching { items.forEach { NotificationService.instance?.dismiss(it.key) } }
                    } else if (wasD) {
                        v.translationX = 0f; v.alpha = 1f
                    }
                    wasD
                }
                else -> false
            }
        }
    }

    private fun scrollViewParent(v: View): android.widget.ScrollView? {
        var p = v.parent
        while (p != null) {
            if (p is android.widget.ScrollView) return p
            p = p.parent
        }
        return null
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    @SuppressLint("NewApi")
    private fun openNotification(item: NotificationItem) {
        val pi = item.contentIntent ?: run { launchApp(item.packageName); return }

        val success = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // API 34+ (Android 14+): explicitly permit background activity launch
                // This is the correct way to fire notification contentIntents from a service
                val opts = ActivityOptions.makeBasic().apply {
                    setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                }
                pi.send(this, 0, null, null, null, null, opts.toBundle())
            } else {
                // API 33: best-effort send; may be blocked by background launch restrictions
                pi.send()
            }
            true
        }.getOrDefault(false)

        if (!success) launchApp(item.packageName)
    }

    private fun launchApp(pkg: String) {
        packageManager.getLaunchIntentForPackage(pkg)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            ?.let { startActivity(it) }
    }

    private fun relativeTime(ts: Long): String {
        val diffMin = (System.currentTimeMillis() - ts) / 60000
        return when {
            diffMin < 1 -> "Now"
            diffMin < 60 -> "${diffMin}m"
            else -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL_ID, "inkBell", NotificationManager.IMPORTANCE_LOW)
            .apply { description = "Overlay service" }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    private fun buildForegroundNotif(): Notification {
        val pi = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.service_running))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pi)
            .build()
    }
}
