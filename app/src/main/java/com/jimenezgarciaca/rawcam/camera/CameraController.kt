package com.jimenezgarciaca.rawcam.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as CM
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.media.ExifInterface
import android.media.Image
import android.media.ImageReader
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import com.jimenezgarciaca.rawcam.diag.CameraThread
import com.jimenezgarciaca.rawcam.diag.createSession
import com.jimenezgarciaca.rawcam.diag.open
import com.jimenezgarciaca.rawcam.diag.saveImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow
import kotlin.math.roundToInt

private const val TAG = "RAWcam"

/** Exposición máxima del preview: por encima, se compensa con ISO. */
private const val PREVIEW_MAX_EXPOSURE_NS = 66_000_000L

/** Duración mínima de frame del preview (30 fps). */
private const val PREVIEW_FRAME_NS = 33_333_333L

class CameraController(private val context: Context) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = CameraThread()

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var rawReader: ImageReader? = null
    private var jpegReader: ImageReader? = null
    private var previewSurface: Surface? = null

    @Volatile
    var lens: Lens? = null
        private set

    @Volatile
    private var settings = ShotSettings()

    @Volatile
    var metering = Metering(16_666_666L, 100)
        private set

    /** Se llama en el hilo de cámara, como mucho unas 6 veces por segundo. */
    var onReadout: ((Readout) -> Unit)? = null
    private var lastReadoutMs = 0L

    private val pendingRaw = AtomicReference<CompletableDeferred<Image>?>(null)
    private val pendingJpeg = AtomicReference<CompletableDeferred<Image>?>(null)

    private fun deliverTo(target: AtomicReference<CompletableDeferred<Image>?>) =
        ImageReader.OnImageAvailableListener { reader ->
            val image = try { reader.acquireNextImage() } catch (e: IllegalStateException) { null }
                ?: return@OnImageAvailableListener
            if (target.getAndSet(null)?.complete(image) != true) image.close()
        }

    suspend fun open(lens: Lens, texture: SurfaceTexture, initial: ShotSettings) {
        close()
        this.lens = lens
        this.settings = initial
        try {
            val map = lens.chars.get(CC.SCALER_STREAM_CONFIGURATION_MAP)
                ?: throw IllegalStateException("la cámara no informa de tamaños de salida")
            val previewSize = choosePreviewSize(map.getOutputSizes(SurfaceTexture::class.java))
            texture.setDefaultBufferSize(previewSize.width, previewSize.height)
            val surface = Surface(texture)
            previewSurface = surface

            rawReader = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height }
                ?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.RAW_SENSOR, 3) }
                ?.also { it.setOnImageAvailableListener(deliverTo(pendingRaw), thread.handler) }
            jpegReader = map.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width.toLong() * it.height }
                ?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.JPEG, 3) }
                ?.also { it.setOnImageAvailableListener(deliverTo(pendingJpeg), thread.handler) }

            val dev = manager.open(lens.logicalId, thread.handler)
            device = dev
            val outputs = listOfNotNull(surface, rawReader?.surface, jpegReader?.surface).map { s ->
                OutputConfiguration(s).also { o -> lens.physicalId?.let { o.setPhysicalCameraId(it) } }
            }
            session = dev.createSession(outputs, thread.executor)
            startPreview()
        } catch (e: Exception) {
            // Incluye la cancelación: no dejar la cámara a medio abrir.
            close()
            throw e
        }
    }

    private fun choosePreviewSize(sizes: Array<Size>?): Size {
        val all = sizes?.toList().orEmpty()
        val fourThirds = all.filter { it.width * 3 == it.height * 4 && it.width <= 1920 }
        return fourThirds.maxByOrNull { it.width.toLong() * it.height }
            ?: all.minByOrNull { kotlin.math.abs(it.width.toLong() * it.height - 1440L * 1080) }
            ?: Size(1440, 1080)
    }

    fun close() {
        try { session?.close() } catch (e: Exception) { Log.w(TAG, "cerrando sesión", e) }
        session = null
        try { device?.close() } catch (e: Exception) { Log.w(TAG, "cerrando cámara", e) }
        device = null
        rawReader?.close()
        rawReader = null
        jpegReader?.close()
        jpegReader = null
        previewSurface?.release()
        previewSurface = null
        pendingRaw.getAndSet(null)?.cancel()
        pendingJpeg.getAndSet(null)?.cancel()
    }

    fun release() {
        close()
        thread.close()
    }

    fun setSettings(s: ShotSettings) {
        settings = s
        startPreview()
    }

    private fun startPreview() {
        val dev = device ?: return
        val ses = session ?: return
        val surface = previewSurface ?: return
        try {
            val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(surface)
            applySettings(builder, settings, forPreview = true)
            ses.setRepeatingRequest(builder.build(), previewCallback, thread.handler)
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo iniciar el preview", e)
        }
    }

    private fun resultFor(result: TotalCaptureResult): CaptureResult {
        val physical = lens?.physicalId ?: return result
        return result.physicalCameraTotalResults[physical] ?: result
    }

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            val res = resultFor(result)
            val exposure = res.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val iso = res.get(CaptureResult.SENSOR_SENSITIVITY)
            if (settings.exposureFullyAuto && exposure != null && iso != null) {
                metering = Metering(exposure, iso)
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastReadoutMs >= 160) {
                lastReadoutMs = now
                onReadout?.invoke(
                    Readout(
                        exposureNs = exposure,
                        iso = iso,
                        focusDiopters = res.get(CaptureResult.LENS_FOCUS_DISTANCE),
                        frameDurationNs = res.get(CaptureResult.SENSOR_FRAME_DURATION),
                    ),
                )
            }
        }
    }

    /**
     * Exposición e ISO que se aplicarán. Con un parámetro en automático, el otro
     * se calcula para mantener la exposición medida, corregida por la
     * compensación.
     */
    fun resolveExposure(s: ShotSettings = settings, forPreview: Boolean = false): Pair<Long, Int> {
        val l = lens
        val expRange = l?.exposureRange
        val isoRange = l?.isoRange
        val stepEv = l?.chars?.get(CC.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)
        val m = metering
        val product = m.exposureNs.toDouble() * m.iso * 2.0.pow(s.evSteps * stepEv)
        var exposure = if (s.shutterAuto) product / s.iso else s.exposureNs.toDouble()
        if (expRange != null) exposure = exposure.coerceIn(expRange.lower.toDouble(), expRange.upper.toDouble())
        var iso = if (s.isoAuto) product / exposure else s.iso.toDouble()
        if (isoRange != null) iso = iso.coerceIn(isoRange.lower.toDouble(), isoRange.upper.toDouble())
        if (forPreview && exposure > PREVIEW_MAX_EXPOSURE_NS) {
            iso *= exposure / PREVIEW_MAX_EXPOSURE_NS
            if (isoRange != null) iso = iso.coerceAtMost(isoRange.upper.toDouble())
            exposure = PREVIEW_MAX_EXPOSURE_NS.toDouble()
        }
        return exposure.toLong() to iso.roundToInt()
    }

    /** Duración prevista de la exposición del próximo disparo. */
    fun expectedExposureNs(): Long =
        if (settings.exposureFullyAuto) metering.exposureNs else resolveExposure().first

    private fun applySettings(b: CaptureRequest.Builder, s: ShotSettings, forPreview: Boolean) {
        val l = lens ?: return
        b.set(CaptureRequest.CONTROL_MODE, CM.CONTROL_MODE_AUTO)
        if (s.exposureFullyAuto) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CM.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, s.evSteps)
        } else {
            val (exposure, iso) = resolveExposure(s, forPreview)
            b.set(CaptureRequest.CONTROL_AE_MODE, CM.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(exposure, if (forPreview) PREVIEW_FRAME_NS else 0L))
        }
        if (s.focusAuto) {
            val mode = when {
                CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE in l.afModes -> CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                CM.CONTROL_AF_MODE_AUTO in l.afModes -> CM.CONTROL_AF_MODE_AUTO
                else -> CM.CONTROL_AF_MODE_OFF
            }
            b.set(CaptureRequest.CONTROL_AF_MODE, mode)
        } else {
            b.set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_OFF)
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusDiopters.coerceIn(0f, l.minFocusDiopters))
        }
        val awb = if (s.awbMode in l.awbModes) s.awbMode else CM.CONTROL_AWB_MODE_AUTO
        b.set(CaptureRequest.CONTROL_AWB_MODE, awb)
    }

    /** Orientación de la foto en grados, según la posición del móvil. */
    private fun captureRotation(l: Lens, deviceDegrees: Int): Int {
        val device = if (deviceDegrees < 0) 0 else ((deviceDegrees + 45) / 90 * 90) % 360
        val signed = if (l.isFront) -device else device
        return (l.sensorOrientation + signed + 360) % 360
    }

    private fun exifOrientation(degrees: Int): Int = when (degrees) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    /** Dispara y guarda. Devuelve los nombres de los ficheros guardados. */
    suspend fun capture(format: OutputFormat, deviceDegrees: Int): List<String> {
        val l = lens ?: throw IllegalStateException("cámara cerrada")
        val dev = device ?: throw IllegalStateException("cámara cerrada")
        val ses = session ?: throw IllegalStateException("cámara cerrada")
        val raw: ImageReader? = if (format.raw) {
            rawReader ?: throw IllegalStateException("esta cámara no ofrece RAW")
        } else {
            null
        }
        val jpeg: ImageReader? = if (format.jpeg) {
            jpegReader ?: throw IllegalStateException("esta cámara no ofrece JPEG")
        } else {
            null
        }

        val rawDeferred = raw?.let { CompletableDeferred<Image>().also { d -> pendingRaw.set(d) } }
        val jpegDeferred = jpeg?.let { CompletableDeferred<Image>().also { d -> pendingJpeg.set(d) } }
        val resultDeferred = CompletableDeferred<TotalCaptureResult>()

        val rotation = captureRotation(l, deviceDegrees)
        val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        raw?.let { builder.addTarget(it.surface) }
        jpeg?.let { builder.addTarget(it.surface) }
        applySettings(builder, settings, forPreview = false)
        if (l.hasLensShadingMap) {
            builder.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CM.STATISTICS_LENS_SHADING_MAP_MODE_ON)
        }
        builder.set(CaptureRequest.JPEG_ORIENTATION, rotation)
        builder.set(CaptureRequest.JPEG_QUALITY, 95.toByte())

        val timeoutMs = expectedExposureNs() / 1_000_000 + 15_000
        ses.capture(builder.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                resultDeferred.complete(result)
            }

            override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                resultDeferred.completeExceptionally(IllegalStateException("captura fallida (${failure.reason})"))
            }
        }, thread.handler)

        var rawImage: Image? = null
        var jpegImage: Image? = null
        try {
            val result = withTimeout(timeoutMs) { resultDeferred.await() }
            rawImage = rawDeferred?.let { withTimeout(timeoutMs) { it.await() } }
            jpegImage = jpegDeferred?.let { withTimeout(timeoutMs) { it.await() } }
            val forDng = resultFor(result)
            val base = "RAWcam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date())
            val rawToSave = rawImage
            val jpegToSave = jpegImage
            return withContext(Dispatchers.IO) {
                val saved = mutableListOf<String>()
                if (rawToSave != null) {
                    DngCreator(l.chars, forDng).use { dng ->
                        dng.setOrientation(exifOrientation(rotation))
                        dng.setDescription("RAWcam ${l.label}")
                        saveImage(context, "$base.dng", "image/x-adobe-dng") { out -> dng.writeImage(out, rawToSave) }
                    }
                    saved += "$base.dng"
                }
                if (jpegToSave != null) {
                    val buffer = jpegToSave.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    saveImage(context, "$base.jpg", "image/jpeg") { out -> out.write(bytes) }
                    saved += "$base.jpg"
                }
                saved
            }
        } finally {
            pendingRaw.compareAndSet(rawDeferred, null)
            pendingJpeg.compareAndSet(jpegDeferred, null)
            rawImage?.close()
            jpegImage?.close()
        }
    }
}
