package com.jimenezgarciaca.rawcam

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jimenezgarciaca.rawcam.diag.CameraTarget
import com.jimenezgarciaca.rawcam.diag.LiveTests
import com.jimenezgarciaca.rawcam.diag.Section
import com.jimenezgarciaca.rawcam.diag.describeCamera
import com.jimenezgarciaca.rawcam.diag.listTargets
import com.jimenezgarciaca.rawcam.diag.renderMarkdown
import com.jimenezgarciaca.rawcam.diag.saveReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) {
                    DiagnosticsScreen()
                }
            }
        }
    }
}

private fun deviceHeader(context: Context): List<String> {
    val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
    val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
    return listOf(
        "Fecha: $now",
        "Dispositivo: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
        "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), compilación ${Build.DISPLAY}",
        "RAWcam $version",
    )
}

@Composable
private fun DiagnosticsScreen() {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(Context.CAMERA_SERVICE) as CameraManager }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val scope = rememberCoroutineScope()

    var hasPermission by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }

    val targets: List<CameraTarget> = remember { runCatching { listTargets(manager) }.getOrDefault(emptyList()) }
    val header = remember { deviceHeader(context) }
    // Algunas claves (matrices de color, distancias de enfoque, distorsión)
    // vuelven nulas si se leen sin permiso de cámara: se releen al concederlo.
    val staticSections = remember(hasPermission) {
        if (!hasPermission) return@remember listOf(
            Section("Aviso", listOf("Sin permiso de cámara: faltan matrices de color, distancias de enfoque y otros datos protegidos")),
        )
        targets.map { t ->
            runCatching { describeCamera(manager, t) }
                .getOrElse { Section(t.label, listOf("Error al leer características: ${it.message}")) }
        }
    }
    var selected by remember { mutableStateOf(0) }
    var liveSections by remember { mutableStateOf<List<Section>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }

    val report = renderMarkdown(header, staticSections + liveSections)

    fun runTests(block: suspend (LiveTests) -> List<Section>) {
        val target = targets.getOrNull(selected) ?: return
        running = true
        scope.launch {
            try {
                val tests = LiveTests(context.applicationContext, manager, target) { msg ->
                    mainHandler.post { progress = msg }
                }
                val result = withContext(Dispatchers.Default) { block(tests) }
                liveSections = liveSections + result.map { Section("${target.label} — ${it.title}", it.lines) }
            } catch (e: Exception) {
                liveSections = liveSections + Section("${target.label} — error", listOf("${e.javaClass.simpleName}: ${e.message}"))
            } finally {
                running = false
                progress = ""
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("RAWcam · diagnóstico", style = MaterialTheme.typography.titleLarge)

        if (!hasPermission) {
            Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                Text("Conceder permiso de cámara")
            }
        }

        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            targets.forEachIndexed { i, t ->
                val label = t.physicalId?.let { "${t.logicalId}/$it" } ?: t.logicalId
                if (i == selected) {
                    Button(onClick = {}) { Text(label) }
                } else {
                    OutlinedButton(onClick = { selected = i }, enabled = !running) { Text(label) }
                }
            }
        }
        targets.getOrNull(selected)?.let { Text(it.label, style = MaterialTheme.typography.bodyMedium) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { runTests { it.runAll() } }, enabled = hasPermission && !running) {
                Text("Ejecutar pruebas")
            }
            Button(onClick = { runTests { listOf(it.captureDngSamples()) } }, enabled = hasPermission && !running) {
                Text("DNG de prueba")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "RAWcam — informe de diagnóstico")
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                context.startActivity(Intent.createChooser(send, "Compartir informe"))
            }) { Text("Compartir") }
            OutlinedButton(onClick = {
                scope.launch {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
                    val message = try {
                        val saved = withContext(Dispatchers.IO) { saveReport(context, "rawcam_diag_$stamp.md", report) }
                        "Guardado en ${saved.relativePath}"
                    } catch (e: Exception) {
                        "No se pudo guardar: ${e.message}"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }) { Text("Guardar .md") }
        }

        if (running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(progress, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(4.dp))
        SelectionContainer(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(report, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
        }
    }
}
