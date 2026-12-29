package com.jimenezgarciaca.rawcam

import android.content.Context
import android.os.Bundle
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jimenezgarciaca.rawcam.camera.MeteringMode
import com.jimenezgarciaca.rawcam.camera.RawAnalyzer
import com.jimenezgarciaca.rawcam.ui.Accent
import com.jimenezgarciaca.rawcam.ui.AccentContainer
import com.jimenezgarciaca.rawcam.ui.Danger
import com.jimenezgarciaca.rawcam.ui.DangerText
import com.jimenezgarciaca.rawcam.ui.Glyph
import com.jimenezgarciaca.rawcam.ui.GlyphIcon
import com.jimenezgarciaca.rawcam.ui.OnAccent
import com.jimenezgarciaca.rawcam.ui.OnAccentContainer
import com.jimenezgarciaca.rawcam.review.EntryKind
import com.jimenezgarciaca.rawcam.review.LoadedPhoto
import com.jimenezgarciaca.rawcam.review.PhotoEntry
import com.jimenezgarciaca.rawcam.review.PhotoFile
import com.jimenezgarciaca.rawcam.review.RawRender
import com.jimenezgarciaca.rawcam.review.ReviewFormat
import com.jimenezgarciaca.rawcam.review.deletePhotos
import com.jimenezgarciaca.rawcam.review.groupPhotos
import com.jimenezgarciaca.rawcam.review.loadCrop
import com.jimenezgarciaca.rawcam.review.loadPhoto
import com.jimenezgarciaca.rawcam.review.queryPhotos
import com.jimenezgarciaca.rawcam.review.shotLabel
import com.jimenezgarciaca.rawcam.review.uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Dim = Color(0xFFCAC4D0)
private val ChannelColors = listOf(Color(0xFFFF6B6B), Color(0xFF7CDB7C), Color(0xFF6CB4FF))
private const val INFO_MODES = 3

/**
 * Revisión de las fotos de RAWcam, como la reproducción de una réflex:
 * de la más reciente a la más antigua, con el histograma del RAW, el
 * quemado y los datos de la toma. Solo se borra: no se edita nada.
 */
class ReviewActivity : ComponentActivity() {
    private val model = ReviewModel()

    private val deleteLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val prefs = getSharedPreferences("rawcam", Context.MODE_PRIVATE)
        model.infoMode = prefs.getInt("reviewInfo", 2).coerceIn(0, INFO_MODES - 1)
        setContent {
            MaterialTheme(colorScheme = dynamicDarkColorScheme(this)) {
                ReviewScreen(
                    model,
                    onBack = ::finish,
                    onInfo = {
                        model.infoMode = (model.infoMode + 1) % INFO_MODES
                        prefs.edit().putInt("reviewInfo", model.infoMode).apply()
                    },
                    onDelete = ::delete,
                )
            }
        }
        reload()
    }

    private fun reload() {
        model.scope.launch {
            val entries = withContext(Dispatchers.IO) { runCatching { groupPhotos(queryPhotos(applicationContext)) }.getOrDefault(emptyList()) }
            model.entries = entries
            model.loaded = true
            // Se olvidan las fotos que ya no están.
            val ids = entries.flatMap { e -> e.all.map { it.id } }.toSet()
            model.forgetExcept(ids)
        }
    }

    private fun delete(files: List<PhotoFile>) {
        model.scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { deletePhotos(applicationContext, files) } }
            result.onSuccess { sender ->
                if (sender != null) deleteLauncher.launch(IntentSenderRequest.Builder(sender).build()) else reload()
            }.onFailure { model.message = "No se pudo borrar: ${it.message}" }
        }
    }

    override fun onDestroy() {
        model.close()
        super.onDestroy()
    }
}

/** Estado de la revisión. Las fotos reveladas se guardan para no repetir el trabajo al volver a ellas. */
class ReviewModel {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)
    var entries by mutableStateOf<List<PhotoEntry>>(emptyList())
    var loaded by mutableStateOf(false)
    var infoMode by mutableIntStateOf(2)
    var message by mutableStateOf<String?>(null)

    /** Toma elegida en cada serie, por carpeta. */
    val selected = mutableStateMapOf<String, Int>()

    /** Fotos reveladas por id de MediaStore: como mucho [CACHE] a la vez. */
    val photos = mutableStateMapOf<Long, Result<LoadedPhoto>>()
    private val order = ArrayDeque<Long>()

    fun store(id: Long, value: Result<LoadedPhoto>) {
        photos[id] = value
        order.remove(id)
        order.addLast(id)
        while (order.size > CACHE) photos.remove(order.removeFirst())
    }

    /** Olvida las fotos que no están en [ids]; también de [order], para no gastar huecos de la caché. */
    fun forgetExcept(ids: Set<Long>) {
        photos.keys.filter { it !in ids }.forEach { photos.remove(it) }
        order.retainAll(ids)
    }

    fun close() = scope.cancel()

    companion object {
        private const val CACHE = 3
    }
}

private fun PhotoEntry.key(): String = folder ?: "f${photos.first().id}"

@Composable
private fun ReviewScreen(model: ReviewModel, onBack: () -> Unit, onInfo: () -> Unit, onDelete: (List<PhotoFile>) -> Unit) {
    LaunchedEffect(model.message) {
        if (model.message != null) {
            kotlinx.coroutines.delay(3500)
            model.message = null
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val entries = model.entries
        if (!model.loaded) {
            Text("Buscando fotos…", color = Dim, modifier = Modifier.align(Alignment.Center))
        } else if (entries.isEmpty()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Todavía no hay fotos de RAWcam", color = Color.White, fontSize = 16.sp)
                Spacer(Modifier.height(16.dp))
                ActionButton("Volver a la cámara", Modifier.width(220.dp).height(48.dp), selected = true, onClick = onBack)
            }
        } else {
            val pager = rememberPagerState { model.entries.size }
            var zoomed by remember { mutableStateOf(false) }
            var confirm by remember { mutableStateOf<PhotoEntry?>(null) }
            HorizontalPager(
                state = pager,
                userScrollEnabled = !zoomed,
                beyondViewportPageCount = 0,
                key = { model.entries.getOrNull(it)?.key() ?: it },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val entry = entries.getOrNull(page) ?: return@HorizontalPager
                EntryPage(
                    model = model,
                    entry = entry,
                    position = page + 1,
                    total = entries.size,
                    current = pager.currentPage == page,
                    onBack = onBack,
                    onInfo = onInfo,
                    onDelete = { confirm = entry },
                    onZoomed = { if (pager.currentPage == page) zoomed = it },
                )
            }
            confirm?.let { entry ->
                val shown = entry.all.getOrNull(model.selected[entry.key()] ?: 0) ?: entry.photos.first()
                DeleteSheet(
                    entry = entry,
                    shown = shown,
                    onCancel = { confirm = null },
                    onConfirm = { files ->
                        confirm = null
                        // Si se borra la toma elegida de una serie, se vuelve a la primera.
                        model.selected.remove(entry.key())
                        onDelete(files)
                    },
                )
            }
        }
        model.message?.let {
            Text(
                it,
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 90.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun EntryPage(
    model: ReviewModel,
    entry: PhotoEntry,
    position: Int,
    total: Int,
    current: Boolean,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onZoomed: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val key = entry.key()
    val files = entry.all
    val index = (model.selected[key] ?: 0).coerceIn(0, files.size - 1)
    val file = files[index]
    // Solo se revela la página que se ve; las vecinas esperan a que se llegue a ellas.
    LaunchedEffect(file.id, current) {
        if (!current || model.photos.containsKey(file.id)) return@LaunchedEffect
        val result = withContext(Dispatchers.Default) { runCatching { loadPhoto(context.applicationContext, file.uri()) } }
        model.store(file.id, result)
    }
    val result = model.photos[file.id]
    val photo = result?.getOrNull()
    val title = when (entry.kind) {
        EntryKind.BRACKET -> "HDR · ${entry.photos.size} fotos"
        EntryKind.STACK -> "Fotos iguales · ${entry.photos.size} fotos"
        EntryKind.OTHER -> entry.folder ?: ""
        EntryKind.SINGLE -> photo?.let { ReviewFormat.date(it.details) } ?: ""
    }
    val infoMode = model.infoMode

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        val image: @Composable (Modifier) -> Unit = { m ->
            PhotoView(
                photo = photo,
                error = result?.exceptionOrNull()?.message,
                showBasic = infoMode == 1,
                onZoomed = onZoomed,
                modifier = m,
            )
        }
        val info: @Composable () -> Unit = {
            if (entry.photos.size > 1 || entry.dark != null) {
                SeriesStrip(entry, index) { model.selected[key] = it }
            }
            if (infoMode == 2 && photo != null) FullInfo(photo)
        }
        val buttons: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("INFO ${infoMode + 1}/$INFO_MODES", Modifier.weight(1f).fillMaxHeight(), selected = true, glyph = Glyph.INFO, onClick = onInfo)
                ActionButton("Borrar", Modifier.weight(1f).fillMaxHeight(), danger = true, outlined = true, glyph = Glyph.DELETE, onClick = onDelete)
            }
            Text(
                "Desliza para pasar de foto · doble toque: 100 %",
                color = Dim,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
        }
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                image(Modifier.fillMaxHeight().weight(1.4f))
                Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp)) {
                    TopBar(title, position, total, onBack)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        info()
                    }
                    Column(Modifier.padding(vertical = 8.dp)) { buttons() }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TopBar(title, position, total, onBack, Modifier.padding(horizontal = 8.dp))
                image(Modifier.fillMaxWidth().weight(1f))
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    info()
                    buttons()
                }
            }
        }
    }
}

@Composable
private fun TopBar(title: String, position: Int, total: Int, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(48.dp)
                .clickable(role = Role.Button, onClick = onBack)
                .semantics { contentDescription = "Volver a la cámara" },
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.BACK, Color.White)
        }
        Text(title, color = Dim, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
        Text("$position / $total", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(end = 8.dp))
    }
}

/**
 * La foto con su quemado parpadeando. Doble toque: 100 % en ese punto,
 * revelado a resolución completa; arrastrar mueve la zona; otro doble
 * toque vuelve a la foto entera.
 */
@Composable
private fun PhotoView(photo: LoadedPhoto?, error: String?, showBasic: Boolean, onZoomed: (Boolean) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var zoomCenter by remember(photo) { mutableStateOf<Offset?>(null) }
    var crop by remember(photo) { mutableStateOf<ImageBitmap?>(null) }
    var drag by remember(photo) { mutableStateOf(Offset.Zero) }
    val blink by rememberInfiniteTransition(label = "parpadeo").animateFloat(
        initialValue = 0.85f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "quemado",
    )

    fun renderAt(center: Offset) {
        val p = photo ?: return
        val size = boxSize
        if (size.width <= 0 || size.height <= 0) return
        // Ancho y alto de la foto a resolución completa, ya girada.
        val rotated = p.info.orientation == 6 || p.info.orientation == 8
        val fullW = if (rotated) p.info.height else p.info.width
        val fullH = if (rotated) p.info.width else p.info.height
        val hw = size.width / 2f / fullW
        val hh = size.height / 2f / fullH
        val c = Offset(
            center.x.coerceIn(minOf(hw, 0.5f), maxOf(1 - hw, 0.5f)),
            center.y.coerceIn(minOf(hh, 0.5f), maxOf(1 - hh, 0.5f)),
        )
        zoomCenter = c
        scope.launch {
            val bmp = withContext(Dispatchers.Default) {
                runCatching { loadCrop(context.applicationContext, p, c.x, c.y, size.width, size.height) }.getOrNull()
            }
            if (zoomCenter == c) {
                crop = bmp
                drag = Offset.Zero
            }
        }
    }

    LaunchedEffect(zoomCenter != null) { onZoomed(zoomCenter != null) }

    Box(
        modifier
            .background(Color.Black)
            .onSizeChanged { boxSize = it }
            .pointerInput(photo) {
                detectTapGestures(
                    onDoubleTap = { o ->
                        val p = photo ?: return@detectTapGestures
                        if (zoomCenter != null) {
                            zoomCenter = null
                            crop = null
                            return@detectTapGestures
                        }
                        // Punto tocado dentro de la foto encajada en el recuadro.
                        val iw = p.image.width.toFloat()
                        val ih = p.image.height.toFloat()
                        val scale = minOf(size.width / iw, size.height / ih)
                        val left = (size.width - iw * scale) / 2
                        val top = (size.height - ih * scale) / 2
                        val u = ((o.x - left) / (iw * scale)).coerceIn(0f, 1f)
                        val v = ((o.y - top) / (ih * scale)).coerceIn(0f, 1f)
                        renderAt(Offset(u, v))
                    },
                )
            }
            .pointerInput(photo, zoomCenter != null) {
                if (zoomCenter == null) return@pointerInput
                detectDragGestures(
                    onDrag = { change, amount ->
                        change.consume()
                        drag += amount
                    },
                    onDragEnd = {
                        val p = photo ?: return@detectDragGestures
                        val c = zoomCenter ?: return@detectDragGestures
                        val rotated = p.info.orientation == 6 || p.info.orientation == 8
                        val fullW = if (rotated) p.info.height else p.info.width
                        val fullH = if (rotated) p.info.width else p.info.height
                        renderAt(Offset(c.x - drag.x / fullW, c.y - drag.y / fullH))
                    },
                )
            },
    ) {
        when {
            photo == null && error != null ->
                Text("No se pudo leer el DNG: $error", color = DangerText, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center).padding(24.dp))
            photo == null ->
                Text("Preparando…", color = Dim, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
            zoomCenter != null -> {
                val c = crop
                if (c != null) {
                    Image(
                        c,
                        contentDescription = "Foto al 100 %",
                        contentScale = ContentScale.None,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            translationX = drag.x
                            translationY = drag.y
                        },
                    )
                } else {
                    Text("Preparando el 100 %…", color = Dim, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
                }
                Text(
                    "100 %",
                    color = OnAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Accent)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            else -> {
                Image(photo.image, contentDescription = "Foto", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                photo.clipMask?.let { mask ->
                    Image(
                        mask,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        colorFilter = ColorFilter.tint(Danger),
                        alpha = blink,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (showBasic) {
                    Text(
                        ReviewFormat.basicLine(photo.details).ifEmpty { "Sin datos de la foto" },
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0x99000000))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

/** Tira de las tomas de una serie, con su dark frame al final. */
@Composable
private fun SeriesStrip(entry: PhotoEntry, selected: Int, onSelect: (Int) -> Unit) {
    val context = LocalContext.current
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(entry.all, key = { _, f -> f.id }) { i, f ->
            val accent = Accent
            val thumb by produceState<ImageBitmap?>(null, f.id) {
                value = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.loadThumbnail(f.uri(), Size(144, 144), null).asImageBitmap() }.getOrNull()
                }
            }
            val isSelected = i == selected
            val label = shotLabel(f, entry.kind)
            Column(
                Modifier
                    .clickable(role = Role.Button) { onSelect(i) }
                    .semantics { contentDescription = "Foto $label" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF2A2A2A))
                        .border(if (isSelected) 2.dp else 0.dp, if (isSelected) accent else Color.Transparent, RoundedCornerShape(8.dp)),
                ) {
                    thumb?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
                Text(
                    label,
                    color = if (isSelected) accent else Dim,
                    fontSize = 11.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

/** INFO completa: histograma del RAW por canal, quemado por canal y datos de la toma. */
@Composable
private fun FullInfo(photo: LoadedPhoto) {
    val stats = photo.stats
    val d = photo.details
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ChannelHistogram(stats.channels, Modifier.weight(1f).height(72.dp))
            Column(Modifier.width(84.dp)) {
                Text("Quemado", color = Dim, fontSize = 12.sp)
                for (c in 0 until 3) {
                    val f = stats.clippedByChannel[c]
                    Row {
                        Text(listOf("R", "G", "B")[c] + " ", color = ChannelColors[c], fontSize = 12.sp)
                        Text(ReviewFormat.percent(f), color = if (f > 0.0005f) DangerText else Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
        val rows = listOf(
            "Exposición" to ReviewFormat.shutter(d),
            "ISO" to d.iso?.toString(),
            (if (d.bracketOffset != null) "Desplazamiento" else "Compensación") to ReviewFormat.ev(d),
            "Objetivo" to ReviewFormat.lens(d),
            "Luz medida" to d.metering?.let { tag -> MeteringMode.entries.firstOrNull { it.tag == tag }?.label ?: tag },
            "Foco" to ReviewFormat.focus(d),
            "En negro" to ReviewFormat.percent(stats.shadowFraction),
            (if (stats.headroomEv != null) "Hasta quemar" else "Quemado") to
                (ReviewFormat.headroom(stats) ?: ReviewFormat.percent(stats.clippedFraction)),
            "Fecha" to ReviewFormat.date(d),
            "GPS" to if (d.hasGps) "sí" else "no",
        )
        for (pair in rows.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for ((label, value) in pair) {
                    Row(Modifier.weight(1f)) {
                        Text("$label ", color = Dim, fontSize = 13.sp, maxLines = 1)
                        Text(value ?: "—", color = Color.White, fontSize = 13.sp, maxLines = 1)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Tres curvas, una por canal, en EV por debajo de la saturación (como el del visor). */
@Composable
private fun ChannelHistogram(channels: Array<IntArray>, modifier: Modifier) {
    Canvas(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF121416))
            .semantics { contentDescription = "Histograma del RAW por canal" },
    ) {
        val span = RawAnalyzer.EV_SPAN.toInt()
        for (ev in 1 until span) {
            val x = size.width * (1f - ev / RawRender.EV_SPAN)
            drawLine(if (ev % 2 == 0) Color(0x44FFFFFF) else Color(0x1FFFFFFF), Offset(x, 0f), Offset(x, size.height), 1f)
        }
        val curves = channels.map { smooth(it) }
        var peak = 1f
        for (c in curves) for (v in c) if (v > peak) peak = v
        val bins = channels[0].size
        for ((ci, curve) in curves.withIndex()) {
            val p = Path()
            for (b in 0 until bins) {
                val x = size.width * (b + 0.5f) / bins
                val y = size.height * (1f - kotlin.math.sqrt(curve[b] / peak))
                if (b == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            drawPath(p, ChannelColors[ci], style = Stroke(width = 1.6.dp.toPx()))
        }
    }
}

private fun smooth(values: IntArray): FloatArray = FloatArray(values.size) { i ->
    val a = values[(i - 1).coerceAtLeast(0)]
    val b = values[i]
    val c = values[(i + 1).coerceAtMost(values.size - 1)]
    (a + 2f * b + c) / 4f
}

/** Confirmación del borrado: una toma, la serie entera o la foto con su dark frame. */
@Composable
private fun DeleteSheet(entry: PhotoEntry, shown: PhotoFile, onCancel: () -> Unit, onConfirm: (List<PhotoFile>) -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onCancel)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .pointerInput(Unit) { detectTapGestures { onCancel() } },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val all = entry.all
            val totalMb = ReviewFormat.megabytes(all.sumOf { it.size })
            val series = entry.photos.size > 1
            when {
                series -> {
                    Text("¿Qué quieres borrar?", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    val darkNote = if (entry.dark != null) " y la del objetivo tapado" else ""
                    Text("${entry.photos.size} fotos$darkNote ($totalMb).", color = Dim, fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("Esta foto", Modifier.weight(1f).fillMaxHeight()) { onConfirm(listOf(shown)) }
                        ActionButton("Todas", Modifier.weight(1f).fillMaxHeight(), danger = true) { onConfirm(all) }
                    }
                }
                entry.dark != null && shown != entry.dark -> {
                    Text("¿Borrar esta foto?", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Tiene otra con el objetivo tapado ($totalMb en total).", color = Dim, fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("Solo esta", Modifier.weight(1f).fillMaxHeight()) { onConfirm(listOf(shown)) }
                        ActionButton("Las dos", Modifier.weight(1f).fillMaxHeight(), danger = true) { onConfirm(all) }
                    }
                }
                else -> {
                    val what = if (shown.name.endsWith("_dark.dng")) "la foto con el objetivo tapado" else "esta foto"
                    Text("¿Borrar $what?", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("${shown.name} (${ReviewFormat.megabytes(shown.size)}).", color = Dim, fontSize = 13.sp, maxLines = 1)
                    ActionButton("Borrar", Modifier.fillMaxWidth().height(44.dp), danger = true) { onConfirm(listOf(shown)) }
                }
            }
            ActionButton("Cancelar", Modifier.fillMaxWidth().height(44.dp), plain = true, onClick = onCancel)
        }
    }
}

/**
 * Botón de Material 3: tonal con el color dinámico ([selected]), de
 * contorno ([outlined]) o de texto ([plain]); el de borrar, en rojo.
 */
@Composable
private fun ActionButton(
    text: String,
    modifier: Modifier,
    selected: Boolean = false,
    danger: Boolean = false,
    plain: Boolean = false,
    outlined: Boolean = false,
    glyph: Glyph? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val background = when {
        plain || outlined -> Color.Transparent
        selected -> AccentContainer
        danger -> Color(0x33E5484D)
        else -> Color(0x1FFFFFFF)
    }
    val fg = when {
        danger -> DangerText
        selected -> OnAccentContainer
        plain -> Accent
        else -> Color.White
    }
    Row(
        modifier
            .clip(shape)
            .background(background)
            .border(1.dp, if (outlined) Color(0x4DFFFFFF) else Color.Transparent, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        glyph?.let { GlyphIcon(it, fg, 18.dp) }
        Text(text, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
