package com.jimenezgarciaca.rawcam

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.provider.MediaStore
import android.util.Size
import com.jimenezgarciaca.rawcam.ui.DarkPending
import java.util.Locale
import androidx.compose.ui.graphics.asImageBitmap
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import android.media.MediaActionSound
import android.os.Bundle
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jimenezgarciaca.rawcam.camera.Series
import com.jimenezgarciaca.rawcam.camera.SeriesKind
import com.jimenezgarciaca.rawcam.camera.Shot
import com.jimenezgarciaca.rawcam.camera.CameraController
import com.jimenezgarciaca.rawcam.camera.PhotoMeta
import com.jimenezgarciaca.rawcam.camera.ShotSettings
import com.jimenezgarciaca.rawcam.camera.discoverLenses
import com.jimenezgarciaca.rawcam.camera.evLabel
import com.jimenezgarciaca.rawcam.camera.shutterLabel
import com.jimenezgarciaca.rawcam.camera.shutterValues
import com.jimenezgarciaca.rawcam.ui.CameraActions
import com.jimenezgarciaca.rawcam.ui.CameraScreen
import com.jimenezgarciaca.rawcam.ui.CameraUiState
import com.jimenezgarciaca.rawcam.ui.PeakingMode
import com.jimenezgarciaca.rawcam.ui.Prefs
import com.jimenezgarciaca.rawcam.ui.PreviewView
import com.jimenezgarciaca.rawcam.ui.displayToNatural
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class MainActivity : ComponentActivity(), SensorEventListener {
    private val state = CameraUiState()
    private lateinit var prefs: Prefs
    private lateinit var controller: CameraController
    private lateinit var preview: PreviewView
    private lateinit var orientationListener: OrientationEventListener
    private lateinit var sensorManager: SensorManager
    private val shutterSound = MediaActionSound()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var openJob: Job? = null
    private var shootJob: Job? = null
    private var texture: SurfaceTexture? = null
    private var resumed = false
    private var lensesLoaded = false

    @Volatile
    private var deviceDegrees = 0

    private lateinit var locationManager: LocationManager

    /** Última posición recibida; se usa si tiene menos de 10 minutos. */
    private var lastLocation: Location? = null
    private val locationListener = LocationListener { loc -> lastLocation = loc }
    private var locationActive = false

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.values.any { it }) {
                state.saveLocation = true
                prefs.save(state)
                startLocation()
            } else {
                state.saveLocation = false
                prefs.save(state)
                state.message = "Sin permiso de ubicación: no se guardará el GPS"
            }
        }

    /** Confirmación del sistema para borrar fotos que esta instalación no creó. */
    private val deleteLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { refreshLastPhoto() }

    private var reviewJob: Job? = null

    /** Al volver de la revisión hay que actualizar la miniatura: puede haberse borrado la última foto. */
    private var returningFromReview = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        state.hasPermission = granted
        if (granted) reopen() else state.message = "Sin permiso de cámara"
    }

    private val actions by lazy {
        CameraActions(
            onShutter = ::shoot,
            onSettings = ::changeSettings,
            onLens = ::changeLens,
            onToggleFront = ::toggleFront,
            onTapFocus = { u: Float, v: Float -> moveFocus(u, v, lock = false) },
            onLockFocus = { u: Float, v: Float -> moveFocus(u, v, lock = true) },
            onResetFocus = ::resetFocus,
            onTimer = { t: Int -> state.timerSeconds = t; prefs.save(state) },
            onGrid = { v: Boolean -> state.showGrid = v; prefs.save(state) },
            onLevel = { v: Boolean -> state.showLevel = v; prefs.save(state) },
            onDiagnostics = { startActivity(Intent(this, DiagnosticsActivity::class.java)) },
            onEttr = ::applyEttr,
            onPeaking = { m: PeakingMode -> state.peakingMode = m; updatePeaking(); prefs.save(state) },
            onClipping = { v: Boolean -> state.showClipping = v; prefs.save(state) },
            onSilent = { v: Boolean -> state.silent = v; prefs.save(state) },
            onAeLock = ::toggleAeLock,
            onBracket = { n: Int, thirds: Int ->
                state.bracketCount = n
                state.bracketStepThirds = thirds
                if (n >= 3) state.stackCount = 0
                prefs.save(state)
            },
            onAuthor = { a: String -> state.author = a; prefs.save(state) },
            onSaveLocation = ::setSaveLocation,
            onOpenLast = ::openReview,
            onOpenLastWith = ::openLastPhotoWith,
            onMagnify = ::cycleMagnify,
            onShutterHold = ::shutterHold,
            onShutterRelease = ::shutterRelease,
            onCropFrame = { f: String -> state.cropFrame = f; prefs.save(state) },
            onStack = { n: Int ->
                // Horquillado y ráfaga se excluyen: una serie cada vez.
                state.stackCount = n
                if (n > 0) state.bracketCount = 0
                prefs.save(state)
            },
            onDarkFrame = { v: Boolean -> state.darkFrame = v; prefs.save(state) },
            onSkipDark = { state.darkPending = null },
            onNightMode = ::setNightMode,
            onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
            onReviewRepeat = ::repeatShot,
            onReviewOpen = ::openReview,
            onReviewDismiss = ::dismissReview,
            onReviewSeconds = { v: Int -> state.reviewSeconds = v; prefs.save(state) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Sin barra de estado: más sitio para el visor. Se muestra deslizando desde el borde.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        shutterSound.load(MediaActionSound.SHUTTER_CLICK)
        prefs = Prefs(this)
        prefs.load(state)
        controller = CameraController(applicationContext)
        controller.onStats = { st -> runOnUiThread { state.stats = st } }
        controller.onMeter = { ev ->
            runOnUiThread {
                // Se redondea a décimas para no recomponer por cambios invisibles.
                val rounded = ev?.let { Math.round(it * 10) / 10.0 }
                if (state.meterEv != rounded) state.meterEv = rounded
            }
        }
        controller.onReadout = { r ->
            runOnUiThread {
                state.readout = r
                updatePlanned()
            }
        }
        preview = PreviewView(this) { t ->
            texture = t
            reopen()
        }
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) deviceDegrees = orientation
            }
        }
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        loadLastPhoto()
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        state.hasPermission = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        applyNightMode()
        setContent {
            MaterialTheme(colorScheme = dynamicDarkColorScheme(this)) {
                CameraScreen(state, preview, actions)
            }
        }
        if (!state.hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateDisplayRotation()
    }

    private fun updateDisplayRotation() {
        val degrees = when (display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        state.displayRotation = degrees
        preview.setDisplayRotation(degrees)
    }

    override fun onResume() {
        super.onResume()
        updateDisplayRotation()
        resumed = true
        preview.onResume()
        orientationListener.enable()
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        startLocation()
        if (returningFromReview) {
            returningFromReview = false
            refreshLastPhoto()
        }
        // La cámara se abre cuando el visor entrega su SurfaceTexture.
    }

    override fun onPause() {
        resumed = false
        dismissReview()
        shootJob?.cancel()
        openJob?.cancel()
        controller.close()
        texture = null
        state.focusPoint = null
        preview.onPause()
        orientationListener.disable()
        sensorManager.unregisterListener(this)
        stopLocation()
        prefs.save(state)
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        controller.release()
        shutterSound.release()
        super.onDestroy()
    }

    private fun reopen() {
        // Al abrir la cámara la lupa empieza apagada.
        state.magnify = 1
        state.magnifySensor = false
        preview.setViewZoom(1f, 0.5f, 0.5f)
        if (!resumed || !state.hasPermission) return
        val t = texture ?: return
        if (!lensesLoaded) {
            // Se leen con el permiso concedido: si no, faltan claves protegidas.
            state.lenses = try {
                discoverLenses(getSystemService(CAMERA_SERVICE) as CameraManager)
            } catch (e: Exception) {
                emptyList()
            }
            lensesLoaded = true
        }
        val lens = state.lens
            ?: state.lenses.firstOrNull { it.label == "1x" }
            ?: state.lenses.firstOrNull()
        if (lens == null) {
            state.message = "No se encontraron cámaras"
            return
        }
        state.lensId = lens.id
        if (!lens.isFront) state.lastBackLensId = lens.id
        state.focusPoint = null
        state.focusLocked = false
        state.stats = null
        val previous = openJob
        openJob = scope.launch {
            previous?.cancelAndJoin()
            try {
                controller.open(lens, t, state.settings)
                controller.previewSize?.let { preview.setBufferSize(it.width, it.height) }
                updatePeaking()
                showDefaultFocusPoint()
                updatePlanned()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.message = "No se pudo abrir la cámara: ${e.message}"
            }
        }
    }

    private fun updatePlanned() {
        state.planned = if (state.settings.exposureFullyAuto) null else controller.resolveExposure(state.settings)
        state.plannedDeviationEv = controller.exposureDeviationEv(state.settings)
    }

    /** Con enfoque automático, el recuadro arranca en el centro. */
    private fun showDefaultFocusPoint() {
        state.focusLocked = false
        state.focusPoint = if (state.settings.focusAuto && controller.supportsFocusPoint()) 0.5f to 0.5f else null
    }

    private fun changeSettings(s: ShotSettings) {
        val focusModeChanged = s.focusAuto != state.settings.focusAuto
        state.settings = s
        controller.setSettings(s)
        if (focusModeChanged) {
            showDefaultFocusPoint()
            updatePeaking()
            if (state.magnify > 1) applyMagnify(1, 0.5f, 0.5f)
        }
        updatePlanned()
        prefs.save(state)
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun setSaveLocation(on: Boolean) {
        if (on && !hasLocationPermission()) {
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
            return
        }
        state.saveLocation = on
        prefs.save(state)
        if (on) startLocation() else stopLocation()
    }

    /** Escucha la posición mientras la app está en primer plano y el GPS activado. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!resumed || locationActive || !state.saveLocation || !hasLocationPermission()) return
        val provider = when {
            locationManager.hasProvider(LocationManager.FUSED_PROVIDER) &&
                locationManager.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        }
        if (provider == null) {
            state.message = "Ubicación desactivada en el móvil: no se guardará el GPS"
            return
        }
        locationManager.getLastKnownLocation(provider)?.let { lastLocation = it }
        locationManager.requestLocationUpdates(provider, 10_000L, 0f, locationListener, mainLooper)
        locationActive = true
    }

    private fun stopLocation() {
        if (!locationActive) return
        locationManager.removeUpdates(locationListener)
        locationActive = false
    }

    /** Posición para el DNG, si está activado y es reciente (menos de 10 minutos). */
    private fun currentLocation(): Location? {
        if (!state.saveLocation) return null
        val loc = lastLocation ?: return null
        val ageMs = (SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000
        return if (ageMs < 10 * 60_000L) loc else null
    }

    /** Lupa del visor: 1, 5 o 10 aumentos alrededor de (u, v), en coordenadas del visor tal como se ve. */
    private fun applyMagnify(zoom: Int, u: Float, v: Float) {
        state.magnify = zoom
        state.magnifyCenter = u to v
        val (nu, nv) = displayToNatural(u, v, state.displayRotation)
        val sensor = controller.setMagnify(zoom, nu, nv)
        state.magnifySensor = sensor && zoom > 1
        // Sin recorte en el sensor, se amplía la imagen del visor.
        if (sensor || zoom <= 1) preview.setViewZoom(1f, 0.5f, 0.5f) else preview.setViewZoom(zoom.toFloat(), u, v)
    }

    private fun cycleMagnify() {
        val next = when (state.magnify) {
            1 -> 5
            5 -> 10
            else -> 1
        }
        val (u, v) = state.magnifyCenter
        applyMagnify(next, u, v)
    }

    /** Lo que hay que deshacer al soltar el disparador mantenido. */
    private var holdRestore: (() -> Unit)? = null

    /** Medio recorrido: bloquea enfoque (si es automático) y exposición (si no es toda manual). */
    private fun shutterHold() {
        if (shootJob?.isActive == true || !state.hasPermission) return
        val prevAe = state.settings.aeLocked
        val prevFocusLocked = state.focusLocked
        val point = state.focusPoint
        if (!prevAe && !state.settings.exposureFullyManual) changeSettings(state.settings.copy(aeLocked = true))
        var focusChanged = false
        if (state.settings.focusAuto && point != null && !prevFocusLocked) {
            if (controller.setFocusPoint(point.first, point.second, lock = true)) {
                state.focusLocked = true
                focusChanged = true
            }
        }
        state.halfPressed = true
        holdRestore = {
            if (!prevAe && state.settings.aeLocked) changeSettings(state.settings.copy(aeLocked = false))
            if (focusChanged && point != null && state.settings.focusAuto) {
                controller.setFocusPoint(point.first, point.second, lock = false)
                state.focusLocked = false
            }
        }
    }

    private fun shutterRelease(shoot: Boolean) {
        state.halfPressed = false
        val restore = holdRestore
        holdRestore = null
        if (shoot) shoot(after = restore) else restore?.invoke()
    }

    /** Abre la última foto eligiendo la app en el selector de Android. */
    private fun openLastPhotoWith() {
        val uri = state.lastUri ?: return
        try {
            startActivity(Intent.createChooser(viewIntent(uri), "Abrir la foto con"))
        } catch (e: ActivityNotFoundException) {
            state.message = "No hay ninguna app que abra DNG"
        }
    }

    private fun viewIntent(uri: android.net.Uri): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/x-adobe-dng")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Al arrancar, recupera la última foto de RAWcam para la miniatura. */
    private fun loadLastPhoto() = refreshLastPhoto(onlyIfEmpty = true)

    /** Vuelve a buscar la última foto de RAWcam; sin fotos, deja la miniatura vacía. */
    private fun refreshLastPhoto(onlyIfEmpty: Boolean = false) {
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    contentResolver.query(
                        collection,
                        arrayOf(MediaStore.Images.Media._ID),
                        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                        arrayOf("${android.os.Environment.DIRECTORY_PICTURES}/RAWcam/%"),
                        "${MediaStore.Images.Media.DATE_ADDED} DESC",
                    )?.use { c ->
                        if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null
                    }?.let { uri ->
                        uri to runCatching { contentResolver.loadThumbnail(uri, Size(192, 192), null) }.getOrNull()
                    }
                }.getOrNull()
            }
            if (found == null) {
                if (!onlyIfEmpty) {
                    state.lastUri = null
                    state.lastThumb = null
                }
                return@launch
            }
            if (!onlyIfEmpty || state.lastUri == null) {
                // Si es la misma foto, se conserva la miniatura del visor, que se ve mejor.
                if (state.lastUri != found.first || state.lastThumb == null) {
                    state.lastThumb = found.second?.asImageBitmap()
                }
                state.lastUri = found.first
            }
        }
    }

    /** AE-L: congela la exposición medida. Sin efecto con todo manual. */
    private fun toggleAeLock() {
        val s = state.settings
        if (s.exposureFullyManual && !s.aeLocked) {
            state.message = "AE-L: la exposición ya es manual"
            return
        }
        changeSettings(s.copy(aeLocked = !s.aeLocked))
    }

    private fun changeLens(id: String) {
        if (id == state.lensId) return
        // Con otro objetivo la medición empieza de nuevo: se suelta el AE-L.
        if (state.settings.aeLocked) changeSettings(state.settings.copy(aeLocked = false))
        // Un dark frame solo vale para el mismo sensor.
        state.darkPending = null
        state.lensId = id
        state.readout = null
        prefs.save(state)
        reopen()
    }

    private fun toggleFront() {
        val current = state.lens
        val target = if (current?.isFront == true) {
            state.lenses.firstOrNull { it.id == state.lastBackLensId }
                ?: state.lenses.firstOrNull { it.label == "1x" }
                ?: state.lenses.firstOrNull { !it.isFront }
        } else {
            state.lenses.firstOrNull { it.isFront }
        }
        if (target != null) changeLens(target.id)
    }

    private fun updatePeaking() {
        val on = when (state.peakingMode) {
            PeakingMode.OFF -> false
            PeakingMode.MANUAL -> !state.settings.focusAuto
            PeakingMode.ALWAYS -> true
        }
        preview.setPeaking(on)
    }

    /**
     * Expone a la derecha según el último análisis del RAW: con algún
     * parámetro automático, mueve la compensación; con todo manual, la
     * velocidad.
     */
    private fun applyEttr() {
        val lens = state.lens ?: return
        val delta = controller.ettrDeltaEv(state.stats)
        if (delta == null) {
            state.message = "Sin datos del RAW todavía"
            return
        }
        val s = state.settings
        if (s.exposureFullyManual) {
            val target = s.exposureNs * Math.pow(2.0, delta)
            val values = shutterValues(lens.exposureRange)
            val best = values.minByOrNull { kotlin.math.abs(Math.log(it / target)) } ?: return
            changeSettings(s.copy(exposureNs = best))
            state.message = "ETTR: velocidad " + shutterLabel(best)
        } else {
            val range = lens.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return
            val stepEv = lens.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)
            val unit = if (stepEv < 0.3) 2 else 1
            val steps = Math.round(delta / stepEv / unit).toInt() * unit
            val newSteps = (s.evSteps + steps).coerceIn(range.lower, range.upper)
            changeSettings(s.copy(evSteps = newSteps))
            state.message = "ETTR: compensación " + evLabel(newSteps, stepEv) + " EV"
        }
    }

    /** [u] y [v] llegan en coordenadas de la pantalla tal como se ve; la cámara trabaja en las naturales. */
    private fun moveFocus(u: Float, v: Float, lock: Boolean) {
        state.panel = null
        if (!state.settings.focusAuto) {
            // Con enfoque manual, tocar amplía ese punto; con la lupa puesta, desplaza la zona ampliada.
            val z = state.magnify
            val (cu, cv) = state.magnifyCenter
            val center = if (z > 1) (cu + (u - 0.5f) / z) to (cv + (v - 0.5f) / z) else u to v
            applyMagnify(if (z > 1) z else 5, center.first.coerceIn(0f, 1f), center.second.coerceIn(0f, 1f))
            return
        }
        val (nu, nv) = displayToNatural(u, v, state.displayRotation)
        if (controller.setFocusPoint(nu, nv, lock)) {
            state.focusPoint = nu to nv
            state.focusLocked = lock
        } else {
            state.message = "Esta cámara no permite elegir el punto de enfoque"
        }
    }

    private fun resetFocus() {
        if (state.magnify > 1) {
            applyMagnify(1, 0.5f, 0.5f)
            return
        }
        if (!state.settings.focusAuto) return
        controller.resetFocus()
        showDefaultFocusPoint()
    }

    private fun shoot(after: (() -> Unit)? = null) {
        if (shootJob?.isActive == true || !state.hasPermission) {
            after?.invoke()
            return
        }
        // Disparar quita la revisión de la toma anterior.
        dismissReview()
        // La lupa solo es para enfocar: al disparar, el visor vuelve a la imagen completa.
        if (state.magnify > 1) applyMagnify(1, 0.5f, 0.5f)
        val dark = state.darkPending
        shootJob = scope.launch {
            try {
                if (dark != null) {
                    shootDark(dark)
                    return@launch
                }
                if (state.timerSeconds == TIMER_STILL) {
                    state.busyMessage = "Esperando a que el móvil esté quieto…"
                    if (!waitUntilStill()) state.message = "El móvil no se ha quedado quieto: disparo igualmente"
                } else {
                    for (i in state.timerSeconds downTo 1) {
                        state.countdown = i
                        delay(1000)
                    }
                }
                state.countdown = 0
                val series = when {
                    state.bracketCount >= 3 ->
                        Series(SeriesKind.BRACKET, count = state.bracketCount, stepEv = state.bracketStepThirds / 3.0)
                    state.stackCount >= 2 -> Series(SeriesKind.STACK, count = state.stackCount)
                    else -> Series(SeriesKind.SINGLE)
                }
                state.busyMessage = when (series.kind) {
                    SeriesKind.BRACKET -> "Horquillado de ${series.count}…"
                    SeriesKind.STACK -> "Ráfaga de ${series.count}…"
                    else -> "Guardando…"
                }
                val lens = state.lens
                val tags = buildList {
                    add("RAWcam")
                    lens?.focalMm?.let { add("RAWcam|objetivo|$it mm") }
                    // darktable no aplica recortes desde los metadatos: se deja la proporción como etiqueta.
                    if (state.cropFrame.isNotEmpty()) add("RAWcam|recorte|${state.cropFrame}")
                }
                val location = currentLocation()
                val outcome = controller.capture(
                    deviceDegrees,
                    series,
                    PhotoMeta(tags, state.author),
                    location,
                    onShotStarted = { i, total, exposureNs ->
                        // Hilo de cámara: sonido, destello y miniatura al empezar la primera toma.
                        if (i == 0 && !state.silent) shutterSound.play(MediaActionSound.SHUTTER_CLICK)
                        runOnUiThread {
                            if (i == 0) {
                                flashViewfinder()
                                preview.snapshot { bmp -> state.lastThumb = bmp.asImageBitmap() }
                            }
                            startExposureCountdown(i, total, exposureNs)
                        }
                    },
                    onSaved = { done, total ->
                        if (total > 1) runOnUiThread { state.busyMessage = "Guardando $done de $total…" }
                    },
                )
                outcome.uris.firstOrNull()?.let { state.lastUri = it }
                if (state.reviewSeconds != 0 && outcome.uris.isNotEmpty()) {
                    startQuickReview(outcome.uris, outcome.folder != null)
                }
                val gpsNote = if (state.saveLocation && location == null) " (sin GPS)" else ""
                state.message = if (outcome.folder != null) {
                    "Serie guardada en ${outcome.folder}$gpsNote"
                } else {
                    "Guardado: ${outcome.files.firstOrNull()}$gpsNote"
                }
                // Dark frame: se pide tapar el objetivo y se hace con el siguiente disparo.
                val base = outcome.base
                if (state.darkFrame && base?.exposureNs != null && base.iso != null) {
                    state.darkPending = DarkPending(base.exposureNs, base.iso, outcome.folder, outcome.baseName, state.lensId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.message = "Error al capturar: ${e.message}"
            } finally {
                countdownJob?.cancel()
                state.countdown = 0
                state.busyMessage = null
                after?.invoke()
            }
        }
    }

    /** Dark frame: misma exposición e ISO que la foto, con el objetivo tapado. */
    private suspend fun shootDark(dark: DarkPending) {
        if (dark.lensId != state.lensId) {
            state.darkPending = null
            state.message = "Dark frame cancelado: ha cambiado el objetivo"
            return
        }
        state.busyMessage = "Dark frame…"
        val outcome = controller.capture(
            deviceDegrees,
            Series(
                SeriesKind.DARK,
                fixed = Shot(dark.exposureNs, dark.iso, 0.0),
                folder = dark.folder,
                baseName = dark.baseName,
            ),
            PhotoMeta(listOf("RAWcam"), state.author),
            null,
            onShotStarted = { i, total, exposureNs ->
                if (!state.silent) shutterSound.play(MediaActionSound.SHUTTER_CLICK)
                runOnUiThread { startExposureCountdown(i, total, exposureNs) }
            },
        )
        state.darkPending = null
        state.message = "Dark frame guardado: ${outcome.files.firstOrNull()}"
    }

    /** Revisión tras disparar: revela el DNG en segundo plano y la quita pasado el tiempo elegido. */
    private fun startQuickReview(uris: List<android.net.Uri>, series: Boolean) {
        reviewJob?.cancel()
        val review = com.jimenezgarciaca.rawcam.ui.QuickReview(uris, state.lastThumb, series, state.reviewSeconds)
        state.quickReview = review
        reviewJob = scope.launch {
            val photo = withContext(Dispatchers.Default) {
                runCatching { com.jimenezgarciaca.rawcam.review.loadPhoto(applicationContext, uris.first()) }.getOrNull()
            }
            if (photo == null) review.failed = true else review.photo = photo
            if (review.seconds > 0) {
                delay(review.seconds * 1000L)
                if (state.quickReview === review) state.quickReview = null
            }
        }
    }

    private fun dismissReview() {
        reviewJob?.cancel()
        reviewJob = null
        state.quickReview = null
    }

    /** Repetir: borra la toma (o la serie) que se está revisando y vuelve al visor. */
    private fun repeatShot() {
        val review = state.quickReview ?: return
        dismissReview()
        // El dark frame pendiente era para esta toma.
        state.darkPending = null
        scope.launch {
            val request = withContext(Dispatchers.IO) {
                runCatching { com.jimenezgarciaca.rawcam.review.deleteUris(applicationContext, review.uris) }
            }
            request.onSuccess { sender ->
                if (sender != null) {
                    deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
                } else {
                    state.message = if (review.isSeries) "Serie borrada" else "Toma borrada"
                    refreshLastPhoto()
                }
            }.onFailure { e -> state.message = "No se pudo borrar: ${e.message}" }
        }
    }

    /** Reproducción: la cámara se cierra al salir de esta actividad y se vuelve a abrir al regresar. */
    private fun openReview() {
        dismissReview()
        returningFromReview = true
        startActivity(Intent(this, ReviewActivity::class.java))
    }

    private var countdownJob: Job? = null

    /** Cuenta atrás de la toma en curso si dura 1 s o más; en series, con el número de toma. */
    private fun startExposureCountdown(index: Int, total: Int, exposureNs: Long) {
        countdownJob?.cancel()
        val prefix = if (total > 1) "Toma ${index + 1} de $total" else "Exponiendo"
        if (exposureNs < 1_000_000_000L) {
            if (total > 1) state.busyMessage = "$prefix…"
            return
        }
        val end = SystemClock.elapsedRealtime() + exposureNs / 1_000_000
        countdownJob = scope.launch {
            while (true) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                state.busyMessage = "$prefix · quedan " + String.format(Locale.ROOT, "%.1f", left / 1000.0).replace('.', ',') + " s"
                delay(100)
            }
            state.busyMessage = if (total > 1) "$prefix · guardando…" else "Guardando…"
        }
    }

    /**
     * Espera a que el giroscopio no detecte movimiento durante medio segundo.
     * Devuelve falso si a los 15 s sigue moviéndose.
     */
    private suspend fun waitUntilStill(): Boolean {
        val gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return false
        return withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { cont ->
                var stillSince = 0L
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        val w = kotlin.math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                        val now = SystemClock.elapsedRealtime()
                        if (w > STILL_RAD_PER_S) {
                            stillSince = 0L
                        } else if (stillSince == 0L) {
                            stillSince = now
                        } else if (now - stillSince >= STILL_MS && cont.isActive) {
                            sensorManager.unregisterListener(this)
                            cont.resume(true) {}
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
                }
                sensorManager.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
                cont.invokeOnCancellation { sensorManager.unregisterListener(listener) }
            }
        } ?: false
    }

    /** Modo nocturno: interfaz y visor en rojo y el brillo de la pantalla al mínimo útil. */
    private fun setNightMode(on: Boolean) {
        state.nightMode = on
        prefs.save(state)
        applyNightMode()
    }

    private fun applyNightMode() {
        preview.setNight(state.nightMode)
        window.attributes = window.attributes.apply {
            screenBrightness = if (state.nightMode) 0.05f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    private fun flashViewfinder() {
        state.flash = true
        scope.launch {
            delay(120)
            state.flash = false
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) shoot()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0].toDouble()
        val y = event.values[1].toDouble()
        // Con el móvil casi plano (apuntando arriba o abajo) el giro no tiene sentido.
        val usable = hypot(x, y) > 3.0
        if (usable != state.levelUsable) state.levelUsable = usable
        if (!usable) return
        // Giro respecto a la pantalla tal como se ve, en -180..180.
        var roll = Math.toDegrees(atan2(x, y)).toFloat() - state.displayRotation
        while (roll > 180f) roll -= 360f
        while (roll < -180f) roll += 360f
        if (abs(roll - state.rollDegrees) > 0.2f) state.rollDegrees = roll
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
}

/** Temporizador especial: disparar cuando el móvil esté quieto. */
const val TIMER_STILL = -1

/** Giro por debajo del cual se considera quieto (rad/s) y durante cuánto tiempo. */
private const val STILL_RAD_PER_S = 0.03f
private const val STILL_MS = 500L
