package com.tapfriends.bot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import com.tapfriends.bot.core.BotCore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * Foreground service: captures the screen (MediaProjection), runs BotCore
 * on every frame, and taps TARGET holes through the accessibility service.
 *
 * Safety rules enforced here:
 *  - never tap unless the green board is at normal brightness
 *    (rejects chat / loading / countdown screens)
 *  - never tap BOMB or SKULL classifications
 *  - per-hole tap cooldown (500 ms)
 *  - session auto-stops after 60 s of continuous play
 */
class BotService : Service() {

    private lateinit var projectionManager: MediaProjectionManager
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var analysisThread: HandlerThread? = null

    private lateinit var windowManager: WindowManager
    private var overlayAttached = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private var bombTpl: BotCore.Template? = null
    private var skullTpl: BotCore.Template? = null

    // calibration (set once an empty board frame is found)
    @Volatile private var cal: BotCore.Calibration? = null
    @Volatile private var refs: Array<FloatArray>? = null
    @Volatile private var calBright = 0.0

    private val lastTapAt = LongArray(9)
    private var taps = 0
    private var bombsSeen = 0
    private var skullsSeen = 0

    // per-hole appearance-episode state (animation-safe tapping)
    private val episodeStart = LongArray(9)       // 0 = no object visible
    private val hazardSticky = BooleanArray(9)    // hazard seen this episode → never tap
    private val stableCount = IntArray(9)         // consecutive frames with no size change
    private val prevArea = DoubleArray(9) { Double.NaN }

    @Volatile private var activeSinceMs = 0L
    @Volatile private var running = false

    private var frameBuf: ByteArray? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        showOverlay()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (running) stopSession("Stopped") else stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY

        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (data == null) {
            status = "No capture permission data"
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground()
        running = true
        BotServiceStatus.running = true
        status = "Starting capture…"

        // must happen after startForeground (startForegroundService contract)
        try {
            bombTpl = loadTemplate("bomb")
            skullTpl = loadTemplate("skull")
        } catch (e: IOException) {
            status = "Template load failed: ${e.message}"
            stopSession("Template load failed")
            return START_NOT_STICKY
        }

        projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = try {
            projectionManager.getMediaProjection(android.app.Activity.RESULT_OK, data)
        } catch (e: Exception) {
            status = "Capture denied: ${e.message}"
            running = false
            stopSelf()
            return START_NOT_STICKY
        }

        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (running) stopSession("Screen capture revoked")
            }
        }, mainHandler)

        startAnalysis()
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Bot", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = Intent(this, BotService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bot)
                .setContentTitle("TapFriends Bot")
                .setContentText("Running — tap Stop to end")
                .addAction(Notification.Action.Builder(null, "Stop", stopPending).build())
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_bot)
                .setContentTitle("TapFriends Bot")
                .setContentText("Running — tap Stop to end")
                .addAction(Notification.Action.Builder(null, "Stop", stopPending).build())
                .setOngoing(true)
                .build()
        }
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIF_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun startAnalysis() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        display?.getRealSize(size)
        val screenW = size.x
        val screenH = size.y

        imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "tapfriends-bot", screenW, screenH, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface, null, mainHandler
        )

        val thread = HandlerThread("bot-analysis").apply { start() }
        analysisThread = thread
        val handler = Handler(thread.looper)
        imageReader!!.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                handleFrame(image)
            } catch (t: Throwable) {
                status = "Error: ${t.message}"
            } finally {
                image.close()
            }
        }, handler)
    }

    private fun handleFrame(image: android.media.Image) {
        val w = image.width
        val h = image.height
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val packedStride = w * 4

        val px = frameBuf?.takeIf { it.size == packedStride * h }
            ?: ByteArray(packedStride * h).also { frameBuf = it }
        // copy rows into a packed buffer (rowStride may exceed w*4)
        if (rowStride == packedStride) {
            buf.rewind()
            buf.get(px, 0, packedStride * h)
        } else {
            for (y in 0 until h) {
                buf.position(y * rowStride)
                buf.get(px, y * packedStride, packedStride)
            }
        }

        val now = SystemClock.elapsedRealtime()
        val c = cal
        if (c == null || c.w != w || c.h != h) {
            // (re)calibrate on an empty, normally-lit board
            val found = BotCore.calibrate(px, packedStride, w, h)
            if (found != null) {
                val newRefs = Array(9) { i ->
                    BotCore.referencePatch(px, packedStride, w, h, found.holes[i])
                }
                calBright = BotCore.fieldBrightness(px, packedStride, w, h)
                refs = newRefs
                cal = found
                status = "Calibrated — waiting for the round…"
            } else {
                status = "Calibrating — open a game round…"
            }
            return
        }

        // brightness guard: reject countdown / dimmed overlays
        val bright = BotCore.fieldBrightness(px, packedStride, w, h)
        if (bright < 0 || bright < calBright * 0.75) {
            activeSinceMs = 0
            status = "Waiting for the board… (taps $taps)"
            return
        }

        // round auto-stop: 60 s of continuous active play
        if (activeSinceMs == 0L) activeSinceMs = now
        if (now - activeSinceMs > ROUND_MS) {
            stopSession("Round finished — $taps taps")
            return
        }

        val bomb = bombTpl ?: return
        val skull = skullTpl ?: return
        val refArr = refs ?: return
        val dy = BotCore.objectDy(w)
        var statusLine = "Playing — taps $taps"

        for (i in 0 until 9) {
            val hole = c.holes[i]
            val res = BotCore.classify(px, packedStride, w, h, hole, refArr[i], bomb, skull)

            if (res.action == BotCore.Action.EMPTY) {
                // object gone: reset per-episode state
                episodeStart[i] = 0L
                hazardSticky[i] = false
                stableCount[i] = 0
                prevArea[i] = Double.NaN
                continue
            }

            if (episodeStart[i] == 0L) {
                // first frame of a new appearance
                episodeStart[i] = now
                stableCount[i] = 0
                prevArea[i] = res.objArea
            } else {
                // stability gate: an object that is still animating (emerging /
                // sinking / being hit) changes size frame-to-frame. Only act on
                // objects whose silhouette has stopped changing — that is also
                // when bomb/skull sprites match their templates reliably.
                val delta = kotlin.math.abs(res.objArea - prevArea[i])
                prevArea[i] = res.objArea
                stableCount[i] = if (delta < STABLE_AREA_DELTA) stableCount[i] + 1 else 0
            }

            when (res.action) {
                BotCore.Action.BOMB -> {
                    if (!hazardSticky[i]) {
                        hazardSticky[i] = true
                        bombsSeen++
                        statusLine = "Bomb avoided ($bombsSeen)"
                    }
                }
                BotCore.Action.SKULL -> {
                    if (!hazardSticky[i]) {
                        hazardSticky[i] = true
                        skullsSeen++
                        statusLine = "Skull avoided ($skullsSeen)"
                    }
                }
                BotCore.Action.TARGET -> {
                    val stable = stableCount[i] >= STABLE_FRAMES_MIN &&
                            now - episodeStart[i] >= EMERGE_DELAY_MS
                    if (hazardSticky[i] || !stable) continue
                    if (now - lastTapAt[i] < TAP_COOLDOWN_MS) continue
                    lastTapAt[i] = now
                    // frame size == virtual display size, so 1:1 coordinates
                    val tx = hole.cx.toFloat()
                    val ty = (hole.cy + dy).toFloat()
                    if (TapAccessibilityService.tapAt(tx, ty)) {
                        taps++
                        statusLine = "Playing — taps $taps"
                        saveTapImage(px, packedStride, w, h, hole, i, res)
                    } else {
                        statusLine = "Enable the accessibility service!"
                    }
                }
                BotCore.Action.EMPTY -> Unit
            }
        }
        status = statusLine
    }

    // ------------------------------------------------------------------
    // overlay + status
    // ------------------------------------------------------------------

    @Volatile
    var status: String = "Idle"
        set(value) {
            field = value
            BotServiceStatus.status = value
            mainHandler.post { overlayView?.text = value }
        }

    private var overlayView: TextView? = null

    @Suppress("DEPRECATION")
    private fun showOverlay() {
        val tv = TextView(this)
        tv.text = "TapFriends Bot"
        tv.setTextColor(0xFFFFFFFF.toInt())
        tv.setBackgroundColor(0xCC2E7D32.toInt())
        tv.setPadding(32, 16, 32, 16)
        tv.textSize = 14f

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 16
            y = 200
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        tv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = params.x; startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - downX).toInt()
                    params.y = startY + (event.rawY - downY).toInt()
                    windowManager.updateViewLayout(v, params)
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(tv, params)
            overlayView = tv
            overlayAttached = true
        } catch (e: Exception) {
            // overlay permission missing — the bot still works, just no HUD
            overlayView = null
            overlayAttached = false
        }
    }

    // ------------------------------------------------------------------
    // lifecycle
    // ------------------------------------------------------------------

    private fun stopSession(message: String) {
        if (!running) return
        running = false
        BotServiceStatus.running = false
        status = message
        try { imageReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        analysisThread?.quitSafely()
        analysisThread = null
        mainHandler.postDelayed({
            overlayView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
            overlayView = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }, 800)
    }

    override fun onDestroy() {
        running = false
        BotServiceStatus.running = false
        try { imageReader?.close() } catch (_: Exception) {}
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        analysisThread?.quitSafely()
        overlayView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        super.onDestroy()
    }

    /**
     * Diagnostic: save the ROI of every tapped hole (with scores in the
     * filename) so a mis-tap can be pulled off the device and inspected:
     *   adb shell run-as com.tapfriends.bot ls files/taps
     */
    private fun saveTapImage(
        px: ByteArray, stride: Int, w: Int, h: Int,
        hole: BotCore.Hole, index: Int, res: BotCore.Result
    ) {
        try {
            val dir = File(filesDir, "taps").apply { mkdirs() }
            val roiR = maxOf(24, Math.round(62.0 * w / 720.0).toInt())
            val cx = hole.cx
            val cy = hole.cy + BotCore.objectDy(w)
            val x0 = maxOf(0, cx - roiR)
            val y0 = maxOf(0, cy - roiR)
            val x1 = minOf(w, cx + roiR)
            val y1 = minOf(h, cy + roiR)
            val bw = x1 - x0
            val bh = y1 - y0
            if (bw <= 0 || bh <= 0) return
            val pixels = IntArray(bw * bh)
            for (y in 0 until bh) {
                for (x in 0 until bw) {
                    val off = (y0 + y) * stride + (x0 + x) * 4
                    pixels[y * bw + x] = 0xFF000000.toInt() or
                            ((px[off].toInt() and 0xFF) shl 16) or
                            ((px[off + 1].toInt() and 0xFF) shl 8) or
                            (px[off + 2].toInt() and 0xFF)
                }
            }
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            bmp.setPixels(pixels, 0, bw, 0, 0, bw, bh)
            val name = String.format(
                Locale.US, "tap_%03d_h%d_a%02d_b%02d_s%02d.png",
                taps, index,
                (res.objArea * 100).toInt(),
                (res.bombScore * 100).toInt(),
                (res.skullScore * 100).toInt()
            )
            FileOutputStream(File(dir, name)).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bmp.recycle()
        } catch (_: Exception) {
            // diagnostics are best-effort; never break the bot over them
        }
    }

    private fun loadTemplate(name: String): BotCore.Template {
        val rgb = assets.open("$name.tpl").readBytes()
        val mask = assets.open("$name.mask").readBytes()
        val f = FloatArray(rgb.size) { (rgb[it].toInt() and 0xFF).toFloat() }
        val m = BooleanArray(mask.size) { mask[it] != 0.toByte() }
        return BotCore.Template(f, m)
    }

    companion object {
        const val ACTION_STOP = "com.tapfriends.bot.STOP"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "bot"
        private const val NOTIF_ID = 1
        private const val TAP_COOLDOWN_MS = 500L
        private const val ROUND_MS = 60_000L
        private const val EMERGE_DELAY_MS = 200L   // never tap in the first 200 ms
        private const val STABLE_FRAMES_MIN = 2    // size must be static for 2+ frames
        private const val STABLE_AREA_DELTA = 0.05 // object-area change considered "moving"
    }
}
