package com.jimenezgarciaca.rawcam.review

import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import java.io.Closeable

/** Fichero de RAWcam tal como lo da MediaStore. */
data class PhotoFile(
    val id: Long,
    val name: String,
    /** Ruta relativa de MediaStore, p. ej. "Pictures/RAWcam/Serie_20261212_101500/". */
    val relativePath: String,
    val dateAdded: Long,
    val size: Long,
)

enum class EntryKind { SINGLE, BRACKET, STACK, OTHER }

/**
 * Una entrada de la revisión: una foto suelta o una serie, con su dark
 * frame si lo tiene. Las tomas van en el orden en que se hicieron.
 */
data class PhotoEntry(
    val kind: EntryKind,
    val photos: List<PhotoFile>,
    val dark: PhotoFile?,
    /** Carpeta de la serie (nula en las fotos sueltas). */
    val folder: String?,
) {
    val newest: Long get() = (photos + listOfNotNull(dark)).maxOf { it.dateAdded }
    val all: List<PhotoFile> get() = photos + listOfNotNull(dark)
}

/** Agrupa los ficheros de RAWcam en entradas, de la más reciente a la más antigua. */
fun groupPhotos(files: List<PhotoFile>, root: String = ROOT): List<PhotoEntry> {
    val base = root.trimEnd('/') + "/"
    val entries = mutableListOf<PhotoEntry>()
    val byFolder = files.groupBy { f ->
        val rel = f.relativePath.trimEnd('/') + "/"
        if (rel.startsWith(base)) rel.removePrefix(base).trimEnd('/') else ""
    }
    for ((folder, list) in byFolder) {
        val (darks, shots) = list.partition { it.name.endsWith(DARK_SUFFIX) }
        if (folder.isEmpty()) {
            // Fotos sueltas: el dark frame se llama como su foto, con "_dark".
            val darkByBase = darks.associateBy { it.name.removeSuffix(DARK_SUFFIX) + ".dng" }.toMutableMap()
            for (shot in shots) entries += PhotoEntry(EntryKind.SINGLE, listOf(shot), darkByBase.remove(shot.name), null)
            for (orphan in darkByBase.values) entries += PhotoEntry(EntryKind.SINGLE, listOf(orphan), null, null)
        } else {
            val kind = when {
                folder.startsWith("Serie_") -> EntryKind.BRACKET
                folder.startsWith("Rafaga_") -> EntryKind.STACK
                else -> EntryKind.OTHER
            }
            val ordered = shots.sortedWith(compareBy<PhotoFile>({ shotIndex(it.name) ?: Int.MAX_VALUE }, { it.name }))
            if (ordered.isEmpty()) {
                for (d in darks) entries += PhotoEntry(kind, listOf(d), null, folder)
            } else {
                entries += PhotoEntry(kind, ordered, darks.firstOrNull(), folder)
            }
        }
    }
    return entries.sortedByDescending { it.newest }
}

/** Etiqueta corta de una toma en la tira de una serie: "−1" en un horquillado, "3" en una ráfaga, "dark". */
fun shotLabel(file: PhotoFile, kind: EntryKind): String {
    if (file.name.endsWith(DARK_SUFFIX)) return "dark"
    if (kind == EntryKind.BRACKET) {
        Regex("_\\d+_([^._]*)EV\\.dng$").find(file.name)?.let { return it.groupValues[1].replace('-', '−') }
    }
    return shotIndex(file.name)?.toString() ?: file.name.removeSuffix(".dng").takeLast(4)
}

/** Número de toma en los nombres de serie: "RAWcam_<fecha>_<hora>_<n>[_<EV>].dng". */
internal fun shotIndex(name: String): Int? =
    Regex("^RAWcam_\\d{8}_\\d{6}_(\\d+)(?:_[^.]*)?\\.dng$").find(name)?.groupValues?.get(1)?.toIntOrNull()

const val DARK_SUFFIX = "_dark.dng"
val ROOT: String = Environment.DIRECTORY_PICTURES + "/RAWcam"

private val collection: Uri get() = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

fun PhotoFile.uri(): Uri = ContentUris.withAppendedId(collection, id)

/**
 * Lista los DNG de RAWcam. Sin permiso de lectura de imágenes, MediaStore
 * solo devuelve los que ha creado esta instalación de la app.
 */
fun queryPhotos(context: Context): List<PhotoFile> {
    val out = mutableListOf<PhotoFile>()
    context.contentResolver.query(
        collection,
        arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
        ),
        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
        arrayOf("$ROOT/%", "%.dng"),
        "${MediaStore.Images.Media.DATE_ADDED} DESC",
    )?.use { c ->
        while (c.moveToNext()) {
            out += PhotoFile(
                id = c.getLong(0),
                name = c.getString(1) ?: continue,
                relativePath = c.getString(2) ?: continue,
                dateAdded = c.getLong(3),
                size = c.getLong(4),
            )
        }
    }
    return out
}

/**
 * Borra fotos. Las que ha creado esta instalación se borran sin preguntar;
 * para el resto devuelve la petición del sistema, que pide confirmación.
 */
fun deletePhotos(context: Context, files: List<PhotoFile>): IntentSender? = deleteUris(context, files.map { it.uri() })

/** Como [deletePhotos], con las direcciones de MediaStore. */
fun deleteUris(context: Context, uris: List<Uri>): IntentSender? {
    val resolver = context.contentResolver
    val pending = mutableListOf<Uri>()
    for (uri in uris) {
        try {
            resolver.delete(uri, null, null)
        } catch (e: SecurityException) {
            pending += uri
        }
    }
    return if (pending.isEmpty()) null else MediaStore.createDeleteRequest(resolver, pending).intentSender
}

/** Fichero abierto para leer con acceso aleatorio. */
class FdSource private constructor(private val pfd: ParcelFileDescriptor) : ByteSource, Closeable {
    override val size: Long = pfd.statSize

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset + length > size) throw DngException("lectura fuera del fichero")
        val buf = ByteArray(length)
        var done = 0
        while (done < length) {
            val n = Os.pread(pfd.fileDescriptor, buf, done, length - done, offset + done)
            if (n <= 0) throw DngException("DNG truncado")
            done += n
        }
        return buf
    }

    override fun close() = pfd.close()

    companion object {
        fun open(context: Context, uri: Uri): FdSource =
            FdSource(context.contentResolver.openFileDescriptor(uri, "r") ?: throw DngException("no se pudo abrir la foto"))
    }
}
