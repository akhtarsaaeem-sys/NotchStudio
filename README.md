# Notch Studio

A Kotlin Android utility that places a customizable floating "pill" overlay on top of other apps — useful for framing content near the camera cutout or status bar area. The app is fully offline: it requests no network permission and has no accounts, analytics, or cloud features.

## Features

* **Screen preview with direct dragging:** Drag the pill inside a scaled device-screen preview; its position is stored as normalized travel fractions so it stays valid across pill sizes, densities, orientations, and screen sizes. The floating overlay can also be dragged directly and syncs back to the dashboard.
* **Exact dimensions:** Width and height are edited in dp with device-aware limits and live numeric labels. The pill renders from the same settings, crop, and renderer everywhere, so resizing never resets the crop or introduces gaps/stretching.
* **Text or image content:** Enter short text/emoji, or pick an image and crop it in a dedicated editor (3:1, 2:1, 1:1, and Free ratios, pinch-zoom, drag-to-position, reset, and confirm). Images are copied into app-owned storage, so the pill does not depend on temporary picker URIs.
* **Appearance controls:** Background colour swatches, text colour swatches, and text size (8–40sp).
* **Persistence:** Settings, normalized crop, and the selected image survive activity recreation, configuration changes, and process death.
* **Orientation behaviour:** The overlay is hidden (window removed) in landscape and restored in portrait; the preview explains this.
* **Foreground service lifecycle:** The overlay service starts only when you tap Launch, posts a single low-priority notification with a Stop action, checks overlay permission before drawing, and stops safely if permission is revoked.

## Tech stack & requirements

* **Language:** Kotlin
* **Minimum SDK:** Android 9 (API 28)
* **Target / compile SDK:** Android 16 (API 36)
* **Core APIs:** Foreground Service (`specialUse`), `WindowManager` overlay (`TYPE_APPLICATION_OVERLAY`), `ImageDecoder`, AndroidX Activity Result APIs, Material 3 components.

## Getting started

1. Open the project in Android Studio or build with Gradle.
2. Install the APK on an Android 9+ device.
3. Tap **Launch Overlay**, allow notifications if prompted, and grant **Display over other apps** when the permission dialog opens.
4. Customize text or image content, colours, size, and position, then launch or update the overlay. Use **Stop** or the notification action to remove it.

## Permissions

* `SYSTEM_ALERT_WINDOW` — draw the floating pill over other apps (requested through system settings when you launch the overlay).
* `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` — keep the overlay alive while active.
* `POST_NOTIFICATIONS` — show the ongoing service notification on Android 13+ (optional; the overlay still launches if denied).

## Download

Prebuilt debug APKs may be available on the [Notch Studio Releases](https://github.com/akhtarsaaeem-sys/NotchStudio/releases) page. Download an APK on your device and allow installation from unknown sources if prompted.
