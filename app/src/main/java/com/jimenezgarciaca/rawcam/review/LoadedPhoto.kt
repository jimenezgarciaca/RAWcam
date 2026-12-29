package com.jimenezgarciaca.rawcam.review

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.jimenezgarciaca.rawcam.camera.RawStats
import java.nio.ByteBuffer

/** Foto lista para la revisión: imagen, máscara de quemado, estadísticas y datos. */
class LoadedPhoto(
    val uri: Uri,
    val info: DngInfo,
    val details: PhotoDetails,
    val stats: PhotoStats,
    val image: ImageBitmap,
    /** Máscara ALPHA_8: opaca donde hay quemado. Nula si no hay ninguno. */
    val clipMask: ImageBitmap?,
)

/** Lee y revela un DNG de RAWcam. Bloqueante: llamar fuera del hilo principal. */
fun loadPhoto(context: Context, uri: Uri): LoadedPhoto {
    FdSource.open(context, uri).use { src ->
        val info = DngInfo.parse(src)
        val rendered = RawRender.render(info, src)
        val image = Bitmap.createBitmap(rendered.pixels, rendered.width, rendered.height, Bitmap.Config.ARGB_8888)
        val mask = if (rendered.stats.clippedFraction > 0f) maskBitmap(rendered) else null
        return LoadedPhoto(
            uri = uri,
            info = info,
            details = PhotoDetailsParser.parse(info),
            stats = rendered.stats,
            image = image.asImageBitmap(),
            clipMask = mask?.asImageBitmap(),
        )
    }
}

/** Recorte a resolución completa; bloqueante. */
fun loadCrop(context: Context, photo: LoadedPhoto, u: Float, v: Float, width: Int, height: Int): ImageBitmap {
    FdSource.open(context, photo.uri).use { src ->
        val crop = RawRender.renderCrop(photo.info, src, u, v, width, height)
        return Bitmap.createBitmap(crop.pixels, crop.width, crop.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

private fun maskBitmap(r: RenderedPhoto): Bitmap {
    val bmp = Bitmap.createBitmap(r.width, r.height, Bitmap.Config.ALPHA_8)
    val stride = bmp.rowBytes
    // Las filas de un ALPHA_8 pueden ir alineadas: se copia fila a fila si hace falta.
    val data = if (stride == r.width) r.clipMask else {
        ByteArray(stride * r.height).also { out ->
            for (y in 0 until r.height) System.arraycopy(r.clipMask, y * r.width, out, y * stride, r.width)
        }
    }
    bmp.copyPixelsFromBuffer(ByteBuffer.wrap(data))
    return bmp
}

/** Las estadísticas de la foto con la forma de las del visor, para su histograma. */
fun PhotoStats.asRawStats(): RawStats = RawStats(
    histogram = combined,
    clippedFraction = clippedFraction,
    shadowFraction = shadowFraction,
    headroomEv = headroomEv,
    meanFraction = 0f,
    clipMask = BooleanArray(0),
    maskWidth = 0,
    maskHeight = 0,
    timestamp = 0L,
    lumGrid = FloatArray(0),
    lumWidth = 0,
    lumHeight = 0,
)
