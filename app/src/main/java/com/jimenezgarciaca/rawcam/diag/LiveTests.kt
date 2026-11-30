package com.jimenezgarciaca.rawcam.diag

import android.content.Context
import android.graphics.ImageFormat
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
import android.media.Image
import android.media.ImageReader
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Pruebas que necesitan abrir la cámara. Cada prueba captura sus propios
 * errores y los deja en el informe, para que un fallo no corte las demás.
 */
class LiveTests(
    private val context: Context,
    private val manager: CameraManager,
    private val target: CameraTarget,
    private val progress: (String) -> Unit,
) {
    private val chars = manager.getCameraCharacteristics(target.characteristicsId)
    private val map = chars.get(CC.SCALER_STREAM_CONFIGURATION_MAP)
    private val caps = chars.get(CC.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
    private val manualSensor = CM.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
    private val rawSize: Size? = largestSize(map, ImageFormat.RAW_SENSOR)
    private val yuvSize: Size? = closestSize(map, ImageFormat.YUV_420_888, Size(640, 480))
    private val privSize: Size? = closestSize(map, ImageFormat.PRIVATE, Size(1920, 1080))
    private val jpegSize: Size? = largestSize(map, ImageFormat.JPEG)
    private val isoRange = chars.get(CC.SENSOR_INFO_SENSITIVITY_RANGE)
    private val exposureRange = chars.get(CC.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    private val baseIso: Int = isoRange?.clamp(100) ?: 100

    private fun output(surface: Surface): OutputConfiguration =
        OutputConfiguration(surface).also { o -> target.physicalId?.let { o.setPhysicalCameraId(it) } }

    private fun rawMinFrame(): Long =
        rawSize?.let { map?.getOutputMinFrameDuration(ImageFormat.RAW_SENSOR, it) } ?: 0L

    /** Ejecuta todas las pruebas de rendimiento y capacidades. */
    suspend fun runAll(): List<Section> {
        val sections = mutableListOf<Section>()
        CameraThread().use { thread ->
            progress("Abriendo ${target.label}…")
            val device = manager.open(target.logicalId, thread.handler)
            try {
                sections += guarded("Combinaciones de streams") { combinationsTest(device, thread) }
                sections += guarded("Frecuencia del preview") { streamingSection(device, thread) }
                if (rawSize == null) {
                    sections += Section("Pruebas RAW", listOf("La cámara no ofrece RAW_SENSOR"))
                } else if (!manualSensor) {
                    sections += Section("Pruebas RAW manuales", listOf("Sin capacidad MANUAL_SENSOR: no se pueden fijar exposición e ISO"))
                } else {
                    sections += guarded("Ráfaga RAW") { burstSection(device, thread) }
                    sections += guarded("Control por frame (horquillado)") { bracketSection(device, thread) }
                    sections += guarded("Exposición máxima") { maxExposureSection(device, thread) }
                }
            } finally {
                device.close()
            }
        }
        return sections
    }

    /** Captura DNG de prueba con y sin mapa de sombreado de lente. */
    suspend fun captureDngSamples(): Section = guarded("DNG de prueba") {
        val raw = rawSize ?: return@guarded Section("DNG de prueba", listOf("La cámara no ofrece RAW_SENSOR"))
        CameraThread().use { thread ->
            progress("Abriendo ${target.label}…")
            val device = manager.open(target.logicalId, thread.handler)
            try {
                dngSamples(device, thread, raw)
            } finally {
                device.close()
            }
        }
    }

    private suspend fun guarded(title: String, block: suspend () -> Section): Section =
        try {
            block()
        } catch (e: TimeoutCancellationException) {
            Section(title, listOf("Tiempo de espera agotado"))
        } catch (e: Exception) {
            Section(title, listOf("Error: ${e.javaClass.simpleName}: ${e.message}"))
        }

    // Combinaciones -------------------------------------------------------

    private fun combinationsTest(device: CameraDevice, thread: CameraThread): Section {
        progress("Consultando combinaciones de streams…")
        val lines = mutableListOf<String>()
        val readers = mutableListOf<ImageReader>()
        fun reader(size: Size?, format: Int): ImageReader? = size?.let {
            ImageReader.newInstance(it.width, it.height, format, 2).also { r -> readers += r }
        }
        try {
            val priv = reader(privSize, ImageFormat.PRIVATE)
            val yuv = reader(yuvSize, ImageFormat.YUV_420_888)
            val raw = reader(rawSize, ImageFormat.RAW_SENSOR)
            val jpeg = reader(jpegSize, ImageFormat.JPEG)
            val combos = listOf(
                "Preview ${privSize.str()} + YUV ${yuvSize.str()}" to listOf(priv, yuv),
                "Preview + RAW ${rawSize.str()}" to listOf(priv, raw),
                "Preview + YUV + RAW" to listOf(priv, yuv, raw),
                "Preview + YUV + RAW + JPEG ${jpegSize.str()}" to listOf(priv, yuv, raw, jpeg),
                "Preview + RAW + JPEG" to listOf(priv, raw, jpeg),
            )
            for ((name, list) in combos) {
                if (list.any { it == null }) {
                    lines += "$name: falta algún formato"
                    continue
                }
                val supported = device.querySupported(list.map { output(it!!.surface) }, thread.executor)
                lines += "$name: " + when (supported) {
                    true -> "admitida"
                    false -> "no admitida"
                    null -> "el dispositivo no permite consultarlo"
                }
            }
        } finally {
            readers.forEach { it.close() }
        }
        return Section("Combinaciones de streams", lines)
    }

    // Preview -------------------------------------------------------------

    private suspend fun streamingSection(device: CameraDevice, thread: CameraThread): Section {
        val lines = mutableListOf<String>()
        progress("Midiendo preview sin RAW…")
        lines += "Sin RAW: " + streamingTest(device, thread, withRaw = false)
        if (rawSize != null) {
            progress("Midiendo preview con RAW…")
            lines += "Con RAW ${rawSize.str()}: " + streamingTest(device, thread, withRaw = true)
        }
        return Section("Frecuencia del preview (3 s, petición repetida)", lines)
    }

    private suspend fun streamingTest(device: CameraDevice, thread: CameraThread, withRaw: Boolean): String {
        val specs = buildList {
            privSize?.let { add(Triple("preview", it, ImageFormat.PRIVATE)) }
            yuvSize?.let { add(Triple("YUV", it, ImageFormat.YUV_420_888)) }
            if (withRaw) rawSize?.let { add(Triple("RAW", it, ImageFormat.RAW_SENSOR)) }
        }
        val readers = specs.map { (_, size, format) -> ImageReader.newInstance(size.width, size.height, format, 4) }
        val counters = specs.map { AtomicInteger(0) }
        val measuring = AtomicBoolean(false)
        readers.forEachIndexed { i, reader ->
            reader.setOnImageAvailableListener({ r ->
                while (true) {
                    val img = try { r.acquireNextImage() } catch (e: IllegalStateException) { null } ?: break
                    if (measuring.get()) counters[i].incrementAndGet()
                    img.close()
                }
            }, thread.handler)
        }
        val frameDurationSum = AtomicLong(0)
        val frameDurationCount = AtomicInteger(0)
        val session = device.createSession(readers.map { output(it.surface) }, thread.executor)
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                readers.forEach { addTarget(it.surface) }
            }.build()
            val callback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                    if (!measuring.get()) return
                    result.get(CaptureResult.SENSOR_FRAME_DURATION)?.let {
                        frameDurationSum.addAndGet(it)
                        frameDurationCount.incrementAndGet()
                    }
                }
            }
            session.setRepeatingRequest(request, callback, thread.handler)
            delay(1000)
            measuring.set(true)
            val t0 = SystemClock.elapsedRealtimeNanos()
            delay(3000)
            measuring.set(false)
            val seconds = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9
            session.stopRepeating()
            val parts = specs.mapIndexed { i, (name, _, _) ->
                String.format(Locale.ROOT, "%s %.1f fps", name, counters[i].get() / seconds)
            }
            val avgFrame = if (frameDurationCount.get() > 0) {
                " (duración media de frame informada ${formatMs(frameDurationSum.get() / frameDurationCount.get())})"
            } else ""
            return parts.joinToString(", ") + avgFrame
        } finally {
            session.close()
            delay(300)
            readers.forEach { it.close() }
        }
    }

    // Ráfagas RAW -----------------------------------------------------------

    private class BurstOutcome(
        val submitNs: Long,
        val imageArrivalNs: List<Long>,
        val results: List<TotalCaptureResult>,
        val failures: Int,
        val timedOut: Boolean,
    )

    /** Lanza una ráfaga RAW manual: cada elemento es (exposición en ns, ISO). */
    private suspend fun rawBurst(
        device: CameraDevice,
        thread: CameraThread,
        settings: List<Pair<Long, Int>>,
        timeoutMs: Long,
    ): BurstOutcome {
        val raw = rawSize!!
        val n = settings.size
        val reader = ImageReader.newInstance(raw.width, raw.height, ImageFormat.RAW_SENSOR, 4)
        val arrivals = Collections.synchronizedList(mutableListOf<Long>())
        val results = Collections.synchronizedList(mutableListOf<TotalCaptureResult>())
        val failures = AtomicInteger(0)
        val done = CompletableDeferred<Unit>()
        fun checkDone() {
            if (arrivals.size >= n && results.size + failures.get() >= n) done.complete(Unit)
        }
        reader.setOnImageAvailableListener({ r ->
            while (true) {
                val img = try { r.acquireNextImage() } catch (e: IllegalStateException) { null } ?: break
                arrivals += SystemClock.elapsedRealtimeNanos()
                img.close()
            }
            checkDone()
        }, thread.handler)
        val session = device.createSession(listOf(output(reader.surface)), thread.executor)
        try {
            val minFrame = rawMinFrame()
            val requests = settings.map { (exposure, iso) ->
                device.createCaptureRequest(CameraDevice.TEMPLATE_MANUAL).apply {
                    addTarget(reader.surface)
                    set(CaptureRequest.CONTROL_MODE, CM.CONTROL_MODE_OFF)
                    set(CaptureRequest.CONTROL_AE_MODE, CM.CONTROL_AE_MODE_OFF)
                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
                    set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                    set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(exposure, minFrame))
                }.build()
            }
            val callback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                    results += result
                    checkDone()
                }

                override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                    failures.incrementAndGet()
                    checkDone()
                }
            }
            val submit = SystemClock.elapsedRealtimeNanos()
            session.captureBurst(requests, callback, thread.handler)
            val timedOut = try {
                withTimeout(timeoutMs) { done.await() }
                false
            } catch (e: TimeoutCancellationException) {
                true
            }
            return BurstOutcome(
                submit,
                synchronized(arrivals) { arrivals.toList() },
                synchronized(results) { results.toList() },
                failures.get(),
                timedOut,
            )
        } finally {
            session.close()
            delay(300)
            reader.close()
        }
    }

    private suspend fun burstSection(device: CameraDevice, thread: CameraThread): Section {
        val n = 15
        val exposure = 10_000_000L // 1/100 s
        progress("Ráfaga de $n RAW a 1/100 s…")
        val out = rawBurst(device, thread, List(n) { exposure to baseIso }, timeoutMs = 30_000)
        val lines = mutableListOf<String>()
        lines += "Petición: $n RAW ${rawSize.str()} a ${formatExposure(exposure)}, ISO $baseIso"
        lines += "Recibidas: ${out.imageArrivalNs.size} imágenes, ${out.results.size} resultados, ${out.failures} fallos" +
            if (out.timedOut) " (tiempo agotado)" else ""
        if (out.imageArrivalNs.isNotEmpty()) {
            val first = out.imageArrivalNs.first()
            val last = out.imageArrivalNs.last()
            lines += "Latencia hasta la primera imagen: ${formatMs(first - out.submitNs)}"
            lines += "Tiempo total: ${formatMs(last - out.submitNs)}"
            if (out.imageArrivalNs.size > 1) {
                val rate = (out.imageArrivalNs.size - 1) / ((last - first) / 1e9)
                lines += String.format(Locale.ROOT, "Ritmo sostenido: %.2f RAW/s", rate)
                val gaps = out.imageArrivalNs.zipWithNext { a, b -> String.format(Locale.ROOT, "%.0f", (b - a) / 1e6) }
                lines += "Intervalos entre imágenes (ms): ${gaps.joinToString(", ")}"
            }
        }
        lines += "Nota: mide la entrega de imágenes, no la escritura del DNG; la escritura se mide en la prueba de DNG."
        return Section("Ráfaga RAW", lines)
    }

    private suspend fun bracketSection(device: CameraDevice, thread: CameraThread): Section {
        val exposures = listOf(2_500_000L, 10_000_000L, 40_000_000L) // -2, 0, +2 EV sobre 1/100 s
        progress("Horquillado RAW de 3 disparos…")
        val out = rawBurst(device, thread, exposures.map { it to baseIso }, timeoutMs = 15_000)
        val lines = mutableListOf<String>()
        val sorted = out.results.sortedBy { it.frameNumber }
        sorted.forEachIndexed { i, result ->
            val asked = exposures.getOrNull(i)
            val got = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            lines += "Frame ${i + 1}: pedido ${asked?.let { formatExposure(it) } ?: "?"}, aplicado ${got?.let { formatExposure(it) } ?: "?"}, ISO $iso"
        }
        val ok = sorted.size == exposures.size && sorted.zip(exposures).all { (r, e) ->
            val got = r.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return@all false
            kotlin.math.abs(got - e) <= e / 20
        }
        lines += if (ok) "Resultado: cada frame aplica su exposición (control por frame correcto)"
        else "Resultado: hay frames que no aplican la exposición pedida" + if (out.timedOut) " (tiempo agotado)" else ""
        return Section("Control por frame (horquillado)", lines)
    }

    private suspend fun maxExposureSection(device: CameraDevice, thread: CameraThread): Section {
        val range = exposureRange ?: return Section("Exposición máxima", listOf("Rango de exposición no informado"))
        val exposure = minOf(range.upper, 30_000_000_000L)
        val iso = isoRange?.lower ?: 100
        progress("Disparo de ${formatExposure(exposure)}; deja el móvil quieto…")
        val out = rawBurst(device, thread, listOf(exposure to iso), timeoutMs = exposure / 1_000_000 + 20_000)
        val lines = mutableListOf<String>()
        lines += "Pedido: ${formatExposure(exposure)} a ISO $iso"
        val result = out.results.firstOrNull()
        lines += "Aplicado: " + (result?.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { formatExposure(it) } ?: "sin resultado") +
            ", ISO ${result?.get(CaptureResult.SENSOR_SENSITIVITY) ?: "?"}"
        out.imageArrivalNs.firstOrNull()?.let { lines += "Tiempo hasta recibir la imagen: ${formatMs(it - out.submitNs)}" }
        if (out.timedOut) lines += "Tiempo de espera agotado"
        if (out.failures > 0) lines += "Fallos de captura: ${out.failures}"
        return Section("Exposición máxima", lines)
    }

    // DNG de prueba -----------------------------------------------------------

    private suspend fun dngSamples(device: CameraDevice, thread: CameraThread, raw: Size): Section {
        val lines = mutableListOf<String>()
        val preview = yuvSize?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.YUV_420_888, 4) }
        preview?.setOnImageAvailableListener({ r ->
            while (true) {
                val img = try { r.acquireNextImage() } catch (e: IllegalStateException) { null } ?: break
                img.close()
            }
        }, thread.handler)
        val rawReader = ImageReader.newInstance(raw.width, raw.height, ImageFormat.RAW_SENSOR, 2)
        val pendingImage = AtomicReference<CompletableDeferred<Image>?>(null)
        rawReader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireNextImage() } catch (e: IllegalStateException) { null }
            if (img != null && pendingImage.get()?.complete(img) != true) img.close()
        }, thread.handler)

        val outputs = listOfNotNull(preview, rawReader).map { output(it.surface) }
        val session = device.createSession(outputs, thread.executor)
        try {
            val afModes = chars.get(CC.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            val continuousAf = CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes
            if (preview != null) {
                val repeating = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(preview.surface)
                    if (continuousAf) set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }.build()
                session.setRepeatingRequest(repeating, null, thread.handler)
                progress("Ajustando exposición y enfoque automáticos…")
                delay(2000)
            }

            val lsmModes = chars.get(CC.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES) ?: IntArray(0)
            val variants = buildList {
                if (CM.STATISTICS_LENS_SHADING_MAP_MODE_ON in lsmModes) add(CM.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                add(CM.STATISTICS_LENS_SHADING_MAP_MODE_OFF)
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
            for (lsm in variants) {
                val suffix = if (lsm == CM.STATISTICS_LENS_SHADING_MAP_MODE_ON) "lsm_on" else "lsm_off"
                progress("Capturando DNG ($suffix)…")
                val imageDeferred = CompletableDeferred<Image>()
                pendingImage.set(imageDeferred)
                val resultDeferred = CompletableDeferred<TotalCaptureResult>()
                val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(rawReader.surface)
                    if (continuousAf) set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, lsm)
                }.build()
                session.capture(request, object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        resultDeferred.complete(result)
                    }

                    override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                        resultDeferred.completeExceptionally(IllegalStateException("captura fallida (${failure.reason})"))
                    }
                }, thread.handler)
                val result = withTimeout(10_000) { resultDeferred.await() }
                val image = withTimeout(10_000) { imageDeferred.await() }
                pendingImage.set(null)
                try {
                    val dngResult = target.physicalId?.let { result.physicalCameraTotalResults[it] } ?: result
                    val name = "rawcam_diag_${stamp}_$suffix.dng"
                    val t0 = SystemClock.elapsedRealtimeNanos()
                    val saved = DngCreator(chars, dngResult).use { dng ->
                        dng.setDescription("RAWcam diagnóstico ($suffix), ${target.label}")
                        saveDng(context, name) { out -> dng.writeImage(out, image) }
                    }
                    val writeNs = SystemClock.elapsedRealtimeNanos() - t0
                    val shadingMap = dngResult.get(CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP)
                    val hasMap = shadingMap != null
                    val noise = dngResult.get(CaptureResult.SENSOR_NOISE_PROFILE)
                    lines += "${saved.relativePath}: ${String.format(Locale.ROOT, "%.1f MB", saved.bytes / 1e6)}, " +
                        "escrito en ${formatMs(writeNs)}, " +
                        "${dngResult.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { formatExposure(it) } ?: "?"}, " +
                        "ISO ${dngResult.get(CaptureResult.SENSOR_SENSITIVITY) ?: "?"}, " +
                        "mapa de sombreado en el resultado: ${if (hasMap) "sí (${shadingMap!!.columnCount}x${shadingMap.rowCount})" else "no"}"
                    noise?.let { profile ->
                        lines += "Perfil de ruido de esa captura (S, O por canal): " + profile.joinToString("; ") {
                            String.format(Locale.ROOT, "%.3g, %.3g", it.first, it.second)
                        }
                    }
                } finally {
                    image.close()
                }
            }
            lines += "Para comparar en darktable: fotografía una superficie uniforme y bien iluminada (pared blanca, cielo cubierto) y revisa viñeteo y dominantes en las esquinas de cada fichero."
        } finally {
            session.close()
            delay(300)
            preview?.close()
            rawReader.close()
        }
        return Section("DNG de prueba", lines)
    }
}

private fun Size?.str(): String = this?.let { "${it.width}x${it.height}" } ?: "n/d"
