package com.example.customnotchdisplay

import java.io.File

/** Pure action names shared by the service and its notification. */
object OverlayActions {
    const val ACTION_START = "com.example.customnotchdisplay.action.START_OVERLAY"
    const val ACTION_STOP = "com.example.customnotchdisplay.action.STOP_OVERLAY"
}

/** Pure file checks used to detect missing or empty persisted images before decoding. */
object ImageFileProbe {
    fun isUsable(file: File): Boolean = file.isFile && file.length() > 0L
}

/** What the overlay service should do for a given start command. */
enum class OverlayServiceCommand {
    /** Restore settings from storage and show/update the overlay. */
    SHOW,
    /** Stop the service and remove the overlay. */
    STOP,
    /** Overlay permission is missing or revoked: stop without touching the window. */
    DENIED,
}

/**
 * Pure decision logic for the overlay service so null-intent restarts, explicit stops and
 * permission-denied cases can be unit tested without an Android device.
 */
object OverlayServicePolicy {

    /**
     * A null action means the system restarted the sticky service after process death; the
     * service must restore persisted settings, so it behaves exactly like an explicit start.
     */
    fun commandFor(action: String?, overlayPermissionGranted: Boolean): OverlayServiceCommand =
        when {
            action == OverlayActions.ACTION_STOP -> OverlayServiceCommand.STOP
            !overlayPermissionGranted -> OverlayServiceCommand.DENIED
            else -> OverlayServiceCommand.SHOW
        }

    /** The overlay is only attached in portrait; landscape removes the window entirely. */
    fun shouldShowInOrientation(isLandscape: Boolean): Boolean = !isLandscape

    /**
     * Image content is drawn only when the image is active, exists in settings and its bitmap
     * actually decoded. Otherwise the renderer falls back to text/background without altering
     * persisted settings.
     */
    fun shouldDrawImage(mode: OverlayContentMode, hasImage: Boolean, imageAvailable: Boolean): Boolean =
        mode == OverlayContentMode.IMAGE && hasImage && imageAvailable
}
