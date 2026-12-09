package com.tapfriends.bot

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Three-step setup flow:
 *   1. "display over other apps" permission (for the draggable status HUD)
 *   2. accessibility service enabled (for performing taps)
 *   3. screen capture consent (MediaProjection) -> starts BotService
 */
class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var startButton: Button
    private val handler = Handler(Looper.getMainLooper())
    private var awaitingCapture = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        root.addView(TextView(this).apply {
            text = "TapFriends Bot"
            textSize = 28f
            gravity = Gravity.CENTER
        })

        root.addView(TextView(this).apply {
            text = "Plays the whack-a-mole round automatically.\n" +
                    "Taps avatars and mice — never bombs or skulls."
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 48)
        })

        statusText = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 32)
        }
        root.addView(statusText)

        startButton = Button(this).apply {
            textSize = 18f
            setOnClickListener { onStartClicked() }
        }
        root.addView(startButton)

        setContentView(root)

        requestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        handler.post(poll)
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    private val poll = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 700)
        }
    }

    // ------------------------------------------------------------------
    // state
    // ------------------------------------------------------------------

    private fun overlayGranted(): Boolean = Settings.canDrawOverlays(this)

    private fun accessibilityGranted(): Boolean {
        val flat = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = ComponentName(this, TapAccessibilityService::class.java).flattenToString()
        val expectedShort = "${packageName}/${TapAccessibilityService::class.java.name}"
        return flat.split(':').any { it == expected || it == expectedShort }
    }

    private fun botRunning(): Boolean = BotServiceStatus.running

    private fun refresh() {
        statusText.text = when {
            !overlayGranted() ->
                "Step 1/3: allow “Display over other apps”\n(used for the status bubble)"
            !accessibilityGranted() ->
                "Step 2/3: enable the accessibility service\n“TapFriends Bot Tapper”"
            botRunning() ->
                "Bot running: ${BotServiceStatus.status}\n\nOpen the game and start a round!"
            else ->
                "Ready. Tap Start, then approve screen capture.\n" +
                "Keep the screen on during the round."
        }
        startButton.text = if (botRunning()) "Stop bot" else "Start bot"
    }

    private fun onStartClicked() {
        when {
            botRunning() -> {
                val intent = Intent(this, BotService::class.java).apply {
                    action = BotService.ACTION_STOP
                }
                startService(intent)
            }
            !overlayGranted() -> {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivityForResult(intent, REQ_OVERLAY)
            }
            !accessibilityGranted() -> {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            else -> {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                        as MediaProjectionManager
                startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
            }
        }
    }

    // ------------------------------------------------------------------
    // results
    // ------------------------------------------------------------------

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_CAPTURE -> {
                if (resultCode == Activity.RESULT_OK && data != null) {
                    val intent = Intent(this, BotService::class.java).apply {
                        putExtra(BotService.EXTRA_RESULT_DATA, data)
                    }
                    if (Build.VERSION.SDK_INT >= 26) {
                        startForegroundService(intent)
                    } else {
                        startService(intent)
                    }
                    awaitingCapture = false
                    // leave the app so the game is visible
                    moveTaskToBack(true)
                } else {
                    statusText.text = "Screen capture cancelled."
                    awaitingCapture = false
                }
            }
        }
        refresh()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    companion object {
        private const val REQ_OVERLAY = 10
        private const val REQ_CAPTURE = 11
        private const val REQ_NOTIF = 12
    }
}

/** Cross-object status shared with BotService (same process). */
object BotServiceStatus {
    @Volatile var running: Boolean = false
    @Volatile var status: String = "Idle"
}
