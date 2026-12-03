package com.xrecord.capture

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import android.os.SystemClock

class XRecordCaptureService : Service() {
    companion object {
        const val ACTION_START = "com.xrecord.START"
        const val ACTION_STOP = "com.xrecord.STOP"
        const val ACTION_DETECTED = "com.xrecord.DETECTED"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "resultData"
        private const val CHANNEL = "xrecord_monitor"
        private const val NOTIFICATION_ID = 7401
        const val ACTION_DOT_START = "com.xrecord.DOT_START"
        const val ACTION_DOT_STOP = "com.xrecord.DOT_STOP"
        const val ACTION_DOT_REFRESH = "com.xrecord.DOT_REFRESH"
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var handler: Handler? = null
    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null
    private var status: TextView? = null
    private var play: Button? = null
    private var dotButton: Button? = null
    private var dotView: View? = null
    private var dotEnabled = false
    private var minimized = false
    private var previous: IntArray? = null
    private var lastDetection = 0L
    private var screenW = 0
    private var screenH = 0
    private var density = 1
    @Volatile private var playing = false
    private var count = 0
    private var sensitivity = 10
    private var tapX = 540
    private var tapY = 1200
    private var tapDelayMs = 0
    @Volatile private var mode = 0 // 0=change, 1=color tap, 2=color hold
    private var colorPresent = false
    private var colorHitFrames = 0
    private var colorMissFrames = 0

    // RGB Euclidean distance is stricter than independent per-channel checks.
    private fun isPaletteColor(pixel: Int, palette: IntArray, tolerance: Int): Boolean {
        val r = (pixel shr 16) and 255
        val g = (pixel shr 8) and 255
        val b = pixel and 255
        val maxDistanceSquared = tolerance * tolerance
        return palette.any { target ->
            val dr = r - ((target shr 16) and 255)
            val dg = g - ((target shr 8) and 255)
            val db = b - (target and 255)
            dr * dr + dg * dg + db * db <= maxDistanceSquared
        }
    }

    private fun samplePaletteMatch(
        buffer: java.nio.ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        centerX: Int,
        centerY: Int,
        palette: IntArray,
        tolerance: Int
    ): Boolean {
        var matches = 0
        var samples = 0
        // A 3x3 patch prevents a single coincidental pixel from triggering.
        for (dy in -1..1) for (dx in -1..1) {
            val x = (centerX + dx * 6).coerceIn(0, screenW - 1)
            val y = (centerY + dy * 6).coerceIn(0, screenH - 1)
            val index = y * rowStride + x * pixelStride
            if (index >= 0 && index + 2 < buffer.capacity()) {
                val r = buffer.get(index).toInt() and 255
                val g = buffer.get(index + 1).toInt() and 255
                val b = buffer.get(index + 2).toInt() and 255
                val pixel = (r shl 16) or (g shl 8) or b
                samples++
                if (isPaletteColor(pixel, palette, tolerance)) matches++
            }
        }
        return samples >= 7 && matches >= 6
    }

    private val loop = object : Runnable {
        override fun run() {
            if (playing) sampleFrame()
            handler?.postDelayed(this, 70)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_DOT_START -> { setDotEnabled(true); return START_STICKY }
            ACTION_DOT_STOP -> { setDotEnabled(false); if (projection == null) stopSelf(); return START_NOT_STICKY }
            ACTION_DOT_REFRESH -> { refreshCenterDot(); if (projection == null && !dotEnabled) stopSelf(); return START_NOT_STICKY }
            ACTION_START -> {
                createChannel()
                startForeground(NOTIFICATION_ID, notification("Захват экрана запущен"))
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                if (data != null && projection == null) startCapture(code, data)
            }
        }
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "XRecord мониторинг", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(message: String): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return b.setContentTitle("XRecord").setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
    }

    private fun startCapture(code: Int, data: Intent) {
        try {
            val m = resources.displayMetrics
            screenW = m.widthPixels
            screenH = m.heightPixels
            density = m.densityDpi
            val prefs = getSharedPreferences("xrecord", Context.MODE_PRIVATE)
            sensitivity = prefs.getInt("sensitivity", 10).coerceIn(1, 60)
            tapX = prefs.getInt("tap_x", screenW / 2).coerceIn(0, screenW - 1)
            tapY = prefs.getInt("tap_y", (screenH * 2 / 3)).coerceIn(0, screenH - 1)
            tapDelayMs = prefs.getInt("tap_delay_ms", 0).coerceIn(0, 2000)
            mode = 0
            prefs.edit().putInt("mode", 0).apply()
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            projection = manager.getMediaProjection(code, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 3)
            display = projection?.createVirtualDisplay(
                "XRecordCapture", screenW, screenH, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, null
            )
            handler = Handler(Looper.getMainLooper())
            showPanel()
            setPlaying(false)
            if (getSharedPreferences("xrecord", Context.MODE_PRIVATE).getBoolean("dot_enabled", false)) setDotEnabled(true)
            handler?.post(loop)
        } catch (_: Exception) { stopSelf() }
    }

    private fun showPanel() {
        if (!Settings.canDrawOverlays(this)) return
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(6, 5, 6, 5)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF0181F2B.toInt()); cornerRadius = 14f
                setStroke(1, 0xFF394557.toInt())
            }
            elevation = 12f
        }
        fun compactButton(label: String): Button = Button(this).apply {
            text = label; textSize = 14f; minWidth = 38; minimumWidth = 38
            minHeight = 38; minimumHeight = 38; isAllCaps = false
            setPadding(0, 0, 0, 0)
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF293648.toInt())
            setTextColor(0xFFFFFFFF.toInt())
        }
        val firstButton = compactButton("▶")
        firstButton.contentDescription = "Запуск или пауза режима изменения"
        firstButton.setOnClickListener { setPlaying(!playing) }
        val secondButton = compactButton("▶")
        secondButton.contentDescription = "Показать или скрыть центральную точку"
        secondButton.setOnClickListener { setDotEnabled(!dotEnabled) }
        val minimizeButton = compactButton("—")
        val closeButton = compactButton("×")
        box.addView(firstButton)
        box.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(5, 1) })
        box.addView(secondButton)
        box.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(5, 1) })
        box.addView(minimizeButton)
        box.addView(closeButton)
        minimizeButton.setOnClickListener {
            minimized = !minimized
            firstButton.visibility = if (minimized) View.GONE else View.VISIBLE
            secondButton.visibility = if (minimized) View.GONE else View.VISIBLE
            minimizeButton.text = if (minimized) "□" else "—"
        }
        closeButton.setOnClickListener { stopSelf() }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 18; y = 170 }
        box.setOnTouchListener(object : View.OnTouchListener {
            var rawX = 0f; var rawY = 0f; var oldX = 0; var oldY = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { rawX=e.rawX; rawY=e.rawY; oldX=params.x; oldY=params.y; return true }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = oldX + (rawX-e.rawX).toInt()
                        params.y = oldY + (e.rawY-rawY).toInt()
                        try { wm?.updateViewLayout(box, params) } catch (_: Exception) {}
                        return true
                    }
                }
                return false
            }
        })
        try {
            wm?.addView(box, params)
            panel = box
            play = firstButton
            dotButton = secondButton
        } catch (_: Exception) {}
    }

    private fun setMode(value: Int) {
        mode = 0
        getSharedPreferences("xrecord", Context.MODE_PRIVATE).edit().putInt("mode", mode).apply()
        previous = null
        colorPresent = false
        colorHitFrames = 0
        colorMissFrames = 0
        XRecordAccessibilityService.releaseHold()
        status?.text = "С ИЗМЕНЕНИЕМ"
    }

    private fun setPlaying(value: Boolean) {
        playing = value
        previous = null
        if (value) XRecordAccessibilityService.arm() else XRecordAccessibilityService.disarm()
        status?.text = if (value) "АКТИВНО" else "ПАУЗА"
        play?.text = if (value) "Ⅱ" else "▶"
        if (!value) {
            XRecordAccessibilityService.releaseHold()
            colorPresent = false
            colorHitFrames = 0
            colorMissFrames = 0
        }
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(if (value) "Обнаружение включено" else "Пауза"))
    }


    private fun setDotEnabled(enabled: Boolean) {
        dotEnabled = enabled
        dotButton?.text = if (enabled) "Ⅱ" else "▶"
        if (enabled) showCenterDot() else removeCenterDot()
        getSharedPreferences("xrecord", Context.MODE_PRIVATE).edit().putBoolean("dot_enabled", enabled).apply()
    }

    private fun showCenterDot() {
        if (dotView != null || !Settings.canDrawOverlays(this)) return
        val prefs = getSharedPreferences("xrecord", Context.MODE_PRIVATE)
        val sizeDp = prefs.getInt("dot_size", 5).coerceIn(2, 20)
        val alpha = prefs.getInt("dot_opacity", 100).coerceIn(10, 100)
        val offsetX = prefs.getInt("dot_offset_x", 0).coerceIn(-500, 500)
        val offsetY = prefs.getInt("dot_offset_y", 0).coerceIn(-500, 500)
        val px = (sizeDp * resources.displayMetrics.density).toInt().coerceAtLeast(2)
        val dot = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.WHITE)
                setSize(px, px)
            }
            this.alpha = alpha / 100f
        }
        val params = WindowManager.LayoutParams(
            px, px,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            x = (offsetX * resources.displayMetrics.density).toInt()
            y = (offsetY * resources.displayMetrics.density).toInt()
        }
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(dot, params)
            dotView = dot
        } catch (_: Exception) { dotView = null }
    }

    private fun removeCenterDot() {
        try { dotView?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } } catch (_: Exception) {}
        dotView = null
    }

    private fun refreshCenterDot() {
        if (dotEnabled) { removeCenterDot(); showCenterDot() }
    }

    private fun sampleFrame() {
        val sampleStarted = SystemClock.elapsedRealtime()
        val image: Image = reader?.acquireLatestImage() ?: return
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val cx = screenW / 2
            val cy = screenH / 2
            val radius = (minOf(screenW, screenH) * 0.06f).toInt().coerceAtLeast(4)
            val points = ArrayList<Int>(25)
            for (gy in -2..2) for (gx in -2..2) {
                val x = (cx + gx * radius / 2).coerceIn(0, screenW-1)
                val y = (cy + gy * radius / 2).coerceIn(0, screenH-1)
                val index = y * rowStride + x * pixelStride
                if (index >= 0 && index + 2 < buffer.capacity()) {
                    val r = buffer.get(index).toInt() and 255
                    val g = buffer.get(index+1).toInt() and 255
                    val b = buffer.get(index+2).toInt() and 255
                    points.add((r shl 16) or (g shl 8) or b)
                }
            }
            if (points.isNotEmpty()) {
                val prefsColor = getSharedPreferences("xrecord", Context.MODE_PRIVATE)
                mode = 0
                val targetColors = intArrayOf(
                    0x5C5E5A, 0x2A2A29, 0x97978E, 0x444642, 0x383936,
                    0x56514A, 0xC5BCAC, 0xDFD7CD, 0xAFA293, 0x4E4D48
                )
                // Default tolerance 14 (instead of the former loose 24-per-channel cube).
                // Require 6 of 9 neighboring pixels and 3 consecutive matching frames.
                val tolerance = prefsColor.getInt("color_tolerance", 14).coerceIn(1, 60)
                val rawColorHit = samplePaletteMatch(
                    buffer, rowStride, pixelStride, cx, cy, targetColors, tolerance
                )
                if (rawColorHit) {
                    colorHitFrames++
                    colorMissFrames = 0
                } else {
                    colorMissFrames++
                    colorHitFrames = 0
                }
                val colorHit = if (colorPresent) colorMissFrames < 3 else colorHitFrames >= 3
                if (mode == 1 && colorHit && !colorPresent) {
                    lastDetection = System.currentTimeMillis()
                    count++
                    tapX = prefsColor.getInt("tap_x", screenW / 2).coerceIn(0, screenW-1)
                    tapY = prefsColor.getInt("tap_y", screenH * 2 / 3).coerceIn(0, screenH-1)
                    XRecordAccessibilityService.tap(tapX, tapY)
                    colorPresent = true
                    status?.text = "XRECORD • ЦВЕТ #$count"
                } else if (mode == 1 && !colorHit && colorPresent) {
                    colorPresent = false
                } else if (mode == 2) {
                    if (colorHit && !colorPresent) {
                        tapX = prefsColor.getInt("tap_x", screenW / 2).coerceIn(0, screenW-1)
                        tapY = prefsColor.getInt("tap_y", screenH * 2 / 3).coerceIn(0, screenH-1)
                        XRecordAccessibilityService.startHold(tapX, tapY)
                        colorPresent = true
                        status?.text = "XRECORD • УДЕРЖАНИЕ"
                    } else if (!colorHit && colorPresent) {
                        XRecordAccessibilityService.releaseHold()
                        colorPresent = false
                        status?.text = "XRECORD • ЦВЕТ НЕ НАЙДЕН"
                    }
                }
                val old = previous
                if (old != null && old.size == points.size) {
                    var diff = 0L
                    for (i in points.indices) {
                        val a=points[i]; val b=old[i]
                        diff += abs(((a shr 16) and 255)-((b shr 16) and 255)) +
                            abs(((a shr 8) and 255)-((b shr 8) and 255)) +
                            abs((a and 255)-(b and 255))
                    }
                    val avg = (diff / (points.size*3)).toInt()
                    val prefs = getSharedPreferences("xrecord", Context.MODE_PRIVATE)
                    sensitivity = prefs.getInt("sensitivity", sensitivity).coerceIn(1, 60)
                    if (mode == 0 && avg >= sensitivity && System.currentTimeMillis()-lastDetection > 250) {
                        lastDetection=System.currentTimeMillis()
                        count++
                        val latencyMs = (SystemClock.elapsedRealtime() - sampleStarted).toInt()
                        val prefsNow = getSharedPreferences("xrecord", Context.MODE_PRIVATE)
                        tapX = prefsNow.getInt("tap_x", screenW / 2).coerceIn(0, screenW - 1)
                        tapY = prefsNow.getInt("tap_y", screenH * 2 / 3).coerceIn(0, screenH - 1)
                        tapDelayMs = prefsNow.getInt("tap_delay_ms", 0).coerceIn(0, 2000)
                        val detectedAt = SystemClock.elapsedRealtime()
                        val performTap = Runnable {
                            val sent = XRecordAccessibilityService.tap(tapX, tapY)
                            val totalMs = (SystemClock.elapsedRealtime() - detectedAt).toInt() + latencyMs
                            sendBroadcast(Intent(ACTION_DETECTED).setPackage(packageName)
                                .putExtra("timestamp", System.currentTimeMillis())
                                .putExtra("difference", avg)
                                .putExtra("count", count)
                                .putExtra("tapSent", sent)
                                .putExtra("latencyMs", totalMs))
                        }
                        if (tapDelayMs > 0) handler?.postDelayed(performTap, tapDelayMs.toLong()) else performTap.run()
                        status?.text = "ОБНАРУЖЕНО: #$count"
                        getSystemService(NotificationManager::class.java)
                            .notify(NOTIFICATION_ID, notification("Изменение #$count • Δ $avg"))
                        handler?.postDelayed({
                            status?.text = if (playing) "АКТИВНО" else "ПАУЗА"
                        }, 700)
                    }
                }
                previous = points.toIntArray()
            }
        } catch (_: Exception) {
        } finally { image.close() }
    }

    override fun onDestroy() {
        playing=false
        XRecordAccessibilityService.releaseHold()
        XRecordAccessibilityService.disarm()
        handler?.removeCallbacksAndMessages(null)
        try { wm?.removeView(panel) } catch (_: Exception) {}
        removeCenterDot()
        display?.release()
        reader?.close()
        projection?.stop()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }
}
