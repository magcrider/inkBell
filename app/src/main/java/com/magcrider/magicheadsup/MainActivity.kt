package com.magcrider.magicheadsup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val TEST_CHANNEL = "mhu_test"
    private var inRepairMode = false

    private val requestNotifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // If already set up and opened normally (not from settings button), go straight to panel
        val fromSettings = intent.getBooleanExtra("show_settings", false)
        if (!fromSettings && allPermissionsGranted()) {
            launchPanel()
            return
        }

        setupOnboardingButtons()
        setupSettingsSection()
        createTestChannel()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (inRepairMode) {
            inRepairMode = false
            showSection(settings = true)
            return
        }
        // Return to the notification panel when leaving settings
        val fromSettings = intent.getBooleanExtra("show_settings", false)
        if (fromSettings || allPermissionsGranted()) {
            startService(Intent(this, OverlayService::class.java).apply { action = "SHOW_PANEL" })
        }
        super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val fromSettings = intent.getBooleanExtra("show_settings", false)
        if (!fromSettings) {
            launchPanel()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSections()
    }

    // ── Section management ─────────────────────────────────────────────────────

    private fun refreshSections() {
        if (allPermissionsGranted()) {
            showSection(settings = true)
        } else {
            showSection(settings = false)
            updateOnboardingStatus()
        }
    }

    private fun showSection(settings: Boolean) {
        findViewById<View>(R.id.section_onboarding).visibility =
            if (!settings) View.VISIBLE else View.GONE
        findViewById<View>(R.id.section_settings).visibility =
            if (settings) View.VISIBLE else View.GONE
    }

    // ── Onboarding ─────────────────────────────────────────────────────────────

    private fun setupOnboardingButtons() {
        findViewById<Button>(R.id.btn_grant_overlay).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        }
        findViewById<Button>(R.id.btn_grant_listener).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<Button>(R.id.btn_start).setOnClickListener {
            launchPanel()
        }
    }

    private fun updateOnboardingStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasListener = isNotificationListenerEnabled()
        findViewById<TextView>(R.id.tv_overlay_status).text =
            if (hasOverlay) getString(R.string.granted) else getString(R.string.not_granted)
        findViewById<TextView>(R.id.tv_listener_status).text =
            if (hasListener) getString(R.string.granted) else getString(R.string.not_granted)
        findViewById<Button>(R.id.btn_grant_overlay).isEnabled = !hasOverlay
        findViewById<Button>(R.id.btn_grant_listener).isEnabled = !hasListener
        findViewById<Button>(R.id.btn_start).isEnabled = hasOverlay && hasListener
    }

    // ── Settings ───────────────────────────────────────────────────────────────

    private fun setupSettingsSection() {
        val prefs = getSharedPreferences("mhu_prefs", MODE_PRIVATE)
        val switchIcon = findViewById<Switch>(R.id.switch_show_icon)
        switchIcon.isChecked = prefs.getBoolean("show_icon", true)
        switchIcon.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("show_icon", checked).apply()
            startService(Intent(this, OverlayService::class.java).apply {
                action = "UPDATE_SETTINGS"
            })
        }

        // Font size slider
        val scaleLabels = arrayOf("XS", "Small", "Normal", "Large", "XL", "XXL", "Max")
        val tvFontLabel = findViewById<TextView>(R.id.tv_font_label)
        val seekFont = findViewById<SeekBar>(R.id.seek_font_scale)
        val savedIndex = prefs.getInt("font_scale_index", 2)
        seekFont.progress = savedIndex
        tvFontLabel.text = scaleLabels[savedIndex]
        seekFont.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                tvFontLabel.text = scaleLabels[progress]
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {
                prefs.edit().putInt("font_scale_index", sb.progress).apply()
            }
        })

        // Show test section only in debug builds
        findViewById<View>(R.id.section_test).visibility =
            if (BuildConfig.DEBUG) View.VISIBLE else View.GONE

        // Repair button — show onboarding section again
        findViewById<Button>(R.id.btn_repair).setOnClickListener {
            inRepairMode = true
            showSection(settings = false)
            updateOnboardingStatus()
        }

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        findViewById<Button>(R.id.btn_test_single).setOnClickListener {
            postNotif(nm, 1, "Reminder", "Don't forget your 3pm meeting")
        }
        findViewById<Button>(R.id.btn_test_group).setOnClickListener {
            postNotif(nm, 10, "WhatsApp", "Hey! Are you coming tonight?")
            postNotif(nm, 11, "WhatsApp", "Just send me a message when ready")
            postNotif(nm, 12, "WhatsApp", "Ok I'll wait")
        }
        findViewById<Button>(R.id.btn_test_mixed).setOnClickListener {
            postNotif(nm, 20, "Gmail", "Your order has shipped")
            postNotif(nm, 21, "Slack", "New message in #general")
            postNotif(nm, 22, "Calendar", "Meeting starts in 15 minutes")
        }
        findViewById<Button>(R.id.btn_test_clear).setOnClickListener {
            (10..22).forEach { nm.cancel(it) }
            nm.cancel(1)
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private fun launchPanel() {
        startService(Intent(this, OverlayService::class.java).apply { action = "SHOW_PANEL" })
        finish()
    }

    private fun allPermissionsGranted() =
        Settings.canDrawOverlays(this) && isNotificationListenerEnabled()

    private fun isNotificationListenerEnabled(): Boolean {
        val cn = ComponentName(this, NotificationService::class.java)
        val flat = Settings.Secure.getString(contentResolver,
            "enabled_notification_listeners") ?: return false
        return flat.contains(cn.flattenToString())
    }

    private fun createTestChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(TEST_CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(
                TEST_CHANNEL, "MagicHeadsUp Tests", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun postNotif(nm: NotificationManager, id: Int, title: String, text: String) {
        val n = NotificationCompat.Builder(this, TEST_CHANNEL)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .build()
        nm.notify(id, n)
    }
}
