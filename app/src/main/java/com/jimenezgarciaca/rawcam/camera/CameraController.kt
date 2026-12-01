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
import android.hardware.camera2.params.MeteringRectangle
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
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

private const val TAG = "RAWcam"

/** Exposición máxima del preview: por encima, se compensa con ISO. */
private const val PREVIEW_MAX_EXPOSURE_NS = 66_000_000L

/** Duración mínima de frame del preview (30 fps). */
private const val PREVIEW_FRAME_NS = 33_333_333L

/**
 * Media del canal verde (fracción del rango útil del RAW) que la exposición
 * automática propia considera bien expuesta: unos 3,3 EV por debajo de la
 * saturación, como el gris medio en una cámara convencional.
 */
private const val TARGET_MEAN = 0.10

/** Margen hasta la saturación que deja la medición de altas luces. */
private const val HIGHLIGHT_MARGIN_EV = 0.5

/** Velocidad más lenta que elige la exposición automática (1/15 s). */
private const val SLOWEST_AUTO_SHUTTER_NS = 66_666_666L

/** Lado de la zona de enfoque, como fracción del ancho del área activa. */
private const val FOCUS_REGION_FRACTION = 0.12f

class CameraController(private val context: Context) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = CameraThread()

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var rawReader: ImageReader? = null
    private var previewSurface: Surface? = null

    @Volatile
    var lens: Lens? = null
        private set

    @Volatile
    private var settings = ShotSettings()

    /**
     * Punto de enfoque en coordenadas 0-1 del visor. Con enfoque automático
     * siempre hay uno (el centro por defecto), para saber dónde enfoca.
     */
    @Volatile
    private var focusPoint: Pair<Float, Float> = 0.5f to 0.5f

    /** Enfoque fijado en el punto (mantener pulsado); si no, continuo sobre él. */
    @Volatile
    private var focusLocked = false

    /** El punto lo ha elegido el usuario: solo entonces se mide la exposición ahí. */
    @Volatile
    private var focusChosen = false

    @Volatile
    var metering = Metering(16_666_666L, 100)
        private set

    /** Se llama en el hilo de cámara, como mucho unas 6 veces por segundo. */
    var onReadout: ((Readout) -> Unit)? = null
    private var lastReadoutMs = 0L

    private val pendingRaw = AtomicReference<CompletableDeferred<Image>?>(null)

    /** Marca de tiempo del disparo en curso; -1 hasta que empieza la exposición. */
    @Volatile
    private var stillTimestamp = -1L

    /** RAW recibido antes de saber la marca de tiempo del disparo (solo hilo de cámara). */
    private var stillCandidate: Image? = null

    /** Analizador de los RAW del preview; nulo con la cámara cerrada. */
    @Volatile
    private var analyzer: RawAnalyzer? = null

    /** Se llama en el hilo de cámara con cada análisis (3 veces por segundo). */
    var onStats: ((RawStats) -> Unit)? = null

    /** Exposición × ISO de los últimos frames del preview, por marca de tiempo (solo hilo de cámara). */
    private val frameProducts = object : LinkedHashMap<Long, Double>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Double>?): Boolean = size > 32
    }
    private var lastFrameProduct: Double? = null

    /**
     * La exposición automática es propia y se mide sobre el RAW. Al abrir la
     * cámara se usa el AE del Pixel solo como punto de partida, hasta el
     * primer análisis.
     */
    @Volatile
    private var ownAeReady = false

    /** Tamaño del buffer del visor, para el focus peaking. */
    @Volatile
    var previewSize: Size? = null
        private set

    suspend fun open(lens: Lens, texture: SurfaceTexture, initial: ShotSettings) {
        close()
        this.lens = lens
        this.settings = initial
        this.focusPoint = 0.5f to 0.5f
        this.focusLocked = false
        this.focusChosen = false
        this.ownAeReady = false
        try {
            val map = lens.chars.get(CC.SCALER_STREAM_CONFIGURATION_MAP)
                ?: throw IllegalStateException("la cámara no informa de tamaños de salida")
            val rawSize = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height }
                ?: throw IllegalStateException("esta cámara no ofrece RAW")
            val previewSize = choosePreviewSize(map.getOutputSizes(SurfaceTexture::class.java))
            texture.setDefaultBufferSize(previewSize.width, previewSize.height)
            this.previewSize = previewSize
            val surface = Surface(texture)
            previewSurface = surface

            analyzer = RawAnalyzer(lens.chars, rawSize.width, rawSize.height)
            val reader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 4)
            reader.setOnImageAvailableListener({ r -> onRawImage(r) }, thread.handler)
            rawReader = reader

            val dev = manager.open(lens.logicalId, thread.handler)
            device = dev
            val outputs = listOf(surface, reader.surface).map { s ->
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
        analyzer = null
        // El lector se cierra en el hilo de cámara, después de cualquier análisis en curso.
        val reader = rawReader
        rawReader = null
        thread.handler.post {
            stillCandidate?.close()
            stillCandidate = null
            frameProducts.clear()
            lastFrameProduct = null
            reader?.close()
        }
        previewSurface?.release()
        previewSurface = null
        pendingRaw.getAndSet(null)?.cancel()
    }

    /** Hilo de cámara: reparte cada RAW entre el disparo en curso y el análisis. */
    private fun onRawImage(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (e: IllegalStateException) { null } ?: return
        val pending = pendingRaw.get()
        if (pending != null) {
            val ts = stillTimestamp
            if (ts == image.timestamp) {
                if (pendingRaw.compareAndSet(pending, null)) pending.complete(image) else image.close()
                return
            }
            if (ts == -1L) {
                // Aún no se sabe qué frame es el del disparo: se guarda por si lo es.
                stillCandidate?.close()
                stillCandidate = image
                return
            }
        }
        analyze(image)
    }

    /** Hilo de cámara: analiza un RAW del preview y ajusta la medición en vivo. */
    private fun analyze(image: Image) {
        val a = analyzer
        val callback = onStats
        if (a == null || callback == null) {
            image.close()
            return
        }
        val stats = try {
            a.analyze(image)
        } catch (e: Exception) {
            Log.w(TAG, "análisis RAW", e)
            null
        } finally {
            image.close()
        }
        if (stats == null) return
        updateLiveMetering(stats)
        callback(stats)
    }

    /** Punto de enfoque en coordenadas del sensor (0-1). */
    private fun focusPointOnSensor(l: Lens): Pair<Float, Float> {
        val (u, v) = focusPoint
        val x = if (l.isFront) 1f - u else u
        return when (l.sensorOrientation) {
            90 -> v to 1f - x
            180 -> 1f - x to 1f - v
            270 -> 1f - v to x
            else -> x to v
        }
    }

    /** Media del verde a medir según el modo de medición (salvo el de altas luces). */
    private fun meteringMean(l: Lens, stats: RawStats, mode: MeteringMode): Float = when (mode) {
        MeteringMode.CENTER -> stats.centerWeightedMean() ?: stats.meanFraction
        MeteringMode.SPOT -> {
            val (sx, sy) = focusPointOnSensor(l)
            stats.meanAround(sx, sy, radius = 0.06f) ?: stats.meanFraction
        }
        else -> stats.meanFraction
    }

    /**
     * Exposición automática propia (y medición en vivo con exposición
     * parcialmente manual). Según el modo, lleva la media del verde del RAW a
     * [TARGET_MEAN] o el 0,1 % más brillante a [HIGHLIGHT_MARGIN_EV] de la
     * saturación, corregido por la compensación. Con AE-L no cambia nada.
     */
    private fun updateLiveMetering(stats: RawStats) {
        val s = settings
        val l = lens ?: return
        if (s.exposureFullyManual) return
        if (s.exposureFullyAuto && !ownAeReady) {
            // Primer análisis: a partir de aquí manda la medición propia, desde lo que dio el AE.
            ownAeReady = true
            startPreview()
            return
        }
        if (s.aeLocked) return
        val stepEv = l.chars.get(CC.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)
        val comp = 2.0.pow(s.evSteps * stepEv)
        val product = frameProducts[stats.timestamp] ?: lastFrameProduct ?: return
        // Exposición × ISO "neutra" (sin compensación) que pide la medición.
        val headroom = stats.headroomEv
        val needed = when {
            s.meteringMode == MeteringMode.HIGHLIGHTS && stats.clippedFraction > 0.0005f -> product / 2.0 / comp
            s.meteringMode == MeteringMode.HIGHLIGHTS && headroom != null ->
                product * 2.0.pow(headroom - HIGHLIGHT_MARGIN_EV) / comp
            else -> {
                val mean = meteringMean(l, stats, s.meteringMode).coerceAtLeast(0.002f)
                product / comp * TARGET_MEAN / mean
            }
        }
        val current = metering.exposureNs.toDouble() * metering.iso
        val diffEv = log2(needed / current)
        if (kotlin.math.abs(diffEv) < 0.1) return
        val before = resolveExposure(s, forPreview = true)
        val damped = current * 2.0.pow(diffEv * 0.6)
        metering = Metering((damped / 100).toLong().coerceAtLeast(1L), 100)
        if (resolveExposure(s, forPreview = true) != before) startPreview()
    }

    /**
     * EV que habría que sumar para exponer a la derecha: dejar el 0,1 % más
     * brillante a [marginEv] de la saturación. Si ya hay zonas saturadas,
     * propone bajar un paso. Nulo sin datos.
     */
    fun ettrDeltaEv(stats: RawStats?, marginEv: Double = 0.3): Double? {
        val st = stats ?: return null
        if (st.clippedFraction > 0.0005f) return -1.0
        val headroom = st.headroomEv ?: return null
        return headroom - marginEv
    }

    fun release() {
        close()
        thread.close()
    }

    fun setSettings(s: ShotSettings) {
        if (s.focusAuto && !settings.focusAuto) {
            focusPoint = 0.5f to 0.5f
            focusLocked = false
            focusChosen = false
        }
        settings = s
        startPreview()
    }

    private fun startPreview() {
        val dev = device ?: return
        val ses = session ?: return
        val surface = previewSurface ?: return
        try {
            val previewOnly = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                applySettings(this, settings, forPreview = true)
            }.build()
            val reader = rawReader
            if (reader == null) {
                ses.setRepeatingRequest(previewOnly, previewCallback, thread.handler)
                return
            }
            // Uno de cada diez frames lleva también el RAW para el análisis (3 por segundo).
            val withRaw = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                addTarget(reader.surface)
                applySettings(this, settings, forPreview = true)
            }.build()
            val burst = List(9) { previewOnly } + withRaw
            ses.setRepeatingBurst(burst, previewCallback, thread.handler)
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo iniciar el preview", e)
        }
    }

    /** Envía un disparador de autoenfoque sobre el preview. */
    private fun sendAfTrigger(trigger: Int) {
        val dev = device ?: return
        val ses = session ?: return
        val surface = previewSurface ?: return
        try {
            val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(surface)
            applySettings(builder, settings, forPreview = true)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, trigger)
            ses.capture(builder.build(), null, thread.handler)
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo enviar el disparador de enfoque", e)
        }
    }

    /** Verdadero si la cámara admite elegir la zona de enfoque. */
    fun supportsFocusPoint(): Boolean {
        val l = lens ?: return false
        return l.minFocusDiopters > 0f && (l.logicalChars.get(CC.CONTROL_MAX_REGIONS_AF) ?: 0) > 0
    }

    /** Zona del sensor que corresponde al punto del visor (u, v). */
    private fun regionFor(l: Lens, u: Float, v: Float): MeteringRectangle? {
        if (l.minFocusDiopters <= 0f || (l.logicalChars.get(CC.CONTROL_MAX_REGIONS_AF) ?: 0) <= 0) return null
        val active = l.logicalChars.get(CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
        // Del visor (vertical, frontal en espejo) a coordenadas del sensor.
        val x = if (l.isFront) 1f - u else u
        val (sx, sy) = when (l.sensorOrientation) {
            90 -> v to 1f - x
            180 -> 1f - x to 1f - v
            270 -> 1f - v to x
            else -> x to v
        }
        val side = (active.width() * FOCUS_REGION_FRACTION).toInt().coerceAtLeast(16)
        val cx = active.left + (sx.coerceIn(0f, 1f) * active.width()).toInt()
        val cy = active.top + (sy.coerceIn(0f, 1f) * active.height()).toInt()
        val left = (cx - side / 2).coerceIn(active.left, active.right - side)
        val top = (cy - side / 2).coerceIn(active.top, active.bottom - side)
        return MeteringRectangle(left, top, side, side, MeteringRectangle.METERING_WEIGHT_MAX - 1)
    }

    /**
     * Mueve el punto de enfoque a (u, v), en coordenadas 0-1 del visor tal como
     * se ve. Con [lock] enfoca una vez y lo deja fijo; si no, el enfoque
     * continuo sigue trabajando sobre ese punto. Con medición puntual,
     * la exposición también se mide ahí. Devuelve falso si no se puede.
     */
    fun setFocusPoint(u: Float, v: Float, lock: Boolean): Boolean {
        if (!settings.focusAuto || !supportsFocusPoint()) return false
        focusPoint = u to v
        focusLocked = lock
        focusChosen = true
        sendAfTrigger(CM.CONTROL_AF_TRIGGER_CANCEL)
        startPreview()
        if (lock) sendAfTrigger(CM.CONTROL_AF_TRIGGER_START)
        return true
    }

    /** Vuelve al centro, con enfoque continuo y medición de toda la imagen. */
    fun resetFocus() {
        focusPoint = 0.5f to 0.5f
        focusLocked = false
        focusChosen = false
        sendAfTrigger(CM.CONTROL_AF_TRIGGER_CANCEL)
        startPreview()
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
            if (exposure != null && iso != null) {
                val product = exposure.toDouble() * iso
                lastFrameProduct = product
                res.get(CaptureResult.SENSOR_TIMESTAMP)?.let { frameProducts[it] = product }
            }
            if (settings.exposureFullyAuto && !ownAeReady && exposure != null && iso != null) {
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
                        afState = result.get(CaptureResult.CONTROL_AF_STATE),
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
        var exposure: Double
        var iso: Double
        val isoMin = isoRange?.lower?.toDouble() ?: 100.0
        val isoMax = isoRange?.upper?.toDouble() ?: 3200.0
        val analog = (l?.maxAnalogIso ?: isoRange?.upper)?.toDouble() ?: 800.0
        // Techo del ISO automático elegido en Ajustes.
        val isoCap = when (s.autoIsoMax) {
            0 -> analog
            -1 -> isoMax
            else -> s.autoIsoMax.toDouble().coerceAtMost(isoMax)
        }.coerceAtLeast(isoMin)
        if (s.exposureFullyAuto) {
            // Programa: ISO mínimo hasta la velocidad mínima a pulso; después ISO
            // hasta el analógico; después velocidad hasta 1/15 s; después ISO
            // digital hasta el techo; por último, velocidades más lentas.
            val handheld = s.minShutterNs.toDouble()
            exposure = (product / isoMin).coerceAtMost(handheld)
            iso = product / exposure
            val firstCap = minOf(analog, isoCap)
            if (iso > firstCap) {
                exposure = (product / firstCap).coerceIn(handheld, maxOf(handheld, SLOWEST_AUTO_SHUTTER_NS.toDouble()))
                iso = product / exposure
            }
            if (iso > isoCap) {
                exposure = product / isoCap
                iso = isoCap
            }
        } else {
            exposure = if (s.shutterAuto) product / s.iso else s.exposureNs.toDouble()
            iso = s.iso.toDouble()
        }
        if (expRange != null) exposure = exposure.coerceIn(expRange.lower.toDouble(), expRange.upper.toDouble())
        if (s.isoAuto && !s.exposureFullyAuto) iso = (product / exposure).coerceAtMost(isoCap)
        if (isoRange != null) iso = iso.coerceIn(isoRange.lower.toDouble(), isoRange.upper.toDouble())
        if (forPreview && exposure > PREVIEW_MAX_EXPOSURE_NS) {
            iso *= exposure / PREVIEW_MAX_EXPOSURE_NS
            if (isoRange != null) iso = iso.coerceAtMost(isoRange.upper.toDouble())
            exposure = PREVIEW_MAX_EXPOSURE_NS.toDouble()
        }
        return exposure.toLong() to iso.roundToInt()
    }

    /**
     * Con algún parámetro automático, diferencia en EV entre lo que se
     * aplicará y lo medido (positiva: sobreexpuesta). Aparece cuando lo
     * automático choca con sus límites. Cero con todo manual.
     */
    fun exposureDeviationEv(s: ShotSettings = settings): Double {
        if (s.exposureFullyManual || (s.exposureFullyAuto && !ownAeReady)) return 0.0
        val stepEv = lens?.chars?.get(CC.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)
        val m = metering
        val target = m.exposureNs.toDouble() * m.iso * 2.0.pow(s.evSteps * stepEv)
        val (exposure, iso) = resolveExposure(s)
        return log2(exposure.toDouble() * iso / target)
    }

    /** Duración prevista de la exposición del próximo disparo. */
    fun expectedExposureNs(): Long =
        if (settings.exposureFullyAuto && !ownAeReady) metering.exposureNs else resolveExposure().first

    private fun applySettings(b: CaptureRequest.Builder, s: ShotSettings, forPreview: Boolean) {
        val l = lens ?: return
        val (fu, fv) = focusPoint
        val region = if (s.focusAuto) regionFor(l, fu, fv) else null
        b.set(CaptureRequest.CONTROL_MODE, CM.CONTROL_MODE_AUTO)
        b.set(CaptureRequest.CONTROL_AWB_MODE, CM.CONTROL_AWB_MODE_AUTO)
        // El visor debe enseñar el mismo encuadre que el RAW: sin la corrección
        // de distorsión ni la estabilización electrónica, que recortan la imagen
        // procesada y no el RAW.
        if (CM.DISTORTION_CORRECTION_MODE_OFF in (l.chars.get(CC.DISTORTION_CORRECTION_AVAILABLE_MODES) ?: IntArray(0))) {
            b.set(CaptureRequest.DISTORTION_CORRECTION_MODE, CM.DISTORTION_CORRECTION_MODE_OFF)
        }
        b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CM.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        if (s.exposureFullyAuto && !ownAeReady) {
            // Solo hasta el primer análisis del RAW: el AE del Pixel da el punto de partida.
            b.set(CaptureRequest.CONTROL_AE_MODE, CM.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, s.evSteps)
        } else {
            val (exposure, iso) = resolveExposure(s, forPreview)
            b.set(CaptureRequest.CONTROL_AE_MODE, CM.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(exposure, if (forPreview) PREVIEW_FRAME_NS else 0L))
            // Sin ganancia extra en la imagen procesada: el visor enseña lo que lleva el RAW.
            if (l.chars.get(CC.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE) != null) {
                b.set(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST, 100)
            }
        }
        when {
            !s.focusAuto -> {
                b.set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusDiopters.coerceIn(0f, l.minFocusDiopters))
            }
            focusLocked && region != null -> {
                b.set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_AUTO)
                b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
            }
            else -> {
                val mode = when {
                    CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE in l.afModes -> CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                    CM.CONTROL_AF_MODE_AUTO in l.afModes -> CM.CONTROL_AF_MODE_AUTO
                    else -> CM.CONTROL_AF_MODE_OFF
                }
                b.set(CaptureRequest.CONTROL_AF_MODE, mode)
                // El enfoque continuo trabaja sobre el punto: así se sabe dónde enfoca.
                if (region != null) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
            }
        }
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

    /** Dispara y guarda el DNG. Devuelve el nombre del fichero. */
    suspend fun capture(deviceDegrees: Int, onExposureStarted: () -> Unit = {}): String {
        val l = lens ?: throw IllegalStateException("cámara cerrada")
        val dev = device ?: throw IllegalStateException("cámara cerrada")
        val ses = session ?: throw IllegalStateException("cámara cerrada")
        val reader = rawReader ?: throw IllegalStateException("cámara cerrada")

        val imageDeferred = CompletableDeferred<Image>()
        stillTimestamp = -1L
        pendingRaw.set(imageDeferred)
        val resultDeferred = CompletableDeferred<TotalCaptureResult>()

        val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        builder.addTarget(reader.surface)
        applySettings(builder, settings, forPreview = false)
        if (l.hasLensShadingMap) {
            builder.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CM.STATISTICS_LENS_SHADING_MAP_MODE_ON)
        }

        val timeoutMs = expectedExposureNs() / 1_000_000 + 15_000
        ses.capture(builder.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) {
                stillTimestamp = timestamp
                val candidate = stillCandidate
                stillCandidate = null
                if (candidate != null) {
                    if (candidate.timestamp == timestamp && pendingRaw.compareAndSet(imageDeferred, null)) {
                        imageDeferred.complete(candidate)
                    } else {
                        candidate.close()
                    }
                }
                onExposureStarted()
            }

            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                resultDeferred.complete(result)
            }

            override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                resultDeferred.completeExceptionally(IllegalStateException("captura fallida (${failure.reason})"))
            }
        }, thread.handler)

        var image: Image? = null
        try {
            val result = withTimeout(timeoutMs) { resultDeferred.await() }
            val received = withTimeout(timeoutMs) { imageDeferred.await() }
            image = received
            val forDng = resultFor(result)
            val rotation = captureRotation(l, deviceDegrees)
            val name = "RAWcam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date()) + ".dng"
            withContext(Dispatchers.IO) {
                DngCreator(l.chars, forDng).use { dng ->
                    dng.setOrientation(exifOrientation(rotation))
                    dng.setDescription("RAWcam ${l.label}")
                    saveImage(context, name, "image/x-adobe-dng") { out -> dng.writeImage(out, received) }
                }
            }
            return name
        } finally {
            pendingRaw.compareAndSet(imageDeferred, null)
            image?.close()
            thread.handler.post {
                stillCandidate?.close()
                stillCandidate = null
                stillTimestamp = -1L
            }
        }
    }
}
