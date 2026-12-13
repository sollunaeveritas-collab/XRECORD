package com.xrecord.capture

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Path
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
import kotlin.math.sqrt
import android.os.SystemClock


private class OverlaySquareView(
    context: Context,
    private val icon: String,
    initialColor: Int
) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density
        color = 0x66FFFFFF
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    private var fillColor = initialColor
    private var active = false
    private var counter: String? = null
    private val density = context.resources.displayMetrics.density

    fun setActive(value: Boolean) {
        active = value
        invalidate()
    }

    fun setCounter(value: String?) {
        if (counter != value) {
            counter = value
            invalidate()
        }
    }

    fun resetVisual() {
        counter = null
        active = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = minOf(width, height).toFloat()
        if (side <= 0f) return
        val inset = density
        val radius = side * 0.19f
        val rect = RectF(inset, inset, width - inset, height - inset)
        fill.color = when {
            icon == "PLAY" && active -> 0xFFE05B67.toInt()
            icon == "AIM" && active -> 0xFF238A70.toInt()
            icon == "REFERENCE" && active -> 0xFF9864D5.toInt()
            else -> fillColor
        }
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, border)

        val cx = width / 2f
        val cy = height / 2f
        val unit = side
        val text = counter
        if (text != null) {
            glyph.textSize = unit * 0.38f
            glyph.typeface = android.graphics.Typeface.create("sans-serif-bold", android.graphics.Typeface.BOLD)
            glyph.textAlign = Paint.Align.CENTER
            val metrics = glyph.fontMetrics
            canvas.drawText(text, cx, cy - (metrics.ascent + metrics.descent) / 2f, glyph)
            return
        }

        when (icon) {
            "AIM" -> {
                glyph.style = Paint.Style.STROKE
                glyph.strokeWidth = unit * 0.065f
                canvas.drawCircle(cx, cy, unit * 0.29f, glyph)
                canvas.drawCircle(cx, cy, unit * 0.13f, glyph)
                glyph.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, unit * 0.045f, glyph)
            }
            "PLAY" -> {
                if (active) {
                    val barW = unit * 0.105f
                    val barH = unit * 0.38f
                    canvas.drawRoundRect(RectF(cx - unit * 0.20f, cy - barH / 2, cx - unit * 0.20f + barW, cy + barH / 2), unit * 0.025f, unit * 0.025f, glyph)
                    canvas.drawRoundRect(RectF(cx + unit * 0.095f, cy - barH / 2, cx + unit * 0.095f + barW, cy + barH / 2), unit * 0.025f, unit * 0.025f, glyph)
                } else {
                    val path = Path().apply {
                        moveTo(cx - unit * 0.13f, cy - unit * 0.25f)
                        lineTo(cx + unit * 0.25f, cy)
                        lineTo(cx - unit * 0.13f, cy + unit * 0.25f)
                        close()
                    }
                    canvas.drawPath(path, glyph)
                }
            }
            "STOP" -> {
                val r = RectF(cx - unit * 0.20f, cy - unit * 0.20f, cx + unit * 0.20f, cy + unit * 0.20f)
                canvas.drawRoundRect(r, unit * 0.025f, unit * 0.025f, glyph)
            }
            "REFERENCE" -> {
                glyph.style = Paint.Style.STROKE
                glyph.strokeWidth = unit * 0.065f
                canvas.drawCircle(cx, cy, unit * 0.29f, glyph)
                canvas.drawLine(cx - unit * 0.40f, cy, cx - unit * 0.16f, cy, glyph)
                canvas.drawLine(cx + unit * 0.16f, cy, cx + unit * 0.40f, cy, glyph)
                canvas.drawLine(cx, cy - unit * 0.40f, cx, cy - unit * 0.16f, glyph)
                canvas.drawLine(cx, cy + unit * 0.16f, cx, cy + unit * 0.40f, glyph)
                glyph.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, unit * 0.085f, glyph)
            }
        }
        glyph.style = Paint.Style.FILL
        glyph.textAlign = Paint.Align.LEFT
    }
}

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
        fun refreshColorSensorSettings(enabled: Boolean) {
            runningInstance?.let { service ->
                service.colorSensorEnabled = enabled
                if (enabled) {
                    service.colorTriggerExhausted = false
                    service.colorTriggerCount = 0
                    service.colorPresent = false
                    service.colorHitFrames = 0
                    service.colorMissFrames = 0
                }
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
    private var play: OverlaySquareView? = null
    private var dotControl: OverlaySquareView? = null
    private var stopControl: OverlaySquareView? = null
    private var referenceControl: OverlaySquareView? = null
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
    @Volatile private var colorTriggerExhausted = false
    @Volatile private var colorModeForThisPlay = false
    @Volatile private var referenceModeArmed = false
    private var referenceCaptureAtMs = 0L
    private var referenceBaselineColor: Int? = null
    private var referenceChangeFrames = 0
    private var referenceChangeThreshold = 35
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

    private fun averageCenterColor(
        buffer: java.nio.ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        centerX: Int,
        centerY: Int
    ): Int {
        var red = 0
        var green = 0
        var blue = 0
        var samples = 0
        for (dy in -1..1) for (dx in -1..1) {
            val x = (centerX + dx * 6).coerceIn(0, screenW - 1)
            val y = (centerY + dy * 6).coerceIn(0, screenH - 1)
            val index = y * rowStride + x * pixelStride
            if (index >= 0 && index + 2 < buffer.capacity()) {
                red += buffer.get(index).toInt() and 255
                green += buffer.get(index + 1).toInt() and 255
                blue += buffer.get(index + 2).toInt() and 255
                samples++
            }
        }
        if (samples == 0) return 0
        return ((red / samples) shl 16) or ((green / samples) shl 8) or (blue / samples)
    }

    private fun rgbDistance(first: Int, second: Int): Int {
        val dr = ((first shr 16) and 255) - ((second shr 16) and 255)
        val dg = ((first shr 8) and 255) - ((second shr 8) and 255)
        val db = (first and 255) - (second and 255)
        return sqrt((dr * dr + dg * dg + db * db).toDouble()).roundToInt()
    }

    private fun startReferenceMode() {
        if (projection == null || reader == null) return
        if (playing) setPlaying(false)
        referenceChangeThreshold = settingsPrefs.getInt("reference_change_threshold", 35).coerceIn(1, 150)
        val delaySeconds = settingsPrefs.getInt("reference_delay_seconds", 3).coerceIn(1, 60)
        referenceBaselineColor = null
        referenceChangeFrames = 0
        referenceCaptureAtMs = SystemClock.elapsedRealtime() + delaySeconds * 1000L
        referenceModeArmed = true
        // Mode 2 runs without PLAY, so explicitly arm accessibility for its one tap.
        XRecordAccessibilityService.arm()
        referenceControl?.setActive(true)
        referenceControl?.setCounter(delaySeconds.toString())
        handler?.removeCallbacks(loop)
        handler?.post(loop)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification("Фиксация цвета через $delaySeconds сек."))
    }

    private fun cancelReferenceMode() {
        referenceModeArmed = false
        referenceBaselineColor = null
        referenceChangeFrames = 0
        referenceControl?.resetVisual()
        if (!playing) {
            XRecordAccessibilityService.releaseHold()
            XRecordAccessibilityService.disarm()
            handler?.removeCallbacks(loop)
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!playing && !referenceModeArmed) return
            sampleFrame()
            if (playing || referenceModeArmed) handler?.postDelayed(this, 70L)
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
            colorTriggerExhausted = false
            colorModeForThisPlay = settingsPrefs.getBoolean("color_sensor_enabled", true)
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
        val density = resources.displayMetrics.density
        val buttonDp = prefs.getInt("panel_button_size", 64).coerceIn(48, 140)
        val buttonPx = (buttonDp * density).roundToInt().coerceAtLeast(1)
        val opacity = prefs.getInt("panel_opacity", 95).coerceIn(0, 100)
        val locked = prefs.getBoolean("panel_locked", false)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

        fun addCube(icon: String, color: Int, description: String, key: String, defaultYDp: Int): OverlaySquareView {
            val cube = OverlaySquareView(this, icon, color).apply {
                alpha = opacity / 100f
                isClickable = true
                isFocusable = false
                contentDescription = description
            }
            val params = WindowManager.LayoutParams(
                buttonPx, buttonPx, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = prefs.getInt("${key}_x", (18 * density).roundToInt()).coerceAtLeast(0)
                y = prefs.getInt("${key}_y", (defaultYDp * density).roundToInt()).coerceAtLeast(0)
            }
            cube.setOnTouchListener(object : View.OnTouchListener {
                var downX = 0f
                var downY = 0f
                var startX = 0
                var startY = 0
                var dragged = false
                val touchSlop = ViewConfiguration.get(this@XRecordCaptureService).scaledTouchSlop
                override fun onTouch(v: View, e: MotionEvent): Boolean {
                    // In locked mode let the normal click listener receive taps, but never drag.
                    if (locked) return false
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = e.rawX
                            downY = e.rawY
                            startX = params.x
                            startY = params.y
                            dragged = false
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = e.rawX - downX
                            val dy = e.rawY - downY
                            if (!dragged && (abs(dx) > touchSlop || abs(dy) > touchSlop)) dragged = true
                            if (dragged) {
                                params.x = (startX - dx.toInt()).coerceAtLeast(0)
                                params.y = (startY + dy.toInt()).coerceAtLeast(0)
                                try { wm?.updateViewLayout(cube, params) } catch (_: Exception) {}
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (dragged) {
                                prefs.edit().putInt("${key}_x", params.x).putInt("${key}_y", params.y).apply()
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
            try {
                wm?.addView(cube, params)
                floatingControls.add(cube)
            } catch (_: Exception) {}
            return cube
        }

        dotControl = addCube("AIM", 0xFF536579.toInt(), "Прицел: включить или выключить", "aim_button", 170).apply {
            setOnClickListener { setDotEnabled(!dotEnabled) }
        }
        play = addCube("PLAY", 0xFF159B78.toInt(), "Запуск или пауза обнаружения", "mode_button", 245).apply {
            setActive(playing)
            setOnClickListener { setPlaying(!playing) }
        }
        stopControl = addCube("STOP", 0xFFB94C58.toInt(), "Остановить XRecorder", "stop_button", 320).apply {
            setOnClickListener { stopSelf() }
        }
        referenceControl = addCube("REFERENCE", 0xFF8052B8.toInt(), "Режим фиксации и изменения цвета", "reference_button", 395).apply {
            setOnClickListener {
                if (referenceModeArmed) cancelReferenceMode() else startReferenceMode()
            }
        }
    }

    private fun refreshPanel() {
        floatingControls.forEach { view -> try { wm?.removeView(view) } catch (_: Exception) {} }
        floatingControls.clear()
        dotControl = null
        play = null
        stopControl = null
        referenceControl = null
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
        play?.setActive(value)
        if (value) {
            if (referenceModeArmed) cancelReferenceMode()
            // Each fresh PLAY session gets its own trigger allowance.
            colorTriggerCount = 0
            colorTriggerExhausted = false
            colorModeForThisPlay = settingsPrefs.getBoolean("color_sensor_enabled", true)
            colorSensorEnabled = colorModeForThisPlay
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
        dotControl?.setActive(enabled)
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
                val referenceModeWasActive = referenceModeArmed
                if (referenceModeArmed) {
                    val now = SystemClock.elapsedRealtime()
                    val remaining = ((referenceCaptureAtMs - now + 999L) / 1000L).toInt()
                    if (remaining > 0) {
                        referenceControl?.setCounter(remaining.toString())
                    } else {
                        val observedColor = averageCenterColor(buffer, rowStride, pixelStride, cx, cy)
                        val baseline = referenceBaselineColor
                        if (baseline == null) {
                            referenceBaselineColor = observedColor
                            referenceChangeFrames = 0
                            referenceControl?.setCounter(null)
                            getSystemService(NotificationManager::class.java)
                                .notify(NOTIFICATION_ID, notification("Цвет зафиксирован • ожидание изменения"))
                        } else {
                            val distance = rgbDistance(observedColor, baseline)
                            if (distance >= referenceChangeThreshold) {
                                referenceChangeFrames = (referenceChangeFrames + 1).coerceAtMost(2)
                            } else {
                                referenceChangeFrames = 0
                            }
                            if (referenceChangeFrames >= 2) {
                                referenceModeArmed = false
                                referenceBaselineColor = null
                                referenceChangeFrames = 0
                                referenceControl?.resetVisual()
                                lastDetection = System.currentTimeMillis()
                                count++
                                val eventCount = count
                                val tapXRatio = prefsColor.getFloat("tap_x_ratio", -1f)
                                val tapYRatio = prefsColor.getFloat("tap_y_ratio", -1f)
                                val px = if (tapXRatio >= 0f) (tapXRatio.coerceIn(0f, 1f) * (screenW - 1)).roundToInt()
                                    else prefsColor.getInt("tap_x", screenW / 2).coerceIn(0, screenW - 1)
                                val py = if (tapYRatio >= 0f) (tapYRatio.coerceIn(0f, 1f) * (screenH - 1)).roundToInt()
                                    else prefsColor.getInt("tap_y", screenH * 2 / 3).coerceIn(0, screenH - 1)
                                val delay = prefsColor.getInt("tap_delay_ms", 0).coerceIn(0, 2000)
                                val startedAt = SystemClock.elapsedRealtime()
                                val fireReferenceTap = Runnable {
                                    // Keep the accessibility service armed through the actual dispatch.
                                    val sent = XRecordAccessibilityService.tap(px, py)
                                    XRecordAccessibilityService.disarm()
                                    val elapsed = (SystemClock.elapsedRealtime() - startedAt).toInt()
                                    sendBroadcast(Intent(ACTION_DETECTED).setPackage(packageName)
                                        .putExtra("timestamp", System.currentTimeMillis())
                                        .putExtra("difference", distance)
                                        .putExtra("count", eventCount)
                                        .putExtra("tapSent", sent)
                                        .putExtra("latencyMs", elapsed))
                                    getSystemService(NotificationManager::class.java)
                                        .notify(NOTIFICATION_ID, notification("Режим 2 • цвет изменился"))
                                }
                                if (delay > 0) handler?.postDelayed(fireReferenceTap, delay.toLong()) else fireReferenceTap.run()
                                XRecordAccessibilityService.releaseHold()
                            }
                        }
                    }
                }
                if (!referenceModeArmed && !referenceModeWasActive) {
                val prefsColor = settingsPrefs
                colorSensorEnabled = colorModeForThisPlay && prefsColor.getBoolean("color_sensor_enabled", true) && !colorTriggerExhausted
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
                            colorTriggerExhausted = true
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
                            if (playing) setPlaying(false)
                        }
                        if (delay > 0) handler?.postDelayed(sendColorTap, delay.toLong()) else sendColorTap.run()
                        status?.text = if (reachedColorLimit) "ДАТЧИК ЦВЕТА ВЫКЛЮЧЕН" else "ЦВЕТ • СРАБАТЫВАНИЕ " + colorTriggerCount
                    }
                }
                // Both detectors remain active. They share one per-PLAY trigger budget:
                // a color match or a visual change consumes the same allowance.
                if (!colorTriggerExhausted && hasPreviousPixels && previousPixelCount == pointCount) {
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
                    val changeLimitAvailable = colorTriggerLimit == 0 || colorTriggerCount < colorTriggerLimit
                    if (avg >= sensitivity && changeLimitAvailable && !colorTriggerExhausted && System.currentTimeMillis()-lastDetection > 250) {
                        colorTriggerCount++
                        if (colorTriggerLimit > 0 && colorTriggerCount >= colorTriggerLimit) {
                            colorTriggerExhausted = true
                            colorPresent = false
                        }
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
                        val eventCount = count
                        val performTap = Runnable {
                            val sent = XRecordAccessibilityService.tap(tapX, tapY)
                            val totalMs = (SystemClock.elapsedRealtime() - detectedAt).toInt() + latencyMs
                            sendBroadcast(Intent(ACTION_DETECTED).setPackage(packageName)
                                .putExtra("timestamp", System.currentTimeMillis())
                                .putExtra("difference", avg)
                                .putExtra("count", eventCount)
                                .putExtra("tapSent", sent)
                                .putExtra("latencyMs", totalMs))
                            if (playing) setPlaying(false)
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
        referenceModeArmed = false
        referenceBaselineColor = null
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
