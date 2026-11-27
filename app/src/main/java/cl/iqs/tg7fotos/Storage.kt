package cl.iqs.tg7fotos

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

/** Guarda las fotos en la galería: Imágenes/TG7/Planta/Equipo/Pared/Singularidad/ */
object Storage {

    private const val ROOT = "Pictures/TG7"

    fun clean(s: String): String =
        s.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Sin_nombre" }

    fun relativePath(parts: List<String>): String =
        ROOT + "/" + parts.joinToString("/") { clean(it) } + "/"

    suspend fun save(ctx: Context, relPath: String, fileName: String, writer: suspend (OutputStream) -> Unit) {
        withContext(Dispatchers.IO) {
            val resolver = ctx.contentResolver
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: throw IOException("no se pudo crear el archivo")
            try {
                val out = resolver.openOutputStream(uri) ?: throw IOException("no se pudo abrir el archivo")
                out.use { writer(it) }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }
}
