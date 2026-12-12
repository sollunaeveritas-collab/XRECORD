package com.xrecord.capture

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt
import android.os.SystemClock

class XRecordCaptureService : Service() {
    companion object {
        const val ACTION_START = "com.xrecord.START"
        const val ACTION_STOP = "com.xrecord.STOP"
        const val ACTION_DETECTED = "com.xrecord.DETECTED"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "resultData"
        private const val CHANNEL = "xrecorder_monitor_v3"
        private const val NOTIFICATION_ID = 7401
        const val ACTION_DOT_START = "com.xrecord.DOT_START"
        const val ACTION_DOT_STOP = "com.xrecord.DOT_STOP"
        const val ACTION_DOT_REFRESH = "com.xrecord.DOT_REFRESH"
        @Volatile private var runningInstance: XRecordCaptureService? = null
        fun refreshPanelIfRunning() {
            runningInstance?.let { service ->
                if (service.projection != null) service.refreshPanel()
            }
        }
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var handler: Handler? = null
    private var wm: WindowManager? = null
    private val floatingControls = mutableListOf<View>()
    private var status: TextView? = null
    private var play: TextView? = null
    private var dotControl: TextView? = null
    private var stopControl: TextView? = null
    private var dotView: View? = null
    private val settingsPrefs by lazy { getSharedPreferences("xrecord", Context.MODE_PRIVATE) }
    private var dotEnabled = false
    private val currentPixels = IntArray(25)
    private val previousPixels = IntArray(25)
    private var hasPreviousPixels = false
    private var previousPixelCount = 0
    private var lastDetection = 0L
    private var screenW = 0
    private var screenH = 0
    private var density = 1
    @Volatile private var playing = false
    private var count = 0
    private var sensitivity = 5
    private var tapX = 0
    private var tapY = 0
    private var tapDelayMs = 0
    private var colorSensorEnabled = true
    private var colorTriggerLimit = 1
    private var colorTriggerCount = 0
    private var colorTolerance = 14
    private var colorPresent = false
    private var colorHitFrames = 0
    private var colorMissFrames = 0
    private val targetColors = intArrayOf(
        0x5C5E5A, 0x2A2A29, 0x97978E, 0x444642, 0x383936,
        0x56514A, 0xC5BCAC, 0xDFD7CD, 0xAFA293, 0x4E4D48
    )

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
            if (!playing) return
            sampleFrame()
            if (playing) handler?.postDelayed(this, 70L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        runningInstance = this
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
                val initialNotification = notification("Захват экрана запущен")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, initialNotification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                } else {
                    startForeground(NOTIFICATION_ID, initialNotification)
                }
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                if (data != null && projection == null) startCapture(code, data)
            }
        }
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "XRecorder — мониторинг", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Состояние службы мониторинга XRecorder"
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder
            .setContentTitle("XRecorder")
            .setContentText(message)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startCapture(code: Int, data: Intent) {
        try {
            val m = resources.displayMetrics
            screenW = m.widthPixels
            screenH = m.heightPixels
            density = m.densityDpi
            val prefs = settingsPrefs
            sensitivity = prefs.getInt("sensitivity", 5).coerceIn(1, 60)
            val storedXRatio = prefs.getFloat("tap_x_ratio", -1f)
            val storedYRatio = prefs.getFloat("tap_y_ratio", -1f)
            tapX = if (storedXRatio >= 0f) (storedXRatio.coerceIn(0f, 1f) * (screenW - 1)).roundToInt()
                else prefs.getInt("tap_x", screenW / 2).coerceIn(0, screenW - 1)
            tapY = if (storedYRatio >= 0f) (storedYRatio.coerceIn(0f, 1f) * (screenH - 1)).roundToInt()
                else prefs.getInt("tap_y", (screenH * 2 / 3)).coerceIn(0, screenH - 1)
            tapDelayMs = prefs.getInt("tap_delay_ms", 0).coerceIn(0, 2000)
            colorSensorEnabled = prefs.getBoolean("color_sensor_enabled", true)
            colorTriggerLimit = prefs.getInt("color_trigger_limit", 1).coerceIn(0, 100)
            colorTolerance = prefs.getInt("color_tolerance", 14).coerceIn(1, 60)
            colorTriggerCount = 0
            colorPresent = false
            colorHitFrames = 0
            colorMissFrames = 0
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            projection = manager.getMediaProjection(code, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
            display = projection?.createVirtualDisplay(
                "XRecordCapture", screenW, screenH, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, null
            )
            handler = Handler(Looper.getMainLooper())
            showPanel()
            setPlaying(false)
            // The center marker is an independent overlay, never enabled by PLAY.
            handler?.post(loop)
        } catch (_: Exception) { stopSelf() }
    }

    private fun showPanel() {
        if (!Settings.canDrawOverlays(this)) return
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val prefs = settingsPrefs
        val buttonSize = prefs.getInt("panel_button_size", 56).coerceIn(44, 84)
        val opacity = prefs.getInt("panel_opacity", 95).coerceIn(0, 100)
        val gap = (buttonSize * 0.14f).toInt().coerceAtLeast(6)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xE6192532.toInt())
                cornerRadius = buttonSize * 0.30f
                setStroke(1, 0x55FFFFFF.toInt())
            }
            elevation = 8f
        }

        fun makeControl(label: String, color: Int, description: String): TextView =
            TextView(this).apply {
                text = label
                textSize = (buttonSize * 0.40f).coerceIn(19f, 29f)
                gravity = Gravity.CENTER
                setTextColor(android.graphics.Color.WHITE)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(color)
                    cornerRadius = buttonSize * 0.23f
                    setStroke(1, 0x44FFFFFF)
                }
                alpha = opacity / 100f
                isClickable = true
                isFocusable = true
                contentDescription = description
            }

        val aimButton = makeControl(if (dotEnabled) "●" else "◎", 0xFF536579.toInt(), "Прицел: включить или выключить").apply {
            setOnClickListener { setDotEnabled(!dotEnabled) }
        }
        val modeButton = makeControl(if (playing) "Ⅱ" else "▶", if (playing) 0xFFD85B66.toInt() else 0xFF159B78.toInt(), "Режим изменения: плей или пауза").apply {
            setOnClickListener { setPlaying(!playing) }
        }
        val stopButton = makeControl("■", 0xFFB94C58.toInt(), "Остановить XRecorder").apply {
            setOnClickListener { stopSelf() }
        }

        row.addView(aimButton, LinearLayout.LayoutParams(buttonSize, buttonSize))
        row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(gap, 1) })
        row.addView(modeButton, LinearLayout.LayoutParams(buttonSize, buttonSize))
        row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(gap, 1) })
        row.addView(stopButton, LinearLayout.LayoutParams(buttonSize, buttonSize))

        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = prefs.getInt("panel_x", 18).coerceAtLeast(0)
            y = prefs.getInt("panel_y", 170).coerceAtLeast(0)
        }

        fun attachDragTouch(view: View) {
            view.setOnTouchListener(object : View.OnTouchListener {
                var downX = 0f
                var downY = 0f
                var startX = 0
                var startY = 0
                var dragged = false
                val touchSlop = ViewConfiguration.get(this@XRecordCaptureService).scaledTouchSlop
                override fun onTouch(v: View, e: MotionEvent): Boolean {
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = e.rawX; downY = e.rawY
                            startX = params.x; startY = params.y
                            dragged = false
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = e.rawX - downX
                            val dy = e.rawY - downY
                            if (!dragged && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) dragged = true
                            if (dragged) {
                                params.x = (startX - dx.toInt()).coerceAtLeast(0)
                                params.y = (startY + dy.toInt()).coerceAtLeast(0)
                                try { wm?.updateViewLayout(row, params) } catch (_: Exception) {}
                                return true
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (dragged) {
                                prefs.edit().putInt("panel_x", params.x).putInt("panel_y", params.y).apply()
                            } else {
                                v.performClick()
                            }
                            return true
                        }
                        MotionEvent.ACTION_CANCEL -> return true
                    }
                    return true
                }
            })
        }
        attachDragTouch(aimButton)
        attachDragTouch(modeButton)
        attachDragTouch(stopButton)

        try {
            wm?.addView(row, params)
            floatingControls.add(row)
            dotControl = aimButton
            play = modeButton
            stopControl = stopButton
        } catch (_: Exception) {}
    }

    private fun refreshPanel() {
        floatingControls.forEach { view -> try { wm?.removeView(view) } catch (_: Exception) {} }
        floatingControls.clear()
        dotControl = null
        play = null
        stopControl = null
        showPanel()
    }

    private fun setPlaying(value: Boolean) {
        playing = value
        handler?.removeCallbacks(loop)
        if (value) handler?.post(loop)
        hasPreviousPixels = false
        previousPixelCount = 0
        if (value) XRecordAccessibilityService.arm() else XRecordAccessibilityService.disarm()
        status?.text = if (value) "АКТИВНО" else "ПАУЗА"
        play?.text = if (value) "Ⅱ  ИЗМ." else "▶  ИЗМ."
        (play?.background as? android.graphics.drawable.GradientDrawable)?.setColor(
            if (value) 0xFFE05B67.toInt() else 0xFF18A879.toInt()
        )
        if (value) {
            colorTriggerCount = 0
            colorPresent = false
            colorHitFrames = 0
            colorMissFrames = 0
        } else {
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
        if (enabled) showCenterDot() else removeCenterDot()
        settingsPrefs.edit().putBoolean("dot_enabled", enabled).apply()
        dotControl?.text = if (enabled) "●" else "◎"
        (dotControl?.background as? android.graphics.drawable.GradientDrawable)?.setColor(
            if (enabled) 0xFF238A70.toInt() else 0xFF52657A.toInt()
        )
    }

    private fun showCenterDot() {
        if (dotView != null || !Settings.canDrawOverlays(this)) return
        val prefs = settingsPrefs
        val sizeDp = prefs.getInt("dot_size", 4).coerceIn(2, 20)
        val alpha = prefs.getInt("dot_opacity", 100).coerceIn(0, 100)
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
            var pointCount = 0
            for (gy in -2..2) for (gx in -2..2) {
                val x = (cx + gx * radius / 2).coerceIn(0, screenW-1)
                val y = (cy + gy * radius / 2).coerceIn(0, screenH-1)
                val index = y * rowStride + x * pixelStride
                if (index >= 0 && index + 2 < buffer.capacity()) {
                    val r = buffer.get(index).toInt() and 255
                    val g = buffer.get(index+1).toInt() and 255
                    val b = buffer.get(index+2).toInt() and 255
                    if (pointCount < currentPixels.size) currentPixels[pointCount++] = (r shl 16) or (g shl 8) or b
                }
            }
            if (pointCount > 0) {
                val prefsColor = settingsPrefs
                colorSensorEnabled = prefsColor.getBoolean("color_sensor_enabled", true)
                colorTriggerLimit = prefsColor.getInt("color_trigger_limit", 1).coerceIn(0, 100)
                colorTolerance = prefsColor.getInt("color_tolerance", 14).coerceIn(1, 60)
                val rawColorHit = colorSensorEnabled && samplePaletteMatch(
                    buffer, rowStride, pixelStride, cx, cy, targetColors, colorTolerance
                )
                if (rawColorHit) {
                    colorHitFrames = (colorHitFrames + 1).coerceAtMost(3)
                    colorMissFrames = 0
                } else {
                    colorMissFrames = (colorMissFrames + 1).coerceAtMost(3)
                    colorHitFrames = 0
                }
                if (!colorSensorEnabled) {
                    colorPresent = false
                    colorHitFrames = 0
                    colorMissFrames = 0
                } else {
                    if (colorPresent && colorMissFrames >= 3) colorPresent = false
                    val limitAvailable = colorTriggerLimit == 0 || colorTriggerCount < colorTriggerLimit
                    if (!colorPresent && colorHitFrames >= 3 && limitAvailable) {
                        colorPresent = true
                        colorTriggerCount++
                        val reachedColorLimit = colorTriggerLimit > 0 && colorTriggerCount >= colorTriggerLimit
                        if (reachedColorLimit) {
                            colorSensorEnabled = false
                            prefsColor.edit().putBoolean("color_sensor_enabled", false).apply()
                            colorPresent = false
                            colorHitFrames = 0
                            colorMissFrames = 0
                        }
                        lastDetection = System.currentTimeMillis()
                        count++
                        val xRatio = prefsColor.getFloat("tap_x_ratio", -1f)
                        val yRatio = prefsColor.getFloat("tap_y_ratio", -1f)
                        val px = if (xRatio >= 0f) (xRatio.coerceIn(0f, 1f) * (screenW - 1)).roundToInt()
                            else prefsColor.getInt("tap_x", screenW / 2).coerceIn(0, screenW - 1)
                        val py = if (yRatio >= 0f) (yRatio.coerceIn(0f, 1f) * (screenH - 1)).roundToInt()
                            else prefsColor.getInt("tap_y", screenH * 2 / 3).coerceIn(0, screenH - 1)
                        val delay = prefsColor.getInt("tap_delay_ms", 0).coerceIn(0, 2000)
                        val eventCount = count
                        val startedAt = SystemClock.elapsedRealtime()
                        val sendColorTap = Runnable {
                            val sent = XRecordAccessibilityService.tap(px, py)
                            val elapsed = (SystemClock.elapsedRealtime() - startedAt).toInt()
                            sendBroadcast(Intent(ACTION_DETECTED).setPackage(packageName)
                                .putExtra("timestamp", System.currentTimeMillis())
                                .putExtra("difference", 0)
                                .putExtra("count", eventCount)
                                .putExtra("tapSent", sent)
                                .putExtra("latencyMs", elapsed))
                            getSystemService(NotificationManager::class.java)
                                .notify(NOTIFICATION_ID, notification("Датчик цвета • срабатывание " + colorTriggerCount))
                        }
                        if (delay > 0) handler?.postDelayed(sendColorTap, delay.toLong()) else sendColorTap.run()
                        status?.text = if (reachedColorLimit) "ДАТЧИК ЦВЕТА ВЫКЛЮЧЕН" else "ЦВЕТ • СРАБАТЫВАНИЕ " + colorTriggerCount
                    }
                }
                if (hasPreviousPixels && previousPixelCount == pointCount) {
                    var diff = 0L
                    for (i in 0 until pointCount) {
                        val a = currentPixels[i]
                        val b = previousPixels[i]
                        diff += abs(((a shr 16) and 255)-((b shr 16) and 255)) +
                            abs(((a shr 8) and 255)-((b shr 8) and 255)) +
                            abs((a and 255)-(b and 255))
                    }
                    val avg = (diff / (pointCount * 3)).toInt()
                    val prefs = settingsPrefs
                    sensitivity = prefs.getInt("sensitivity", sensitivity).coerceIn(1, 60)
                    if (avg >= sensitivity && System.currentTimeMillis()-lastDetection > 250) {
                        lastDetection=System.currentTimeMillis()
                        count++
                        val latencyMs = (SystemClock.elapsedRealtime() - sampleStarted).toInt()
                        val prefsNow = settingsPrefs
                        val xRatio = prefsNow.getFloat("tap_x_ratio", -1f)
                        val yRatio = prefsNow.getFloat("tap_y_ratio", -1f)
                        tapX = if (xRatio >= 0f) (xRatio.coerceIn(0f, 1f) * (screenW - 1)).roundToInt()
                            else prefsNow.getInt("tap_x", screenW / 2).coerceIn(0, screenW - 1)
                        tapY = if (yRatio >= 0f) (yRatio.coerceIn(0f, 1f) * (screenH - 1)).roundToInt()
                            else prefsNow.getInt("tap_y", screenH * 2 / 3).coerceIn(0, screenH - 1)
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
                System.arraycopy(currentPixels, 0, previousPixels, 0, pointCount)
                previousPixelCount = pointCount
                hasPreviousPixels = true
            }
        } catch (_: Exception) {
        } finally { image.close() }
    }

    override fun onDestroy() {
        playing=false
        if (runningInstance === this) runningInstance = null
        XRecordAccessibilityService.releaseHold()
        XRecordAccessibilityService.disarm()
        handler?.removeCallbacksAndMessages(null)
        floatingControls.forEach { view -> try { wm?.removeView(view) } catch (_: Exception) {} }
        floatingControls.clear()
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
