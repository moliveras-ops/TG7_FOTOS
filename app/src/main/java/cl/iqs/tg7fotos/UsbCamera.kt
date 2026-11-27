package cl.iqs.tg7fotos

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.mtp.MtpConstants
import android.mtp.MtpDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

/** Cámara conectada por cable USB al teléfono, en modo MTP/PTP. */
class UsbCamera private constructor(private val mtp: MtpDevice, private val fallbackName: String) : PhotoSource {

    companion object {
        /** Busca una cámara (interfaz de clase "imagen fija") entre los USB conectados. */
        fun find(um: UsbManager): UsbDevice? = um.deviceList.values.firstOrNull { isCamera(it) }

        fun isCamera(d: UsbDevice): Boolean =
            d.deviceClass == UsbConstants.USB_CLASS_STILL_IMAGE ||
                (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }

        /** Bloqueante: llamar fuera del hilo principal. */
        fun open(um: UsbManager, d: UsbDevice): UsbCamera {
            val conn = um.openDevice(d) ?: throw IOException("no se pudo abrir el USB")
            val mtp = MtpDevice(d)
            if (!mtp.open(conn)) {
                conn.close()
                throw IOException("la cámara no respondió. En la TG-7 elige el modo MTP")
            }
            return UsbCamera(mtp, d.productName ?: "Cámara USB")
        }
    }

    override val label = "Cable USB"
    /** Por cable la foto llega siempre en tamaño original (ya es rápido). */
    override val supportsResize = false

    private val mutex = Mutex()

    private suspend fun <T> io(block: () -> T): T =
        mutex.withLock { withContext(Dispatchers.IO) { block() } }

    override suspend fun model(): String = io { mtp.deviceInfo?.model?.takeIf { it.isNotBlank() } ?: fallbackName }

    override suspend fun list(): List<CamPhoto> = io {
        val out = mutableListOf<CamPhoto>()
        for (storage in mtp.storageIds ?: IntArray(0)) {
            // Primero se piden todos los JPG de una vez; si la cámara no lo admite, se recorren las carpetas
            var handles = mtp.getObjectHandles(storage, MtpConstants.FORMAT_EXIF_JPEG, 0) ?: IntArray(0)
            if (handles.isEmpty()) handles = walk(storage, -1, 0) // -1 = 0xFFFFFFFF, raíz
            for (h in handles) {
                val info = mtp.getObjectInfo(h) ?: continue
                if (!info.name.endsWith(".JPG", ignoreCase = true)) continue
                out += CamPhoto("", info.name, info.compressedSizeLong, info.dateCreated, h)
            }
        }
        out.sortedByDescending { it.timestamp }
    }

    private fun walk(storage: Int, parent: Int, depth: Int): IntArray {
        if (depth > 4) return IntArray(0)
        val res = mutableListOf<Int>()
        for (h in mtp.getObjectHandles(storage, 0, parent) ?: IntArray(0)) {
            val info = mtp.getObjectInfo(h) ?: continue
            when (info.format) {
                MtpConstants.FORMAT_ASSOCIATION -> res += walk(storage, h, depth + 1).toList()
                MtpConstants.FORMAT_EXIF_JPEG -> res += h
            }
        }
        return res.toIntArray()
    }

    override suspend fun thumbnail(p: CamPhoto): ByteArray? = io { mtp.getThumbnail(p.handle) }

    override suspend fun download(p: CamPhoto, maxPx: Int, out: OutputStream) = io {
        val buf = ByteArray(1024 * 1024)
        var offset = 0L
        val partialOk = runCatching {
            while (offset < p.size) {
                val n = mtp.getPartialObject(p.handle, offset, buf.size.toLong(), buf)
                if (n <= 0) break
                out.write(buf, 0, n.toInt())
                offset += n
            }
        }.isSuccess
        if (!partialOk && offset == 0L) {
            // Algunas cámaras no aceptan lectura por partes: se pide la foto completa
            val all = mtp.getObject(p.handle, p.size.toInt()) ?: throw IOException("no se pudo leer ${p.name}")
            out.write(all)
            offset = all.size.toLong()
        }
        if (offset < p.size) throw IOException("transferencia incompleta de ${p.name}")
        Unit
    }

    override fun close() {
        runCatching { mtp.close() }
    }
}
