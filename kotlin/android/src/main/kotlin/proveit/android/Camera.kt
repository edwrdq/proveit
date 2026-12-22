package proveit.android

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * The front camera. It runs at a low frame rate and gives a JPEG when asked.
 * CameraX closes it when the app leaves the screen and opens it on return.
 */
class Camera(private val app: App) {
    private class Shot(val jpeg: ByteArray, val at: Long)
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var wanted = false
    private val taken = AtomicReference<Shot?>()
    private var on: Pair<LifecycleOwner, Preview.SurfaceProvider?>? = null

    /** The newest picture, once, or null while there is none. Then one is taken: ask again. */
    fun shot(): ByteArray? {
        val shot = taken.getAndSet(null)
        if (shot != null && SystemClock.elapsedRealtime() - shot.at < 3000) return shot.jpeg
        wanted = true
        return null
    }

    fun on(owner: LifecycleOwner, preview: Preview.SurfaceProvider? = null) {
        if (ContextCompat.checkSelfPermission(app, android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val want = owner to preview
        if (on == want) return
        on = want
        val asked = ProcessCameraProvider.getInstance(app)
        // Comes back on the main thread, maybe after somebody changed their mind.
        asked.addListener({ if (on === want) runCatching { bind(asked.get(), owner, preview) }.onFailure { System.err.println("camera: $it") } }, ContextCompat.getMainExecutor(app))
    }

    fun off() {
        if (on == null) return
        on = null; wanted = false; taken.set(null)
        val asked = ProcessCameraProvider.getInstance(app)
        asked.addListener({ if (on == null) runCatching { asked.get().unbindAll() } }, ContextCompat.getMainExecutor(app))
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bind(cameras: ProcessCameraProvider, owner: LifecycleOwner, preview: Preview.SurfaceProvider?) {
        val which = listOf(CameraSelector.DEFAULT_FRONT_CAMERA, CameraSelector.DEFAULT_BACK_CAMERA).firstOrNull { cameras.hasCamera(it) } ?: return
        // Fewer pictures per second means less heat and battery. The range with the lowest top speed that still
        // looks fine when checking the framing, and may go slower in the dark.
        val ranges = Camera2CameraInfo.from(cameras.getCameraInfo(which)).getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val slow: Range<Int>? = ranges.filter { it.upper >= 10 }.minWithOrNull(compareBy({ it.upper }, { it.lower }))
        val size = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
        val pictures = ImageAnalysis.Builder().setResolutionSelector(size).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .also { if (slow != null) Camera2Interop.Extender(it).setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, slow) }.build()
        pictures.setAnalyzer(worker, ::take)
        cameras.unbindAll()
        val screen = preview?.let { Preview.Builder().setResolutionSelector(size).build().apply { surfaceProvider = it } }
        cameras.bindToLifecycle(owner, which, *listOfNotNull(pictures, screen).toTypedArray())
    }

    private fun take(image: ImageProxy): Unit = image.use {
        if (!wanted) return@use
        wanted = false
        val raw = it.toBitmap()
        // The sensor is mounted sideways.
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(it.imageInfo.rotationDegrees.toFloat()) }, true)
        val jpeg = ByteArrayOutputStream().also { out -> upright.compress(Bitmap.CompressFormat.JPEG, 80, out) }.toByteArray()
        taken.set(Shot(jpeg, SystemClock.elapsedRealtime()))
        if (upright !== raw) upright.recycle()
        raw.recycle()
    }
}
