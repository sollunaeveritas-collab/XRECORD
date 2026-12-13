package com.xrecord.capture

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.provider.Settings.Secure
import kotlin.math.roundToInt
import com.facebook.react.bridge.*
import com.facebook.react.modules.core.DeviceEventManagerModule

class XRecordNativeModule(private val ctx: ReactApplicationContext) :
    ReactContextBaseJavaModule(ctx), ActivityEventListener {

    private var pending: Promise? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == XRecordAccessibilityService.ACTION_POINT_SELECTED) {
                val point = Arguments.createMap().apply {
                    putInt("x", intent.getIntExtra("x", 0))
                    putInt("y", intent.getIntExtra("y", 0))
                }
                ctx.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                    .emit("XRecordPointSelected", point)
                return
            }
            if (intent?.action != XRecordCaptureService.ACTION_DETECTED) return
            val map = Arguments.createMap().apply {
                putDouble("timestamp", intent.getLongExtra("timestamp", 0L).toDouble())
                putInt("difference", intent.getIntExtra("difference", 0))
                putInt("count", intent.getIntExtra("count", 0))
                putBoolean("tapSent", intent.getBooleanExtra("tapSent", false))
                putInt("latencyMs", intent.getIntExtra("latencyMs", 0))
            }
            ctx.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                .emit("XRecordDetection", map)
        }
    }

    init {
        ctx.addActivityEventListener(this)
        val filter = IntentFilter().apply {
            addAction(XRecordCaptureService.ACTION_DETECTED)
            addAction(XRecordAccessibilityService.ACTION_POINT_SELECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            ctx.registerReceiver(receiver, filter)
        }
    }

    override fun getName() = "XRecordNative"
    @ReactMethod fun addListener(eventName: String) {}
    @ReactMethod fun removeListeners(count: Int) {}

    @ReactMethod fun isOverlayAllowed(p: Promise) {
        p.resolve(Settings.canDrawOverlays(ctx))
    }

    @ReactMethod
    fun requestOverlayPermission(p: Promise) {
        if (Settings.canDrawOverlays(ctx)) { p.resolve(true); return }
        val activity = ctx.currentActivity
        if (activity == null) { p.reject("NO_ACTIVITY", "Activity unavailable"); return }
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${ctx.packageName}")))
            p.resolve(false)
        } catch (e: Exception) { p.reject("OVERLAY_SETTINGS", e) }
    }

    @ReactMethod
    fun isAccessibilityEnabled(p: Promise) {
        try {
            val enabled = Secure.getInt(ctx.contentResolver, Secure.ACCESSIBILITY_ENABLED, 0) == 1
            val expected = ComponentName(ctx, XRecordAccessibilityService::class.java)
            val configuredServices = Secure.getString(ctx.contentResolver, Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val serviceEnabled = configuredServices.split(':')
                .mapNotNull { ComponentName.unflattenFromString(it.trim()) }
                .any { it == expected }
            p.resolve(enabled && serviceEnabled)
        } catch (_: Exception) { p.resolve(false) }
    }

    @ReactMethod
    fun openAccessibilitySettings(p: Promise) {
        try {
            val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            p.resolve(true)
        } catch (e: Exception) { p.reject("ACCESSIBILITY_SETTINGS", e) }
    }

    @ReactMethod
    fun setTapPoint(x: Double, y: Double, p: Promise) {
        val metrics = ctx.resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        val safeX = x.toInt().coerceIn(0, width - 1)
        val safeY = y.toInt().coerceIn(0, height - 1)
        val prefs = ctx.getSharedPreferences("xrecord", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("tap_x", safeX)
            .putInt("tap_y", safeY)
            .putFloat("tap_x_ratio", safeX.toFloat() / (width - 1).coerceAtLeast(1))
            .putFloat("tap_y_ratio", safeY.toFloat() / (height - 1).coerceAtLeast(1))
            .apply()
        p.resolve(true)
    }


    @ReactMethod
    fun setTapDelay(value: Int, p: Promise) {
        val safeValue = value.coerceIn(0, 2000)
        ctx.getSharedPreferences("xrecord", Context.MODE_PRIVATE)
            .edit().putInt("tap_delay_ms", safeValue).apply()
        p.resolve(safeValue)
    }

    @ReactMethod
    fun setSensitivity(value: Int, p: Promise) {
        val safeValue = value.coerceIn(1, 60)
        ctx.getSharedPreferences("xrecord", Context.MODE_PRIVATE)
            .edit().putInt("sensitivity", safeValue).apply()
        p.resolve(safeValue)
    }

    @ReactMethod
    fun setColorSensorSettings(
        enabled: Boolean,
        triggerLimit: Int,
        tolerance: Int,
        referenceDelaySeconds: Int,
        referenceChangeThreshold: Int,
        p: Promise
    ) {
        val prefs = ctx.getSharedPreferences("xrecord", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("color_sensor_enabled", enabled)
            .putInt("color_trigger_limit", triggerLimit.coerceIn(0, 100))
            .putInt("color_tolerance", tolerance.coerceIn(1, 60))
            .putInt("reference_delay_seconds", referenceDelaySeconds.coerceIn(1, 60))
            .putInt("reference_change_threshold", referenceChangeThreshold.coerceIn(1, 150))
            .apply()
        XRecordCaptureService.refreshColorSensorSettings(enabled)
        p.resolve(true)
    }

    @ReactMethod
    fun setPanelSettings(size: Int, opacity: Int, locked: Boolean, p: Promise) {
        val prefs = ctx.getSharedPreferences("xrecord", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("panel_button_size", size.coerceIn(48, 140))
            .putInt("panel_opacity", opacity.coerceIn(0, 100))
            .putBoolean("panel_locked", locked)
            .apply()
        XRecordCaptureService.refreshPanelIfRunning()
        p.resolve(true)
    }

    @ReactMethod
    fun getSettings(p: Promise) {
        try {
            val prefs = ctx.getSharedPreferences("xrecord", Context.MODE_PRIVATE)
            // One-time migration: the previous app wrote its old defaults (10 sensitivity / 5 dp marker)
            // into preferences on first use. Move those old defaults to the requested 3.0 defaults.
            if (prefs.getInt("settings_schema_version", 0) < 3) {
                val migration = prefs.edit()
                if (!prefs.contains("sensitivity") || prefs.getInt("sensitivity", 10) == 10) {
                    migration.putInt("sensitivity", 5)
                }
                if (!prefs.contains("dot_size") || prefs.getInt("dot_size", 5) == 5) {
                    migration.putInt("dot_size", 4)
                }
                if (!prefs.contains("color_sensor_enabled")) migration.putBoolean("color_sensor_enabled", true)
                if (!prefs.contains("color_trigger_limit")) migration.putInt("color_trigger_limit", 1)
                if (!prefs.contains("panel_button_size")) migration.putInt("panel_button_size", 64)
                if (!prefs.contains("panel_opacity")) migration.putInt("panel_opacity", 95)
                if (!prefs.contains("panel_locked")) migration.putBoolean("panel_locked", false)
                if (!prefs.contains("reference_delay_seconds")) migration.putInt("reference_delay_seconds", 3)
                if (!prefs.contains("reference_change_threshold")) migration.putInt("reference_change_threshold", 35)
                migration.putInt("settings_schema_version", 3).apply()
            }
            val metrics = ctx.resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val xRatio = prefs.getFloat("tap_x_ratio", -1f)
            val yRatio = prefs.getFloat("tap_y_ratio", -1f)
            val tapX = if (xRatio >= 0f) (xRatio.coerceIn(0f, 1f) * (width - 1)).roundToInt()
                else prefs.getInt("tap_x", width / 2).coerceIn(0, width - 1)
            val tapY = if (yRatio >= 0f) (yRatio.coerceIn(0f, 1f) * (height - 1)).roundToInt()
                else prefs.getInt("tap_y", height * 2 / 3).coerceIn(0, height - 1)
            val values = Arguments.createMap().apply {
                putInt("sensitivity", prefs.getInt("sensitivity", 5).coerceIn(1, 60))
                putInt("tapX", tapX)
                putInt("tapY", tapY)
                putInt("tapDelayMs", prefs.getInt("tap_delay_ms", 0).coerceIn(0, 2000))
                putInt("screenWidth", width)
                putInt("screenHeight", height)
                putInt("densityDpi", metrics.densityDpi)
                putInt("dotSize", prefs.getInt("dot_size", 4).coerceIn(2, 20))
                putInt("dotOpacity", prefs.getInt("dot_opacity", 100).coerceIn(0, 100))
                putInt("dotOffsetX", prefs.getInt("dot_offset_x", 0).coerceIn(-500, 500))
                putInt("dotOffsetY", prefs.getInt("dot_offset_y", 0).coerceIn(-500, 500))
                putBoolean("dotEnabled", prefs.getBoolean("dot_enabled", false))
                putBoolean("colorSensorEnabled", prefs.getBoolean("color_sensor_enabled", true))
                putInt("colorTriggerLimit", prefs.getInt("color_trigger_limit", 1).coerceIn(0, 100))
                putInt("colorTolerance", prefs.getInt("color_tolerance", 14).coerceIn(1, 60))
                putInt("referenceDelaySeconds", prefs.getInt("reference_delay_seconds", 3).coerceIn(1, 60))
                putInt("referenceChangeThreshold", prefs.getInt("reference_change_threshold", 35).coerceIn(1, 150))
                putInt("panelButtonSize", prefs.getInt("panel_button_size", 64).coerceIn(48, 140))
                putInt("panelOpacity", prefs.getInt("panel_opacity", 95).coerceIn(0, 100))
                putBoolean("panelLocked", prefs.getBoolean("panel_locked", false))
            }
            p.resolve(values)
        } catch (e: Exception) { p.reject("SETTINGS_READ", e) }
    }

    @ReactMethod
    fun setDotSettings(size: Int, opacity: Int, offsetX: Int, offsetY: Int, p: Promise) {
        val prefs = ctx.getSharedPreferences("xrecord", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("dot_size", size.coerceIn(2, 20))
            .putInt("dot_opacity", opacity.coerceIn(0, 100))
            .putInt("dot_offset_x", offsetX.coerceIn(-500, 500))
            .putInt("dot_offset_y", offsetY.coerceIn(-500, 500))
            .apply()
        try { ctx.startService(Intent(ctx, XRecordCaptureService::class.java).setAction(XRecordCaptureService.ACTION_DOT_REFRESH)) } catch (_: Exception) {}
        p.resolve(true)
    }

    @ReactMethod
    fun setDotMode(enabled: Boolean, p: Promise) {
        val action = if (enabled) XRecordCaptureService.ACTION_DOT_START else XRecordCaptureService.ACTION_DOT_STOP
        try {
            ctx.startService(Intent(ctx, XRecordCaptureService::class.java).setAction(action))
            p.resolve(true)
        } catch (e: Exception) { p.reject("DOT_MODE", e) }
    }

    @ReactMethod
    fun openPointPicker(p: Promise) {
        val opened = XRecordAccessibilityService.showPointPicker()
        if (opened) p.resolve(true) else p.reject("ACCESSIBILITY_UNAVAILABLE", "Включите XRecorder в специальных возможностях Android")
    }

    @ReactMethod
    fun startMonitoring(p: Promise) {
        val activity = ctx.currentActivity
        if (activity == null) { p.reject("NO_ACTIVITY", "Activity unavailable"); return }
        if (!Settings.canDrawOverlays(ctx)) { p.reject("OVERLAY_REQUIRED", "Overlay permission required"); return }
        if (pending != null) { p.reject("BUSY", "Permission request already active"); return }
        pending = p
        val manager = ctx.getSystemService(Activity.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        activity.startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
    }

    @ReactMethod
    fun stopMonitoring(p: Promise) {
        ctx.stopService(Intent(ctx, XRecordCaptureService::class.java))
        XRecordAccessibilityService.disarm()
        p.resolve(true)
    }

    override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_CAPTURE) return
        val promise = pending ?: return
        pending = null
        if (resultCode != Activity.RESULT_OK || data == null) {
            promise.reject("CAPTURE_DENIED", "Screen capture permission was not granted")
            return
        }
        val i = Intent(ctx, XRecordCaptureService::class.java).apply {
            action = XRecordCaptureService.ACTION_START
            putExtra(XRecordCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(XRecordCaptureService.EXTRA_DATA, data)
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            promise.resolve(true)
        } catch (e: Exception) { promise.reject("SERVICE_START_FAILED", e) }
    }

    override fun onNewIntent(intent: Intent) {}

    override fun invalidate() {
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        super.invalidate()
    }

    companion object { const val REQUEST_CAPTURE = 4821 }
}
