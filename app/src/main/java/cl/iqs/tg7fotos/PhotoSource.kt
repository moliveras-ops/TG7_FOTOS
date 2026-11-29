package cl.iqs.tg7fotos

import java.io.OutputStream

/** Foto guardada en la tarjeta de la cámara. */
data class CamPhoto(
    val dir: String,
    val name: String,
    val size: Long,
    val timestamp: Long,
    /** Identificador MTP (solo modo cable). */
    val handle: Int = 0
) {
    /** Ruta en la cámara por Wi-Fi, p. ej. /DCIM/100OLYMP/P1270001.JPG */
    val path: String get() = "$dir/$name"
    /** Clave igual por Wi-Fi y por cable, para marcar las ya guardadas. */
    val key: String get() = "$name#$size"
}

/** Origen de las fotos: la cámara por Wi-Fi o por cable USB. */
interface PhotoSource {
    /** "Wi-Fi" o "Cable USB" */
    val label: String
    /** Si la cámara puede entregar fotos reducidas. */
    val supportsResize: Boolean

    suspend fun model(): String
    suspend fun list(): List<CamPhoto>
    suspend fun thumbnail(p: CamPhoto): ByteArray?
    /** maxPx = 0 descarga la foto original. */
    suspend fun download(p: CamPhoto, maxPx: Int, out: OutputStream)
    fun close() {}
    /** Diagnóstico de tiempos desde el último reinicio (vacío si no aplica). */
    fun diagReset() {}
    fun diag(): String = ""
}
