package com.jimenezgarciaca.rawcam.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.camera2.CameraCharacteristics
import android.util.Range
import android.util.Rational
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.jimenezgarciaca.rawcam.camera.Frames
import com.jimenezgarciaca.rawcam.camera.Lens
import com.jimenezgarciaca.rawcam.camera.RawStats
import com.jimenezgarciaca.rawcam.camera.Readout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import java.io.File
import kotlin.math.exp

/**
 * Dibuja la pantalla de la cámara con una imagen inventada y prueba que la
 * rueda cambia el valor elegido. Con RAWCAM_CAPTURAS guarda lo dibujado.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PORTRAIT)
class CameraScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val state = CameraUiState().apply {
        lenses = listOf(lens("3", "0.5x", 13), lens("2", "1x", 24), lens("4", "2x", 49), lens("1", "Frontal", 24, front = true))
        lensId = "2"
        hasPermission = true
        readout = Readout(16_666_666L, 250, 0.83f, null, null)
        planned = 16_666_666L to 250
        focusPoint = 0.5f to 0.5f
        stats = stats()
    }

    private fun show() {
        val a = state
        val actions = CameraActions(
            onShutter = {}, onSettings = { a.settings = it }, onLens = { a.lensId = it }, onToggleFront = { a.lensId = "1" },
            onTapFocus = { _, _ -> }, onLockFocus = { _, _ -> }, onResetFocus = {},
            onFrames = { a.frames = it }, onTimer = { a.timer = it }, onHdrStep = { a.hdrStepThirds = it },
            onDarkFrame = { a.darkFrame = it }, onHistogram = { a.showHistogram = it },
            onGrid = {}, onLevel = {}, onDiagnostics = {}, onPeaking = {}, onClipping = {}, onSilent = {}, onAuthor = {},
            onSaveLocation = {}, onOpenLast = {}, onOpenLastWith = {}, onMagnify = {}, onShutterHold = {}, onShutterRelease = {},
            onCropFrame = {}, onSkipDark = {}, onNightMode = {}, onRequestPermission = {}, onReviewRepeat = {}, onReviewOpen = {},
            onReviewDismiss = {}, onReviewSeconds = {},
        )
        rule.setContent {
            // Con la letra del sistema ampliada, que es donde los textos se cortaban.
            val big = Density(LocalDensity.current.density, 1.3f)
            CompositionLocalProvider(LocalDensity provides big) {
                MaterialTheme(colorScheme = darkColorScheme()) { CameraScreen(state, Scene(rule.activity), actions) }
            }
        }
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        val dir = System.getenv("RAWCAM_CAPTURAS") ?: return
        rule.runOnUiThread {
            val view = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            File(dir).mkdirs()
            File(dir, "$name.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        }
    }

    @Test
    fun `en vertical, la rueda cambia el valor elegido`() {
        show()
        capture("v1")
        rule.onNodeWithText("Velocidad").performClick()
        rule.onNode(hasContentDescription("Velocidad")).performTouchInput { swipeLeft() }
        assertFalse(state.settings.shutterAuto)
        rule.runOnIdle { state.meterEv = -1.7; state.settings = state.settings.copy(shutterAuto = true) }
        rule.onNodeWithText("ISO").performClick()
        rule.runOnIdle { state.settings = state.settings.copy(isoAuto = false, iso = 21); state.planned = 198_000_000L to 21 }
        capture("v2")
        rule.onNodeWithText("Fotos").performClick()
        rule.runOnIdle { state.frames = Frames.HDR3 }
        capture("v3")
        rule.onNodeWithText("Brillo").performClick()
        rule.runOnIdle { state.settings = state.settings.copy(shutterAuto = false, exposureNs = 500_000_000L); state.meterEv = 2.6 }
        capture("v4")
        rule.onNodeWithText("Foco").performClick()
        rule.runOnIdle { state.settings = state.settings.copy(focusAuto = false, focusDiopters = 2f); state.frames = Frames.SAME8 }
        rule.onNodeWithText("Lupa").assertIsDisplayed()
        capture("v5")
        rule.onNodeWithText("Espera").performClick()
        rule.runOnIdle { state.showHistogram = false; state.timer = 10; state.message = "Fotos guardadas en RAWcam/Serie" }
        capture("v6")
        rule.onNodeWithContentDescription("Mostrar el histograma").performClick()
        assertEquals(true, state.showHistogram)
        rule.runOnIdle { state.message = null; state.showSettings = true }
        capture("v7")
    }

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun `en horizontal, todo a la vista`() {
        state.displayRotation = 90
        show()
        capture("h1")
        rule.onNodeWithText("Fotos").performClick()
        rule.runOnIdle { state.frames = Frames.SAME4 }
        capture("h2")
        rule.onNodeWithText("Brillo").performClick()
        rule.runOnIdle { state.settings = state.settings.copy(shutterAuto = false, isoAuto = false, exposureNs = 500_000_000L); state.meterEv = 2.6 }
        capture("h3")
        rule.onNodeWithText("Espera").assertIsDisplayed()
        // La frase más larga y el valor más ancho.
        rule.runOnIdle {
            state.frames = Frames.HDR7
            state.settings = state.settings.copy(isoAuto = true, exposureNs = 125_000L)
            state.planned = 125_000L to 10666
            state.plannedDeviationEv = -1.5
        }
        rule.onNodeWithText("Velocidad").performClick()
        capture("h4")
    }
}

// Lo que queda en el Pixel 8 sin la cámara perforada ni la barra de tres botones.
private const val PORTRAIT = "w411dp-h816dp-port-hdpi"
private const val LANDSCAPE = "w816dp-h411dp-land-hdpi"

private fun lens(id: String, label: String, focal: Int, front: Boolean = false): Lens {
    val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
    val shadow = Shadow.extract<ShadowCameraCharacteristics>(chars)
    shadow.set(CameraCharacteristics.LENS_FACING, if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK)
    shadow.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
    shadow.set(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE, Range(26_000L, 16_000_000_000L))
    shadow.set(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE, Range(21, 10666))
    shadow.set(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY, 666)
    shadow.set(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE, 9.52f)
    shadow.set(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE, Range(-24, 24))
    shadow.set(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP, Rational(1, 6))
    return Lens(id, label, "0", id, chars, chars, focal)
}

private fun stats(): RawStats {
    val bins = 64
    val histogram = IntArray(bins) { i ->
        val x = i / bins.toDouble()
        (400 * exp(-((x - 0.4) * (x - 0.4)) / 0.02) + 700 * exp(-((x - 0.7) * (x - 0.7)) / 0.008)).toInt()
    }
    return RawStats(histogram, 0f, 0.004f, 1.4f, 0.1f, BooleanArray(4), 2, 2, 0L, FloatArray(4) { 0.1f }, 2, 2)
}

/** Paisaje dibujado: lo que en el móvil sería la imagen de la cámara. */
private class Scene(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) {
        val p = Paint()
        p.color = 0xFFE8EEF2.toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.color = 0xFF4C5E52.toInt()
        canvas.drawRect(0f, height * 0.6f, width.toFloat(), height.toFloat(), p)
    }
}
