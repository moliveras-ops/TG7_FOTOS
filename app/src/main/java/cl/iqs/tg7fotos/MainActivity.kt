package cl.iqs.tg7fotos

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.LruCache
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class MainActivity : AppCompatActivity() {

    private companion object {
        const val K_PLANTA = "planta"
        const val K_EQUIPO = "equipo"
        const val K_PARED = "pared"
        const val ACTION_USB_PERMISSION = "cl.iqs.tg7fotos.USB_PERMISSION"
        val DEF_PLANTA = listOf("Arauco", "Constitución", "Nueva Aldea", "Valdivia", "Licancel")
        val DEF_EQUIPO = listOf("Caldera Recuperadora", "Caldera de Poder", "Horno de Cal")
        val DEF_PARED = listOf("Frontal", "Trasera", "Izquierda", "Derecha")
        val SIZE_LABELS = listOf("Original", "2048 px", "1920 px", "1600 px", "1024 px")
        val SIZE_PX = listOf(0, 2048, 1920, 1600, 1024)
    }

    private lateinit var prefs: Prefs
    private lateinit var cm: ConnectivityManager
    private lateinit var um: UsbManager
    @Volatile private var wifi: Network? = null
    private var source: PhotoSource? = null
    private var busy = false
    /** Mientras se guarda, las miniaturas esperan para no frenar la descarga. */
    private val saving = MutableStateFlow(false)
    private val thumbs = LruCache<String, Bitmap>(300)

    private lateinit var root: View
    private lateinit var tvStatus: TextView
    private lateinit var btnConnect: Button
    private lateinit var spPlanta: Spinner
    private lateinit var spEquipo: Spinner
    private lateinit var spPared: Spinner
    private lateinit var etSing: EditText
    private lateinit var tvPath: TextView
    private lateinit var tvCount: TextView
    private lateinit var progress: ProgressBar
    private lateinit var spSize: Spinner
    private lateinit var tvSize: TextView
    private lateinit var btnSave: Button
    private lateinit var adapter: PhotoAdapter

    // ---------------- Wi-Fi ----------------
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            wifi = network
            runOnUiThread { if (source == null) setStatus("Wi-Fi detectado. Toca Conectar.") }
        }

        override fun onLost(network: Network) {
            if (wifi == network) {
                wifi = null
                runOnUiThread {
                    if (source is CameraClient) disconnected("Se perdió el Wi-Fi de la cámara.")
                }
            }
        }
    }

    // ---------------- USB ----------------
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) connect()
                    else setStatus("Permiso USB rechazado.", true)
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val d = usbDeviceFrom(intent)
                    if (source is UsbCamera && (d == null || UsbCamera.isCamera(d))) {
                        disconnected("Cable desconectado.")
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        cm = getSystemService(ConnectivityManager::class.java)
        um = getSystemService(UsbManager::class.java)

        root = findViewById(R.id.root)
        tvStatus = findViewById(R.id.tvStatus)
        btnConnect = findViewById(R.id.btnConnect)
        spPlanta = findViewById(R.id.spPlanta)
        spEquipo = findViewById(R.id.spEquipo)
        spPared = findViewById(R.id.spPared)
        etSing = findViewById(R.id.etSing)
        tvPath = findViewById(R.id.tvPath)
        tvCount = findViewById(R.id.tvCount)
        progress = findViewById(R.id.progress)
        spSize = findViewById(R.id.spSize)
        tvSize = findViewById(R.id.tvSize)
        btnSave = findViewById(R.id.btnSave)

        tvStatus.text = "Conecta la TG-7 por cable (modo MTP) o por Wi-Fi y toca Conectar."

        // Clasificación
        setupSpinner(spPlanta, K_PLANTA, DEF_PLANTA, findViewById(R.id.edPlanta), "Plantas")
        setupSpinner(spEquipo, K_EQUIPO, DEF_EQUIPO, findViewById(R.id.edEquipo), "Equipos")
        setupSpinner(spPared, K_PARED, DEF_PARED, findViewById(R.id.edPared), "Paredes / zonas")
        etSing.setText(prefs.singularidad)
        etSing.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                prefs.singularidad = s?.toString() ?: ""
                updatePath()
            }
        })
        findViewById<Button>(R.id.btnPlus).setOnClickListener { stepSing(1) }
        findViewById<Button>(R.id.btnMinus).setOnClickListener { stepSing(-1) }
        updatePath()

        // Tamaño de descarga (solo Wi-Fi)
        spSize.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, SIZE_LABELS)
        spSize.setSelection(prefs.sizeIndex.coerceIn(0, SIZE_LABELS.size - 1))
        spSize.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                prefs.sizeIndex = pos
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Grilla de fotos
        adapter = PhotoAdapter(lifecycleScope, { p -> loadThumb(p) }) { n ->
            tvCount.text = if (n == 1) "1 seleccionada" else "$n seleccionadas"
        }
        val grid = findViewById<RecyclerView>(R.id.grid)
        grid.layoutManager = GridLayoutManager(this, 3)
        grid.adapter = adapter

        findViewById<Button>(R.id.btnNew).setOnClickListener { adapter.selectNew() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { adapter.clearSelection() }
        findViewById<Button>(R.id.btnWifi).setOnClickListener { openWifiSettings() }
        btnConnect.setOnClickListener { connect() }
        btnSave.setOnClickListener { save() }

        // Wi-Fi de la cámara (no tiene internet, por eso se pide sin esa capacidad)
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        cm.registerNetworkCallback(req, netCallback)

        // Avisos USB (permiso y desconexión)
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        // Si la app se abrió al enchufar la cámara, conectar de inmediato
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) connect()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) connect()
    }

    override fun onDestroy() {
        runCatching { cm.unregisterNetworkCallback(netCallback) }
        runCatching { unregisterReceiver(usbReceiver) }
        source?.close()
        super.onDestroy()
    }

    // ---------------- conexión ----------------

    private fun openWifiSettings() {
        runCatching { startActivity(Intent(Settings.Panel.ACTION_WIFI)) }
            .onFailure { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
    }

    @Suppress("DEPRECATION")
    private fun usbDeviceFrom(intent: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

    /** Usa el cable si hay una cámara enchufada; si no, el Wi-Fi de la cámara. */
    private fun connect() {
        if (busy) return
        val usbDev = UsbCamera.find(um)
        if (usbDev != null) {
            if (!um.hasPermission(usbDev)) {
                val pi = PendingIntent.getBroadcast(
                    this, 0,
                    Intent(ACTION_USB_PERMISSION).setPackage(packageName),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                um.requestPermission(usbDev, pi)
                setStatus("Acepta el permiso para usar la cámara por cable.")
                return
            }
            open { withContext(Dispatchers.IO) { UsbCamera.open(um, usbDev) } }
            return
        }
        val net = wifi
        if (net == null) {
            setStatus("No encuentro la cámara. Conecta el cable (modo MTP) o el Wi-Fi de la TG-7.", true)
            return
        }
        open { CameraClient(net) }
    }

    private fun open(factory: suspend () -> PhotoSource) {
        lifecycleScope.launch {
            setBusy(true)
            setStatus("Conectando con la cámara…")
            try {
                source?.close()
                source = null
                thumbs.evictAll()
                val s = factory()
                val model = s.model()
                source = s
                setStatus("$model · ${s.label} · leyendo fotos…")
                val photos = s.list()
                adapter.setPhotos(photos, prefs.done)
                setStatus("$model · ${s.label} · ${photos.size} fotos")
                btnConnect.text = "Actualizar"
                spSize.isEnabled = s.supportsResize
                tvSize.text = if (s.supportsResize) "Tamaño" else "Original"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                source?.close()
                source = null
                setStatus("No se pudo conectar: ${e.message ?: e.javaClass.simpleName}", true)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun disconnected(msg: String) {
        source?.close()
        source = null
        btnConnect.text = "Conectar"
        spSize.isEnabled = true
        tvSize.text = "Tamaño"
        setStatus(msg, true)
    }

    private suspend fun loadThumb(p: CamPhoto): Bitmap? {
        thumbs.get(p.key)?.let { return it }
        saving.first { !it }
        val s = source ?: return null
        val data = s.thumbnail(p) ?: return null
        val bmp = withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(data, 0, data.size)
        } ?: return null
        thumbs.put(p.key, bmp)
        return bmp
    }

    // ---------------- guardado ----------------

    private fun currentParts(): List<String> = listOf(
        spPlanta.selectedItem?.toString() ?: "",
        spEquipo.selectedItem?.toString() ?: "",
        spPared.selectedItem?.toString() ?: "",
        etSing.text.toString()
    )

    private fun updatePath() {
        tvPath.text = "Destino: " + Storage.relativePath(currentParts()).removePrefix("Pictures/")
    }

    private fun save() {
        if (busy) return
        val s = source ?: return toast("Primero conecta la cámara")
        val sel = adapter.selectedPhotos()
        if (sel.isEmpty()) return toast("Toca las fotos que quieres guardar")
        if (etSing.text.isBlank()) return toast("Indica la singularidad (ej. AP 12)")
        val rel = Storage.relativePath(currentParts())
        val sing = etSing.text.toString().trim()
        val maxPx = if (s.supportsResize) SIZE_PX[spSize.selectedItemPosition.coerceIn(0, SIZE_PX.size - 1)] else 0

        lifecycleScope.launch {
            setBusy(true)
            saving.value = true
            progress.max = sel.size
            progress.progress = 0
            progress.visibility = View.VISIBLE
            var ok = 0
            var lastError: String? = null
            val bytes = AtomicLong(0)
            s.diagReset()
            val t0 = SystemClock.elapsedRealtime()
            var current = 1
            // Velocidad en vivo cada medio segundo
            val ticker = launch {
                while (isActive) {
                    val secs = (SystemClock.elapsedRealtime() - t0) / 1000.0
                    setStatus("${s.label} · guardando $current de ${sel.size} · ${mb(bytes.get())} · ${speed(bytes.get(), secs)}")
                    delay(500)
                }
            }
            try {
                for ((i, p) in sel.withIndex()) {
                    current = i + 1
                    try {
                        Storage.save(this@MainActivity, rel, p.name) { out ->
                            s.download(p, maxPx, CountingOutputStream(out, bytes))
                        }
                        prefs.markDone(p.key)
                        ok++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastError = e.message ?: e.javaClass.simpleName
                    }
                    progress.progress = i + 1
                }
            } finally {
                ticker.cancel()
                saving.value = false
                progress.visibility = View.GONE
                setBusy(false)
            }
            val secs = (SystemClock.elapsedRealtime() - t0) / 1000.0
            val perPhoto = if (ok > 0) String.format(Locale.US, "%.1f s/foto", secs / ok) else ""
            val stats = "${mb(bytes.get())} en ${String.format(Locale.US, "%.0f", secs)} s · ${speed(bytes.get(), secs)} · $perPhoto" + s.diag().let { if (it.isEmpty()) "" else " · $it" }
            adapter.setDone(prefs.done)
            adapter.clearSelection()
            if (lastError == null) {
                setStatus("${s.label} · $ok fotos en $sing · $stats")
                Snackbar.make(root, "$ok fotos guardadas en $sing", Snackbar.LENGTH_LONG)
                    .setAction("Siguiente →") { stepSing(1) }
                    .show()
            } else {
                setStatus("Guardadas $ok de ${sel.size}. Error: $lastError", true)
            }
        }
    }

    // ---------------- clasificación ----------------

    private fun setupSpinner(sp: Spinner, key: String, defaults: List<String>, edit: Button, title: String) {
        fun refresh() {
            val items = prefs.list(key, defaults)
            sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
            val idx = items.indexOf(prefs.selected(key))
            if (idx >= 0) sp.setSelection(idx)
        }
        refresh()
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                prefs.setSelected(key, sp.selectedItem.toString())
                updatePath()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        edit.setOnClickListener {
            val input = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = 5
                setText(prefs.list(key, defaults).joinToString("\n"))
            }
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage("Uno por línea")
                .setView(input)
                .setPositiveButton("Guardar") { _, _ ->
                    val items = input.text.toString().split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                    prefs.setList(key, items)
                    refresh()
                    updatePath()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    /** "AP 12" -> "AP 13". Si no termina en número, agrega uno. */
    private fun stepSing(delta: Int) {
        val s = etSing.text.toString().trim()
        val m = Regex("^(.*?)(\\d+)$").find(s)
        val next = if (m != null) {
            val n = (m.groupValues[2].toInt() + delta).coerceAtLeast(1)
            m.groupValues[1] + n
        } else {
            (if (s.isEmpty()) "AP " else "$s ") + "1"
        }
        etSing.setText(next)
        etSing.setSelection(next.length)
    }

    // ---------------- utilidades ----------------

    private fun setBusy(b: Boolean) {
        busy = b
        btnConnect.isEnabled = !b
        btnSave.isEnabled = !b
    }

    private fun setStatus(msg: String, error: Boolean = false) {
        tvStatus.text = msg
        tvStatus.setTextColor(
            if (error) ContextCompat.getColor(this, R.color.danger)
            else tvCount.currentTextColor
        )
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun mb(b: Long) = String.format(Locale.US, "%.1f MB", b / 1_048_576.0)

    private fun speed(b: Long, secs: Double) =
        if (secs < 0.3) "— MB/s" else String.format(Locale.US, "%.2f MB/s", b / 1_048_576.0 / secs)
}

/** Cuenta los bytes escritos para medir la velocidad de transferencia. */
private class CountingOutputStream(private val out: OutputStream, private val counter: AtomicLong) : OutputStream() {
    override fun write(b: Int) {
        out.write(b)
        counter.incrementAndGet()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        counter.addAndGet(len.toLong())
    }

    override fun flush() = out.flush()
    // No cierra el stream de destino: lo cierra Storage.save
}
