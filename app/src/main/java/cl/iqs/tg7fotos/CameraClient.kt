package cl.iqs.tg7fotos

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.atomic.AtomicLong

/**
 * Cámara Olympus / OM System (TG-5, TG-6, TG-7…) por Wi-Fi, con el teléfono
 * conectado a la red privada de la cámara. La cámara atiende una petición a la vez.
 */
class CameraClient(private val network: Network) : PhotoSource {

    companion object {
        const val HOST = "192.168.0.10"
    }

    override val label = "Wi-Fi"
    override val supportsResize = true

    private val mutex = Mutex()

    // Diagnóstico: cuánto tarda la cámara en responder vs. cuánto en entregar los datos
    private val dCount = AtomicLong()
    private val dWaitMs = AtomicLong()
    private val dBodyMs = AtomicLong()

    override fun diagReset() { dCount.set(0); dWaitMs.set(0); dBodyMs.set(0) }
    override fun diag(): String {
        val n = dCount.get()
        if (n == 0L) return ""
        return String.format(java.util.Locale.US, "cámara tarda %.1f s en responder por foto, %.1f s en entregarla",
            dWaitMs.get() / 1000.0 / n, dBodyMs.get() / 1000.0 / n)
    }

    private suspend fun <T> request(path: String, readTimeoutMs: Int = 10_000, block: (HttpURLConnection) -> T): T =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val conn = network.openConnection(URL("http://$HOST/$path")) as HttpURLConnection
                conn.connectTimeout = 5_000
                conn.readTimeout = readTimeoutMs
                conn.setRequestProperty("User-Agent", "OI.Share v2")
                conn.setRequestProperty("Host", HOST)
                // Sin disconnect(): la conexión se reutiliza (keep-alive) entre fotos
                val t0 = System.nanoTime()
                val code = conn.responseCode
                val t1 = System.nanoTime()
                if (code != 200) {
                    runCatching { conn.errorStream?.close() }
                    throw IOException("la cámara respondió $code")
                }
                val r = block(conn)
                dCount.incrementAndGet()
                dWaitMs.addAndGet((t1 - t0) / 1_000_000)
                dBodyMs.addAndGet((System.nanoTime() - t1) / 1_000_000)
                r
            }
        }

    private suspend fun text(path: String): String =
        request(path) { c -> c.inputStream.bufferedReader().use { it.readText() } }

    /** Modelo de la cámara; además la deja en modo reproducción. */
    override suspend fun model(): String {
        val xml = text("get_caminfo.cgi")
        runCatching { text("switch_cammode.cgi?mode=play") }
        return Regex("<model>(.*?)</model>").find(xml)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: "Cámara Olympus"
    }

    override suspend fun list(): List<CamPhoto> {
        val out = mutableListOf<CamPhoto>()
        val dirs = parse(text("get_imglist.cgi?DIR=/DCIM")).filter { it.isDir }
        for (d in dirs) {
            parse(text("get_imglist.cgi?DIR=${d.dir}/${d.name}"))
                .filter { !it.isDir && it.name.endsWith(".JPG", ignoreCase = true) }
                .forEach { out += CamPhoto(it.dir, it.name, it.size, it.timestamp) }
        }
        return out.sortedByDescending { it.timestamp }
    }

    override suspend fun thumbnail(p: CamPhoto): ByteArray =
        request("get_thumbnail.cgi?DIR=${p.path}") { c -> c.inputStream.use { it.readBytes() } }

    override suspend fun download(p: CamPhoto, maxPx: Int, out: OutputStream) {
        val path = if (maxPx > 0) "get_resizeimg.cgi?DIR=${p.path}&size=$maxPx" else p.path.removePrefix("/")
        request(path, readTimeoutMs = 60_000) { c ->
            c.inputStream.use { it.copyTo(out, 64 * 1024) }
        }
    }

    // ---------- formato de get_imglist: dir,nombre,tamaño,atributo,fecha,hora ----------
    private data class Entry(val dir: String, val name: String, val size: Long, val attr: Int, val timestamp: Long) {
        val isDir: Boolean get() = attr and 0x10 != 0
    }

    private fun parse(body: String): List<Entry> = body.lineSequence().mapNotNull { line ->
        val p = line.trim().split(",")
        if (p.size < 6) return@mapNotNull null
        Entry(
            dir = p[0],
            name = p[1],
            size = p[2].toLongOrNull() ?: 0L,
            attr = p[3].toIntOrNull() ?: 0,
            timestamp = fatToMillis(p[4].toIntOrNull() ?: 0, p[5].toIntOrNull() ?: 0)
        )
    }.toList()

    /** Fecha y hora en formato FAT (como las guarda la tarjeta SD). */
    private fun fatToMillis(date: Int, time: Int): Long {
        if (date == 0) return 0L
        return Calendar.getInstance().apply {
            clear()
            set(
                1980 + (date shr 9),
                ((date shr 5) and 0x0F) - 1,
                date and 0x1F,
                time shr 11,
                (time shr 5) and 0x3F,
                (time and 0x1F) * 2
            )
        }.timeInMillis
    }
}
