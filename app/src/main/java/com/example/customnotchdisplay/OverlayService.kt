package com.example.customnotchdisplay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Foreground service that owns the floating overlay window. All appearance and geometry come
 * from OverlaySettingsStore (single source of truth). The service listens for preference changes
 * so live edits update the window without restarting the service or rebuilding the notification.
 */
class OverlayService : Service() {

    companion object {
        private const val TAG = "NotchStudio"
        const val CHANNEL_ID = "OverlayServiceChannel"
        const val NOTIFICATION_ID = 9912
        const val ACTION_START = OverlayActions.ACTION_START
        const val ACTION_STOP = OverlayActions.ACTION_STOP

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isOverlayAttached: Boolean = false
            private set

        /** Invoked on the main thread when the service starts or stops. Same-process only. */
        @Volatile
        var stateListener: (() -> Unit)? = null

        fun startIntent(context: Context): Intent =
            Intent(context, OverlayService::class.java).setAction(ACTION_START)

        fun stopIntent(context: Context): Intent =
            Intent(context, OverlayService::class.java).setAction(ACTION_STOP)
    }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var store: OverlaySettingsStore
    private lateinit var imageLoader: ImageFileLoader

    private var overlayView: OverlayPillView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var appliedSettings: OverlaySettings? = null
    private var cachedNotification: Notification? = null

    private var bitmap: Bitmap? = null
    private var loadedImageVersion = -1L
    private var loadingImageVersion = -1L
    private var failedImageVersion = -1L
    private var bitmapRequestedVersion = -1L

    private var destroyed = false
    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop by lazy { ViewConfiguration.get(this).scaledTouchSlop }

    // Overlay drag state
    private var dragging = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downRawX = 0f
    private var downRawY = 0f
    private var startLayoutX = 0
    private var startLayoutY = 0

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (!destroyed) applyCurrentSettings()
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = SettingsKeys.prefs(this)
        val bounds = DisplayBounds.read(this)
        store = OverlaySettingsStore(
            SharedPrefsStore(prefs),
            MigrationInfo(bounds.widthPx, bounds.heightPx, bounds.density),
        )
        imageLoader = ImageFileLoader()
        createNotificationChannel()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        isRunning = true
        stateListener?.invoke()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must always post the foreground notification promptly once started as a foreground service.
        // The notification (and channel) are built only once per service instance, never per update.
        val notification = cachedNotification ?: buildNotification().also { cachedNotification = it }
        startForegroundCompat(notification)

        when (OverlayServicePolicy.commandFor(intent?.action, Settings.canDrawOverlays(this))) {
            OverlayServiceCommand.STOP -> {
                detachSafely()
                stopSelf()
                return START_NOT_STICKY
            }
            OverlayServiceCommand.DENIED -> {
                Log.w(TAG, "Overlay permission is not granted; stopping overlay service")
                detachSafely()
                stopSelf()
                return START_NOT_STICKY
            }
            OverlayServiceCommand.SHOW -> Unit
        }

        // A null intent happens when the system restarts a START_STICKY service (e.g. after
        // process death). applyCurrentSettings() always restores from persisted settings and
        // never overwrites them with defaults.
        applyCurrentSettings(force = true)
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!destroyed) applyCurrentSettings(force = true)
    }

    private fun applyCurrentSettings(force: Boolean = false) {
        if (destroyed) return
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission revoked; stopping overlay service")
            detachSafely()
            stopSelf()
            return
        }
        val screen = DisplayBounds.read(this)
        val settings = OverlayLimits.fromDisplay(screen.widthPx, screen.heightPx, screen.density)
            .clamp(store.load())
        appliedSettings = settings
        ensureView()

        // Keep the bitmap in sync with the persisted image revision.
        if (settings.mode == OverlayContentMode.IMAGE && settings.hasImage) {
            if (loadedImageVersion != settings.imageVersion &&
                loadingImageVersion != settings.imageVersion &&
                failedImageVersion != settings.imageVersion
            ) {
                requestImage(settings.imageVersion)
            }
        } else if (!settings.hasImage) {
            val old = bitmap
            bitmap = null
            loadedImageVersion = -1L
            failedImageVersion = -1L
            if (old != null && !old.isRecycled) old.recycle()
        }

        val view = overlayView ?: return
        view.render(settings, bitmap)

        val pillW = OverlayGeometry.pillWidthPx(settings, screen.density)
        val pillH = OverlayGeometry.pillHeightPx(settings, screen.density)
        val pos = OverlayGeometry.positionPx(
            screen.widthPx, screen.heightPx, pillW, pillH,
            settings.xFraction, settings.yFraction,
        )
        val p = layoutParams ?: createLayoutParams().also { layoutParams = it }
        val geometryChanged = p.width != pillW || p.height != pillH || p.x != pos.x || p.y != pos.y
        p.width = pillW
        p.height = pillH
        p.x = pos.x
        p.y = pos.y

        val shouldShow = OverlayServicePolicy.shouldShowInOrientation(screen.isLandscape)
        if (!shouldShow) {
            // Remove the window entirely in landscape (setting GONE would keep an invisible
            // window that could still intercept touches).
            detachSafely()
            return
        }

        if (!isAttached()) {
            attachView(view, p)
        } else if (geometryChanged || force) {
            try {
                windowManager.updateViewLayout(view, p)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Overlay view was detached before update", e)
                attachView(view, p)
            } catch (e: SecurityException) {
                Log.w(TAG, "Overlay update rejected", e)
                detachSafely()
                stopSelf()
            } catch (e: WindowManager.BadTokenException) {
                Log.w(TAG, "Overlay update token invalid", e)
                detachSafely()
                stopSelf()
            } catch (e: Exception) {
                Log.w(TAG, "Overlay update failed", e)
                detachSafely()
                stopSelf()
            }
        }
    }

    private fun requestImage(version: Long) {
        loadingImageVersion = version
        bitmapRequestedVersion = version
        imageLoader.load(ImageStorage.activeFile(this)) { loaded ->
            loadingImageVersion = -1L
            if (destroyed) {
                loaded?.recycle()
                return@load
            }
            val current = appliedSettings
            if (current == null || current.imageVersion != version || !current.hasImage) {
                // Settings changed while loading; discard stale result.
                loaded?.recycle()
                return@load
            }
            if (loaded == null) {
                Log.w(TAG, "Saved overlay image is missing or unreadable (version $version)")
                failedImageVersion = version
                val old = bitmap
                bitmap = null
                loadedImageVersion = -1L
                if (old != null && !old.isRecycled) old.recycle()
                overlayView?.render(current, bitmap)
            } else {
                val old = bitmap
                bitmap = loaded
                loadedImageVersion = version
                failedImageVersion = -1L
                if (old != null && old !== loaded && !old.isRecycled) old.recycle()
                overlayView?.render(current, bitmap)
            }
        }
    }

    private fun ensureView() {
        if (overlayView == null) {
            overlayView = OverlayPillView(this).apply {
                isClickable = true
                val pillView = this
                touchHandler = { event -> handleOverlayTouch(pillView, event) }
            }
        }
        if (layoutParams == null) {
            layoutParams = createLayoutParams()
        }
    }

    private fun createLayoutParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                // Position relative to the full physical display (including status bar,
                // navigation bar and cutout) so params.x/y match DisplayBounds and the preview.
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // TOP|START with layout-in-screen places x/y from the display's top-left corner.
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Do not let the window manager inset the overlay for system bars: the user may
                // place the pill anywhere inside the full display, including the nav-bar region.
                fitInsetsTypes = 0
                fitInsetsSides = 0
                // Allow reaching cutout/status-bar edges on all sides.
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun isAttached(): Boolean = overlayView?.parent != null

    private fun attachView(view: OverlayPillView, params: WindowManager.LayoutParams) {
        if (view.parent != null) {
            isOverlayAttached = true
            return
        }
        try {
            windowManager.addView(view, params)
            isOverlayAttached = true
        } catch (e: SecurityException) {
            Log.w(TAG, "Overlay permission missing while adding view", e)
            isOverlayAttached = false
            stopSelf()
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "Overlay token rejected", e)
            isOverlayAttached = false
            stopSelf()
        } catch (e: Exception) {
            Log.w(TAG, "Could not add overlay view", e)
            isOverlayAttached = false
            stopSelf()
        }
    }

    private fun detachSafely() {
        val view = overlayView
        if (view != null && view.parent != null) {
            try {
                windowManager.removeView(view)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Overlay view already removed", e)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove overlay view", e)
            }
        }
        isOverlayAttached = false
    }

    // ---------------------------------------------------------------------
    // Touch / drag
    // ---------------------------------------------------------------------

    private fun rawX(event: MotionEvent, pointerIndex: Int): Float =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) event.getRawX(pointerIndex) else event.rawX

    private fun rawY(event: MotionEvent, pointerIndex: Int): Float =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) event.getRawY(pointerIndex) else event.rawY

    private fun handleOverlayTouch(view: View, event: MotionEvent): Boolean {
        val params = layoutParams ?: return false
        val screen = DisplayBounds.read(this)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                val idx = event.findPointerIndex(activePointerId)
                downRawX = rawX(event, idx)
                downRawY = rawY(event, idx)
                startLayoutX = params.x
                startLayoutY = params.y
                dragging = false
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Keep tracking the original pointer; ignore extra fingers.
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) return true
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val dx = rawX(event, idx) - downRawX
                val dy = rawY(event, idx) - downRawY
                if (!dragging && hypot(dx, dy) > touchSlop) {
                    dragging = true
                }
                if (!dragging) return true
                val targetX = startLayoutX + dx.roundToInt()
                val targetY = startLayoutY + dy.roundToInt()
                val clamped = OverlayGeometry.clampPx(
                    targetX, targetY, screen.widthPx, screen.heightPx, params.width, params.height,
                )
                if (clamped.x != params.x || clamped.y != params.y) {
                    params.x = clamped.x
                    params.y = clamped.y
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "Overlay detached during drag", e)
                        resetDrag()
                        return true
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Overlay permission lost during drag", e)
                        resetDrag()
                        stopSelf()
                        return true
                    } catch (e: Exception) {
                        Log.w(TAG, "Overlay move failed", e)
                        resetDrag()
                        return true
                    }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        downRawX = rawX(event, newIndex)
                        downRawY = rawY(event, newIndex)
                        startLayoutX = params.x
                        startLayoutY = params.y
                    } else {
                        resetDrag()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) persistPosition(params, screen)
                resetDrag()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) persistPosition(params, screen)
                resetDrag()
                return true
            }
        }
        return true
    }

    private fun persistPosition(params: WindowManager.LayoutParams, screen: ScreenBounds) {
        val frac = OverlayGeometry.fractionsFromPx(
            params.x, params.y, screen.widthPx, screen.heightPx, params.width, params.height,
        )
        try {
            store.update { it.copy(xFraction = frac.first, yFraction = frac.second) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist overlay position", e)
        }
    }

    private fun resetDrag() {
        dragging = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
    }

    // ---------------------------------------------------------------------
    // Notification
    // ---------------------------------------------------------------------

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            flags,
        )
        val stopIntent = PendingIntent.getService(this, 1, stopIntent(this), flags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_overlay)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(contentIntent)
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        destroyed = true
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister preference listener", e)
        }
        imageLoader.close()
        handler.removeCallbacksAndMessages(null)
        detachSafely()
        overlayView = null
        cachedNotification = null
        bitmap?.let { if (!it.isRecycled) it.recycle() }
        bitmap = null
        isRunning = false
        isOverlayAttached = false
        stateListener?.invoke()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
