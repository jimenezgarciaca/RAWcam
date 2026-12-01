package com.jimenezgarciaca.rawcam.diag

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.FileDescriptor
import java.io.FilterOutputStream
import java.io.OutputStream

private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    var count = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        count += len
    }
}

data class SavedFile(val uri: Uri, val bytes: Long, val relativePath: String)

private fun insertAndWrite(
    context: Context,
    collection: Uri,
    relativePath: String,
    name: String,
    mime: String,
    patch: ((FileDescriptor) -> Unit)? = null,
    write: (OutputStream) -> Unit,
): SavedFile {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values)
        ?: throw IllegalStateException("MediaStore no creó el fichero $name")
    try {
        var bytes = 0L
        resolver.openOutputStream(uri)?.use { raw ->
            val counting = CountingOutputStream(raw.buffered(1 shl 20))
            write(counting)
            counting.flush()
            bytes = counting.count
        } ?: throw IllegalStateException("No se pudo abrir $name para escribir")
        // Retoque posterior con acceso aleatorio (p. ej. añadir XMP al DNG), antes de publicarlo.
        if (patch != null) {
            resolver.openFileDescriptor(uri, "rw")?.use { pfd -> patch(pfd.fileDescriptor) }
                ?: throw IllegalStateException("No se pudo reabrir $name")
            bytes = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: bytes
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return SavedFile(uri, bytes, "$relativePath/$name")
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
}

/** Guarda una imagen en Imágenes/RAWcam. */
fun saveImage(context: Context, name: String, mime: String, write: (OutputStream) -> Unit): SavedFile =
    insertAndWrite(
        context,
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        Environment.DIRECTORY_PICTURES + "/RAWcam",
        name,
        mime,
        write = write,
    )

/**
 * Guarda un DNG en Imágenes/RAWcam o en una subcarpeta suya ([subfolder]).
 * [patch] recibe el fichero ya escrito para retocarlo antes de publicarlo.
 */
fun saveDngIn(
    context: Context,
    subfolder: String?,
    name: String,
    patch: ((FileDescriptor) -> Unit)?,
    write: (OutputStream) -> Unit,
): SavedFile =
    insertAndWrite(
        context,
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        Environment.DIRECTORY_PICTURES + "/RAWcam" + (subfolder?.let { "/$it" } ?: ""),
        name,
        "image/x-adobe-dng",
        patch,
        write,
    )

/** Guarda un DNG en Imágenes/RAWcam. */
fun saveDng(context: Context, name: String, write: (OutputStream) -> Unit): SavedFile =
    saveImage(context, name, "image/x-adobe-dng", write)

/** Guarda el informe en Descargas/RAWcam. */
fun saveReport(context: Context, name: String, text: String): SavedFile =
    insertAndWrite(
        context,
        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
        Environment.DIRECTORY_DOWNLOADS + "/RAWcam",
        name,
        "text/markdown",
    ) { it.write(text.toByteArray(Charsets.UTF_8)) }
