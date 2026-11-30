package com.jimenezgarciaca.rawcam.diag

import android.annotation.SuppressLint
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Hilo propio para los callbacks de cámara y de ImageReader. */
class CameraThread : AutoCloseable {
    private val thread = HandlerThread("rawcam-camera").apply { start() }
    val handler = Handler(thread.looper)
    val executor = Executor { handler.post(it) }

    override fun close() {
        thread.quitSafely()
    }
}

@SuppressLint("MissingPermission")
suspend fun CameraManager.open(id: String, handler: Handler): CameraDevice =
    suspendCancellableCoroutine { cont ->
        try {
            openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (cont.isActive) cont.resume(device) else device.close()
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("cámara desconectada"))
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("error al abrir la cámara ($error)"))
                }
            }, handler)
        } catch (e: CameraAccessException) {
            cont.resumeWithException(e)
        }
    }

suspend fun CameraDevice.createSession(
    outputs: List<OutputConfiguration>,
    executor: Executor,
): CameraCaptureSession = suspendCancellableCoroutine { cont ->
    val config = SessionConfiguration(
        SessionConfiguration.SESSION_REGULAR,
        outputs,
        executor,
        object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (cont.isActive) cont.resume(session) else session.close()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                if (cont.isActive) cont.resumeWithException(IllegalStateException("la sesión no se pudo configurar"))
            }
        },
    )
    createCaptureSession(config)
}

/**
 * Pregunta al HAL si admite una combinación de streams sin crear la sesión.
 * Devuelve null si el dispositivo no permite la consulta.
 */
fun CameraDevice.querySupported(outputs: List<OutputConfiguration>, executor: Executor): Boolean? {
    val config = SessionConfiguration(
        SessionConfiguration.SESSION_REGULAR,
        outputs,
        executor,
        object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {}
            override fun onConfigureFailed(session: CameraCaptureSession) {}
        },
    )
    return try {
        isSessionConfigurationSupported(config)
    } catch (e: UnsupportedOperationException) {
        null
    } catch (e: IllegalArgumentException) {
        false
    }
}
