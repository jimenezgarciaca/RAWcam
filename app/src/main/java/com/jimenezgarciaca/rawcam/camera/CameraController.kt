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
import com.jimenezgarciaca.rawcam.diag.saveDngIn
import kotlinx.coroutines.CompletableDeferred
import android.location.Location
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

/**
 * Imágenes RAW que el lector puede tener a la vez: un horquillado de 7 se
 * retiene entero mientras se escriben los DNG, más el análisis y margen.
 */
private const val MAX_RAW_IMAGES = 11

/** Tomas que se lanzan de una vez: las que caben en el lector dejando sitio al análisis. */
private const val CAPTURE_CHUNK = 8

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

    @Volatile
    var metering = Metering(16_666_666L, 100)
        private set

    /** Se llama en el hilo de cámara, como mucho unas 6 veces por segundo. */
    var onReadout: ((Readout) -> Unit)? = null
    private var lastReadoutMs = 0L

    /** Disparo en curso (una toma o un horquillado); nulo si no hay. */
    @Volatile
    private var still: StillJob? = null

    /** Analizador de los RAW del preview; nulo con la cámara cerrada. */
    @Volatile
    private var analyzer: RawAnalyzer? = null

    /** Se llama en el hilo de cámara con cada análisis (3 veces por segundo). */
    var onStats: ((RawStats) -> Unit)? = null

    /**
     * Exposímetro con exposición e ISO manuales: EV de diferencia entre la
     * foto y lo que pide la medición (positivo: más clara). Nulo si no aplica.
     */
    var onMeter: ((Double?) -> Unit)? = null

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

    /** Ampliación del visor con recorte en el sensor (1 = sin ampliar) y su centro en el sensor. */
    @Volatile
    private var magnify = 1

    @Volatile
    private var magnifyCenter: Pair<Float, Float> = 0.5f to 0.5f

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
        this.ownAeReady = false
        this.magnify = 1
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
            val reader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, MAX_RAW_IMAGES)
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
            still?.let { job ->
                for (c in job.candidates) c.close()
                job.candidates.clear()
                for (d in job.images) d.cancel()
            }
            frameProducts.clear()
            lastFrameProduct = null
            reader?.close()
        }
        previewSurface?.release()
        previewSurface = null
    }

    /** Hilo de cámara: reparte cada RAW entre el disparo en curso y el análisis. */
    private fun onRawImage(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (e: IllegalStateException) { null } ?: return
        val job = still
        if (job != null) {
            val i = job.timestamps.indexOf(image.timestamp)
            if (i >= 0) {
                if (!job.images[i].complete(image)) image.close()
                return
            }
            if (!job.allStarted()) {
                // Aún no se sabe qué frames son los del disparo: se guarda por si lo es.
                job.candidates += image
                // El lector tiene un número limitado de imágenes: no se retienen más de tres.
                while (job.candidates.size > 3) job.candidates.removeAt(0).close()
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
     * Exposición × ISO "neutra" (sin compensación) que pide la medición, a
     * partir del fotograma analizado, que se hizo con [product].
     */
    private fun neededProduct(l: Lens, stats: RawStats, s: ShotSettings, product: Double, comp: Double): Double {
        val headroom = stats.headroomEv
        return when {
            s.meteringMode == MeteringMode.HIGHLIGHTS && stats.clippedFraction > 0.0005f -> product / 2.0 / comp
            s.meteringMode == MeteringMode.HIGHLIGHTS && headroom != null ->
                product * 2.0.pow(headroom - HIGHLIGHT_MARGIN_EV) / comp
            else -> {
                val mean = meteringMean(l, stats, s.meteringMode).coerceAtLeast(0.002f)
                product / comp * TARGET_MEAN / mean
            }
        }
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
        if (s.exposureFullyManual) {
            // En manual no se cambia nada: solo se informa de la desviación.
            val product = frameProducts[stats.timestamp] ?: lastFrameProduct ?: return
            val needed = neededProduct(l, stats, s, product, comp = 1.0)
            onMeter?.invoke(log2(s.exposureNs.toDouble() * s.iso / needed))
            return
        }
        onMeter?.invoke(null)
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
        val needed = neededProduct(l, stats, s, product, comp)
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
        }
        settings = s
        startPreview()
    }

    private fun startPreview() {
        val dev = device ?: return
        val ses = session ?: return
        val surface = previewSurface ?: return
        try {
            val previewOnly = previewBuilder(dev).apply {
                addTarget(surface)
                applySettings(this, settings, forPreview = true)
                applyMagnify(this)
            }.build()
            val reader = rawReader
            if (reader == null) {
                ses.setRepeatingRequest(previewOnly, previewCallback, thread.handler)
                return
            }
            // Uno de cada diez frames lleva también el RAW para el análisis (3 por segundo).
            val withRaw = previewBuilder(dev).apply {
                addTarget(surface)
                addTarget(reader.surface)
                applySettings(this, settings, forPreview = true)
                applyMagnify(this)
            }.build()
            val burst = List(9) { previewOnly } + withRaw
            ses.setRepeatingBurst(burst, previewCallback, thread.handler)
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo iniciar el preview", e)
        }
    }

    /** Con la lupa en una cámara física, la petición tiene que poder llevar claves de esa cámara. */
    private fun previewBuilder(dev: CameraDevice): CaptureRequest.Builder {
        val physical = lens?.physicalId
        return if (magnify > 1 && physical != null && cropKeyPerPhysical()) {
            dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW, setOf(physical))
        } else {
            dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        }
    }

    private fun cropKeyPerPhysical(): Boolean =
        lens?.logicalChars?.availablePhysicalCameraRequestKeys?.contains(CaptureRequest.SCALER_CROP_REGION) == true

    /** ¿Se puede ampliar el visor recortando en el sensor? Si no, la lupa amplía la imagen del visor. */
    fun supportsSensorMagnify(): Boolean {
        val l = lens ?: return false
        return l.physicalId == null || cropKeyPerPhysical()
    }

    /** Recorte del sensor para la lupa: 4:3, centrado en el punto y dentro del área activa. */
    private fun applyMagnify(b: CaptureRequest.Builder) {
        val l = lens ?: return
        if (magnify <= 1 || !supportsSensorMagnify()) return
        val active = l.chars.get(CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val maxZoom = l.chars.get(CC.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val z = magnify.toFloat().coerceAtMost(maxZoom).coerceAtLeast(1f)
        val w = (active.width() / z).toInt()
        val h = (active.height() / z).toInt()
        val (sx, sy) = magnifyCenter
        val left = (active.left + sx * active.width() - w / 2f).toInt().coerceIn(active.left, active.right - w)
        val top = (active.top + sy * active.height() - h / 2f).toInt().coerceIn(active.top, active.bottom - h)
        // Coordenadas de la cámara física: su área activa, la misma con la que se calcula el recorte.
        val rect = android.graphics.Rect(left - active.left, top - active.top, left - active.left + w, top - active.top + h)
        val physical = l.physicalId
        if (physical != null) {
            b.setPhysicalCameraKey(CaptureRequest.SCALER_CROP_REGION, rect, physical)
        } else {
            b.set(CaptureRequest.SCALER_CROP_REGION, rect)
        }
    }

    /**
     * Lupa: amplía el visor [zoom] veces alrededor de (nu, nv), en coordenadas
     * naturales del visor. Solo afecta al visor, nunca a la foto. Devuelve
     * verdadero si se hace con recorte en el sensor (con detalle real).
     */
    fun setMagnify(zoom: Int, nu: Float, nv: Float): Boolean {
        val l = lens ?: return false
        magnify = zoom.coerceAtLeast(1)
        val x = if (l.isFront) 1f - nu else nu
        magnifyCenter = when (l.sensorOrientation) {
            90 -> nv to 1f - x
            180 -> 1f - x to 1f - nv
            270 -> 1f - nv to x
            else -> x to nv
        }
        startPreview()
        return supportsSensorMagnify()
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
        sendAfTrigger(CM.CONTROL_AF_TRIGGER_CANCEL)
        startPreview()
        if (lock) sendAfTrigger(CM.CONTROL_AF_TRIGGER_START)
        return true
    }

    /** Vuelve al centro, con enfoque continuo y medición de toda la imagen. */
    fun resetFocus() {
        focusPoint = 0.5f to 0.5f
        focusLocked = false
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

    /**
     * Dispara una serie y guarda los DNG: una toma, un horquillado, una
     * ráfaga de tomas iguales o un dark frame. Las series largas se lanzan en
     * bloques que caben en el lector RAW.
     */
    suspend fun capture(
        deviceDegrees: Int,
        series: Series,
        meta: PhotoMeta,
        location: Location?,
        onShotStarted: (index: Int, total: Int, exposureNs: Long) -> Unit = { _, _, _ -> },
        onSaved: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): CaptureOutcome {
        val l = lens ?: throw IllegalStateException("cámara cerrada")
        if (still != null) throw IllegalStateException("ya hay un disparo en curso")

        val shots = shotsFor(series)
        val now = Date()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(now)
        val millis = SimpleDateFormat("SSS", Locale.ROOT).format(now)
        val folder = when (series.kind) {
            SeriesKind.BRACKET -> "Serie_$stamp"
            SeriesKind.STACK -> "Rafaga_$stamp"
            SeriesKind.DARK -> series.folder
            SeriesKind.SINGLE -> null
        }
        val baseName = when (series.kind) {
            SeriesKind.SINGLE -> "RAWcam_${stamp}_$millis"
            SeriesKind.DARK -> series.baseName ?: "RAWcam_${stamp}_$millis"
            else -> "RAWcam_$stamp"
        }
        val names = mutableListOf<String>()
        val uris = mutableListOf<android.net.Uri>()
        var base: Shot? = null
        val rotation = captureRotation(l, deviceDegrees)

        for (start in shots.indices step CAPTURE_CHUNK) {
            val chunk = shots.subList(start, minOf(shots.size, start + CAPTURE_CHUNK))
            captureChunk(l, chunk, start, shots.size, onShotStarted) { local, image, result ->
                val i = start + local
                val shot = shots[i]
                if (i == 0) {
                    base = Shot(
                        result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: shot.exposureNs,
                        result.get(CaptureResult.SENSOR_SENSITIVITY) ?: shot.iso,
                        0.0,
                    )
                }
                val name = when (series.kind) {
                    SeriesKind.SINGLE -> "$baseName.dng"
                    SeriesKind.BRACKET -> "${baseName}_${i + 1}_${evTag(shot.evOffset)}.dng"
                    SeriesKind.STACK -> "${baseName}_${i + 1}.dng"
                    SeriesKind.DARK -> "${baseName}_dark.dng"
                }
                val tags = buildList {
                    addAll(meta.tags)
                    when (series.kind) {
                        SeriesKind.BRACKET -> {
                            add("RAWcam|horquillado|$stamp")
                            add("RAWcam|horquillado|EV ${evTag(shot.evOffset)}")
                        }
                        SeriesKind.STACK -> add("RAWcam|ráfaga|$stamp")
                        SeriesKind.DARK -> add("RAWcam|dark frame|$baseName")
                        SeriesKind.SINGLE -> Unit
                    }
                }
                val diopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
                val manual = settings.exposureFullyManual
                val shotXmp = ShotXmp(
                    evCompensation = if (manual) null else settings.evSteps * evStep(l),
                    metering = if (manual) null else settings.meteringMode.label,
                    focusMeters = diopters?.let { if (it <= 0f) Double.POSITIVE_INFINITY else 1.0 / it },
                )
                val xmp = buildXmp(meta.copy(tags = tags, shot = shotXmp))
                val forDng = resultFor(result)
                withContext(Dispatchers.IO) {
                    DngCreator(l.chars, forDng).use { dng ->
                        dng.setOrientation(exifOrientation(rotation))
                        dng.setDescription("RAWcam ${l.focalMm?.let { "$it mm" } ?: l.label}")
                        if (location != null) dng.setLocation(location)
                        val saved = saveDngIn(context, folder, name, patch = { fd -> appendXmpToTiff(fd, xmp) }) { out ->
                            dng.writeImage(out, image)
                        }
                        uris += saved.uri
                    }
                }
                names += name
                onSaved(i + 1, shots.size)
            }
        }
        return CaptureOutcome(names, uris, folder, baseName, base)
    }

    /** Paso de la compensación de exposición, en EV. */
    private fun evStep(l: Lens): Double =
        l.chars.get(CC.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)

    /** Tomas de la serie, con exposición fija salvo en la toma suelta. */
    private fun shotsFor(series: Series): List<Shot> = when (series.kind) {
        SeriesKind.SINGLE -> listOf(Shot(null, null, 0.0))
        SeriesKind.BRACKET -> bracketShots(series.count, series.stepEv)
        SeriesKind.STACK -> {
            // Todas iguales: se fija la exposición actual para toda la ráfaga.
            val (e, iso) = currentExposure()
            List(series.count.coerceAtLeast(1)) { Shot(e, iso, 0.0) }
        }
        SeriesKind.DARK -> listOf(series.fixed ?: throw IllegalStateException("dark frame sin exposición"))
    }

    /** Exposición que se aplicaría ahora a una foto (la del AE del Pixel antes de la medición propia). */
    private fun currentExposure(): Pair<Long, Int> =
        if (settings.exposureFullyAuto && !ownAeReady) metering.exposureNs to metering.iso else resolveExposure()

    /**
     * Lanza un bloque de tomas y, según llegan, las pasa a [handle] en orden.
     * El bloque no puede superar lo que el lector RAW retiene a la vez.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun captureChunk(
        l: Lens,
        shots: List<Shot>,
        firstIndex: Int,
        total: Int,
        onShotStarted: (index: Int, total: Int, exposureNs: Long) -> Unit,
        handle: suspend (local: Int, image: Image, result: TotalCaptureResult) -> Unit,
    ) {
        val dev = device ?: throw IllegalStateException("cámara cerrada")
        val ses = session ?: throw IllegalStateException("cámara cerrada")
        val reader = rawReader ?: throw IllegalStateException("cámara cerrada")
        val job = StillJob(shots.size)
        still = job

        val requests = shots.mapIndexed { i, shot ->
            dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                applySettings(this, settings, forPreview = false)
                if (shot.exposureNs != null && shot.iso != null) {
                    set(CaptureRequest.CONTROL_AE_MODE, CM.CONTROL_AE_MODE_OFF)
                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, shot.exposureNs)
                    set(CaptureRequest.SENSOR_SENSITIVITY, shot.iso)
                    set(CaptureRequest.SENSOR_FRAME_DURATION, shot.exposureNs)
                    if (l.chars.get(CC.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE) != null) {
                        set(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST, 100)
                    }
                }
                if (l.hasLensShadingMap) {
                    set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CM.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                }
                setTag(i)
            }.build()
        }

        val callback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) {
                val i = r.tag as? Int ?: return
                job.timestamps[i] = timestamp
                // ¿Había llegado ya su RAW?
                val iter = job.candidates.iterator()
                while (iter.hasNext()) {
                    val c = iter.next()
                    if (c.timestamp == timestamp) {
                        iter.remove()
                        if (!job.images[i].complete(c)) c.close()
                    }
                }
                if (job.allStarted()) {
                    for (c in job.candidates) c.close()
                    job.candidates.clear()
                }
                val exposure = r.get(CaptureRequest.SENSOR_EXPOSURE_TIME) ?: expectedExposureNs()
                onShotStarted(firstIndex + i, total, exposure)
            }

            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                val i = r.tag as? Int ?: return
                job.results[i].complete(result)
            }

            override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                val i = r.tag as? Int ?: return
                job.results[i].completeExceptionally(IllegalStateException("captura fallida (${failure.reason})"))
            }
        }

        val totalExposureMs = shots.sumOf { (it.exposureNs ?: expectedExposureNs()) / 1_000_000 }
        val timeoutMs = totalExposureMs + 15_000L * shots.size
        try {
            if (requests.size == 1) {
                ses.capture(requests[0], callback, thread.handler)
            } else {
                ses.captureBurst(requests, callback, thread.handler)
            }
            withTimeout(timeoutMs) {
                for (i in shots.indices) {
                    val result = job.results[i].await()
                    val image = job.images[i].await()
                    try {
                        handle(i, image, result)
                    } finally {
                        job.consumed.add(image)
                        image.close()
                    }
                }
            }
        } finally {
            thread.handler.post {
                // Lo que quede sin usar (por error o tiempo agotado) se libera.
                for (d in job.images) {
                    if (d.isCompleted && !d.isCancelled) {
                        runCatching { d.getCompleted() }.getOrNull()?.let { img ->
                            if (job.consumed.add(img)) runCatching { img.close() }
                        }
                    } else {
                        d.cancel()
                    }
                }
                for (c in job.candidates) c.close()
                job.candidates.clear()
                if (still === job) still = null
            }
        }
    }

    /**
     * Tomas del horquillado: la exposición base y, alrededor, los pasos
     * pedidos (0, −1, +1, −2, +2…). Se varía la velocidad; si llega a su
     * límite, el resto se pasa al ISO.
     */
    private fun bracketShots(count: Int, stepEv: Double): List<Shot> {
        val l = lens
        val (e0, i0) = currentExposure()
        val expRange = l?.exposureRange
        val isoRange = l?.isoRange
        val half = count / 2
        val offsets = listOf(0) + (1..half).flatMap { listOf(-it, it) }
        return offsets.map { k ->
            val ev = k * stepEv
            val product = e0.toDouble() * i0 * 2.0.pow(ev)
            var exposure = e0 * 2.0.pow(ev)
            if (expRange != null) exposure = exposure.coerceIn(expRange.lower.toDouble(), expRange.upper.toDouble())
            var iso = product / exposure
            if (isoRange != null) iso = iso.coerceIn(isoRange.lower.toDouble(), isoRange.upper.toDouble())
            Shot(exposure.toLong(), iso.roundToInt(), ev)
        }
    }
}

/** Qué se dispara. */
enum class SeriesKind { SINGLE, BRACKET, STACK, DARK }

/**
 * Una serie: una toma, horquillado ([count] tomas con paso [stepEv]),
 * ráfaga de [count] tomas iguales o dark frame con la exposición [fixed],
 * guardado en [folder] junto a la foto [baseName].
 */
data class Series(
    val kind: SeriesKind,
    val count: Int = 1,
    val stepEv: Double = 0.0,
    val fixed: Shot? = null,
    val folder: String? = null,
    val baseName: String? = null,
)

/** Una toma: exposición e ISO fijos, o nulos para usar los del ajuste actual. */
data class Shot(val exposureNs: Long?, val iso: Int?, val evOffset: Double)

/**
 * Ficheros guardados; en una serie, su carpeta. [baseName] y [base] (la
 * exposición aplicada en la primera toma) sirven para el dark frame.
 */
data class CaptureOutcome(
    val files: List<String>,
    val uris: List<android.net.Uri>,
    val folder: String?,
    val baseName: String,
    val base: Shot?,
)

/** "0EV", "-1EV", "+0,7EV": para nombres de fichero y etiquetas. */
fun evTag(ev: Double): String {
    if (kotlin.math.abs(ev) < 0.05) return "0EV"
    val text = String.format(Locale.ROOT, "%.1f", ev).removeSuffix(".0").replace('.', ',')
    return (if (ev > 0) "+" else "") + text + "EV"
}

/** Disparo en curso. Los campos mutables solo se tocan en el hilo de cámara. */
private class StillJob(n: Int) {
    val images = List(n) { CompletableDeferred<Image>() }
    val results = List(n) { CompletableDeferred<TotalCaptureResult>() }
    val timestamps = LongArray(n) { -1L }

    /** RAW llegados antes de saber a qué toma corresponden. */
    val candidates = ArrayList<Image>()

    /** Imágenes ya liberadas por el disparo (para no cerrarlas dos veces). */
    val consumed: MutableSet<Image> =
        java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Image, Boolean>()))

    fun allStarted(): Boolean = timestamps.none { it == -1L }
}
