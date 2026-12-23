package ai.flare.android.capabilities

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Optional, explicit-consent MediaProjection single-frame screen awareness helper.
 *
 * Privacy & Play-policy guarantees:
 *  - Only active after the user explicitly approves the Android system MediaProjection dialog.
 *  - Respects Android `FLAG_SECURE` windows (banking/DRM/password screens automatically render black).
 *  - Captures a single downscaled JPEG on demand during a user turn; never continuously records or saves to disk.
 *  - Revocable immediately via `release()` or when the voice session ends.
 */
class ScreenCaptureSession(private val context: Context) {

    private var projection: MediaProjection? = null

    val isActive: Boolean
        get() = projection != null

    fun createConsentIntent(): Intent {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return mgr.createScreenCaptureIntent()
    }

    fun attachGrant(resultCode: Int, data: Intent): Boolean {
        release()
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = try {
            mgr.getMediaProjection(resultCode, data)
        } catch (_: Throwable) {
            null
        } ?: return false
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                projection = null
            }
        }, Handler(Looper.getMainLooper()))
        projection = mp
        return true
    }

    /** Capture one downscaled JPEG frame (max 720px wide) in memory; returns null if inactive or timed out. */
    suspend fun captureSingleFrameJpeg(): ByteArray? {
        val mp = projection ?: return null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val scale = (720f / metrics.widthPixels.coerceAtLeast(1)).coerceAtMost(1f)
        val width = (metrics.widthPixels * scale).toInt().coerceAtLeast(320)
        val height = (metrics.heightPixels * scale).toInt().coerceAtLeast(320)
        val density = metrics.densityDpi

        return withTimeoutOrNull(1800L) {
            suspendCancellableCoroutine { cont ->
                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                var virtualDisplay: VirtualDisplay? = null
                var resumed = false

                fun cleanup() {
                    try { virtualDisplay?.release() } catch (_: Throwable) {}
                    try { reader.close() } catch (_: Throwable) {}
                }

                reader.setOnImageAvailableListener({ r ->
                    if (resumed) return@setOnImageAvailableListener
                    val image = try { r.acquireLatestImage() } catch (_: Throwable) { null } ?: return@setOnImageAvailableListener
                    try {
                        val plane = image.planes[0]
                        val rowStride = plane.rowStride
                        val pixelStride = plane.pixelStride
                        val rowPadding = rowStride - pixelStride * width
                        val bitmap = Bitmap.createBitmap(
                            width + rowPadding / pixelStride,
                            height,
                            Bitmap.Config.ARGB_8888
                        )
                        bitmap.copyPixelsFromBuffer(plane.buffer)
                        val cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height)
                        bitmap.recycle()
                        val baos = ByteArrayOutputStream()
                        cropped.compress(Bitmap.CompressFormat.JPEG, 72, baos)
                        cropped.recycle()
                        resumed = true
                        cleanup()
                        if (cont.isActive) cont.resume(baos.toByteArray())
                    } catch (_: Throwable) {
                        resumed = true
                        cleanup()
                        if (cont.isActive) cont.resume(null)
                    } finally {
                        try { image.close() } catch (_: Throwable) {}
                    }
                }, Handler(Looper.getMainLooper()))

                virtualDisplay = try {
                    mp.createVirtualDisplay(
                        "FlareScreenSnapshot",
                        width,
                        height,
                        density,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        reader.surface,
                        null,
                        Handler(Looper.getMainLooper())
                    )
                } catch (_: Throwable) {
                    cleanup()
                    if (cont.isActive) cont.resume(null)
                    null
                }

                cont.invokeOnCancellation { cleanup() }
            }
        }
    }

    fun release() {
        try {
            projection?.stop()
        } catch (_: Throwable) {
            // ignore
        } finally {
            projection = null
        }
    }
}
