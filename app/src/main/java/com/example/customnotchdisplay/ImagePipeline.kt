package com.example.customnotchdisplay

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.WindowManager
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Full physical display geometry in pixels, used by overlay, previews and crop preview. */
data class ScreenBounds(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val scaledDensity: Float,
) {
    val isLandscape: Boolean get() = widthPx > heightPx
}

/** Density helpers that avoid the deprecated DisplayMetrics.scaledDensity field. */
object UiMetrics {
    /** Pixels per sp (1 scaled pixel unit) for the current font scale. */
    fun spUnit(resources: Resources): Float {
        val dm = resources.displayMetrics
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, dm)
        return if (px > 0f) px else if (dm.density > 0f) dm.density else 1f
    }
}

object DisplayBounds {
    fun read(context: Context): ScreenBounds {
        val resources = context.resources
        val dm = resources.displayMetrics
        val density = if (dm.density > 0f) dm.density else 1f
        val scaledDensity = UiMetrics.spUnit(resources)
        var w = dm.widthPixels
        var h = dm.heightPixels
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    w = bounds.width()
                    h = bounds.height()
                }
            } else {
                @Suppress("DEPRECATION")
                val real = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(real)
                if (real.widthPixels > 0 && real.heightPixels > 0) {
                    w = real.widthPixels
                    h = real.heightPixels
                }
            }
        }
        if (w <= 0) w = 1080
        if (h <= 0) h = 1920
        return ScreenBounds(w, h, density, scaledDensity)
    }
}

class ImageTooLargeException(message: String) : IOException(message)

/** App-owned storage for the selected source image. Never depends on a temporary picker URI. */
object ImageStorage {
    const val ACTIVE_FILE = "overlay_image"
    const val PENDING_FILE = "pending_overlay_image"
    const val MAX_SOURCE_BYTES = 40L * 1024L * 1024L
    private const val BUFFER_SIZE = 32 * 1024

    fun activeFile(context: Context): File = File(context.filesDir, ACTIVE_FILE)
    fun pendingFile(context: Context): File = File(context.filesDir, PENDING_FILE)

    /** Streams the picked image into the pending app-owned file, closing every stream. */
    @Throws(IOException::class)
    fun copyUriToPending(context: Context, uri: Uri) {
        val dest = pendingFile(context)
        if (dest.exists()) dest.delete()
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open selected image")
        input.use { source ->
            FileOutputStream(dest).use { out ->
                val buffer = ByteArray(BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_SOURCE_BYTES) {
                        out.flush()
                        throw ImageTooLargeException("Image exceeds ${MAX_SOURCE_BYTES / (1024 * 1024)} MB")
                    }
                    out.write(buffer, 0, read)
                }
                out.flush()
            }
        }
        if (dest.length() == 0L) {
            dest.delete()
            throw IOException("Selected image was empty")
        }
    }

    /** Moves the pending image into the active slot, replacing the previous image. */
    @Throws(IOException::class)
    fun promotePending(context: Context) {
        val pending = pendingFile(context)
        if (!ImageFileProbe.isUsable(pending)) throw IOException("No pending image")
        val active = activeFile(context)
        if (active.exists() && !active.delete()) throw IOException("Could not replace previous image")
        if (!pending.renameTo(active)) {
            // Fallback copy if rename fails on this filesystem.
            pending.inputStream().use { input ->
                FileOutputStream(active).use { out -> input.copyTo(out) }
            }
            if (!pending.delete()) pending.deleteOnExit()
        }
        if (!active.exists() || active.length() == 0L) throw IOException("Could not store image")
    }

    fun deletePending(context: Context) {
        val pending = pendingFile(context)
        if (pending.exists()) pending.delete()
    }

    fun clearActive(context: Context) {
        val active = activeFile(context)
        if (active.exists()) active.delete()
    }
}

/** Decodes upright, sampled bitmaps from app-owned files. Never called on the main thread. */
object SafeImageDecode {
    const val MAX_BITMAP_DIMENSION = 2048
    private const val TAG = "NotchStudio"

    fun decodeFile(file: File, maxDim: Int = MAX_BITMAP_DIMENSION): Bitmap? {
        if (!ImageFileProbe.isUsable(file)) return null
        return try {
            val source = ImageDecoder.createSource(file)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val sample = ImageCropMath.calculateSampleSize(w, h, maxDim)
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            if (bitmap.width <= 0 || bitmap.height <= 0) {
                bitmap.recycle()
                null
            } else {
                bitmap
            }
        } catch (e: Exception) {
            Log.w(TAG, "Image decode failed for ${file.name}", e)
            null
        } catch (o: OutOfMemoryError) {
            Log.w(TAG, "Image decode ran out of memory for ${file.name}", o)
            null
        }
    }
}

/**
 * Loads bitmaps off the main thread. Only the latest request is delivered; stale results are
 * recycled. The callback always runs on the main thread.
 */
class ImageFileLoader(private val maxDim: Int = SafeImageDecode.MAX_BITMAP_DIMENSION) {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val requestId = AtomicInteger(0)
    @Volatile
    private var closed = false

    fun load(file: File, onResult: (Bitmap?) -> Unit) {
        if (closed) return
        val id = requestId.incrementAndGet()
        executor.execute {
            val bitmap = if (closed) null else SafeImageDecode.decodeFile(file, maxDim)
            main.post {
                if (closed || id != requestId.get()) {
                    if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
                    return@post
                }
                onResult(bitmap)
            }
        }
    }

    fun close() {
        closed = true
        requestId.incrementAndGet()
        executor.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }
}
