package cl.iqs.tg7fotos

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PhotoAdapter(
    private val scope: CoroutineScope,
    private val loadThumb: suspend (CamPhoto) -> Bitmap?,
    private val onSelectionChanged: (Int) -> Unit
) : RecyclerView.Adapter<PhotoAdapter.VH>() {

    private var items: List<CamPhoto> = emptyList()
    private var done: Set<String> = emptySet()
    /** Orden de selección: la primera suele ser la foto general. */
    private val selected = LinkedHashSet<String>()
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val img: ImageView = v.findViewById(R.id.img)
        val overlay: View = v.findViewById(R.id.selOverlay)
        val check: TextView = v.findViewById(R.id.tvCheck)
        val doneTag: TextView = v.findViewById(R.id.tvDone)
        val time: TextView = v.findViewById(R.id.tvTime)
        var job: Job? = null
        var boundKey: String? = null
    }

    fun setPhotos(list: List<CamPhoto>, doneKeys: Set<String>) {
        items = list
        done = doneKeys
        selected.retainAll(list.map { it.key }.toSet())
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    fun setDone(doneKeys: Set<String>) {
        done = doneKeys
        notifyDataSetChanged()
    }

    fun selectedPhotos(): List<CamPhoto> {
        val byKey = items.associateBy { it.key }
        return selected.mapNotNull { byKey[it] }
    }

    fun clearSelection() {
        selected.clear()
        notifyDataSetChanged()
        onSelectionChanged(0)
    }

    /** Selecciona las fotos que aún no se han guardado. */
    fun selectNew() {
        items.sortedBy { it.timestamp }.forEach { if (it.key !in done) selected += it.key }
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val p = items[position]
        val isSel = p.key in selected
        h.overlay.visibility = if (isSel) View.VISIBLE else View.GONE
        h.check.visibility = if (isSel) View.VISIBLE else View.GONE
        if (isSel) h.check.text = (selected.indexOf(p.key) + 1).toString()
        h.doneTag.visibility = if (p.key in done) View.VISIBLE else View.GONE
        h.time.text = if (p.timestamp > 0) fmt.format(Date(p.timestamp)) else p.name

        if (h.boundKey != p.key) {
            h.boundKey = p.key
            h.job?.cancel()
            h.img.setImageDrawable(null)
            h.job = scope.launch {
                val bmp = runCatching { loadThumb(p) }.getOrNull()
                if (bmp != null && h.boundKey == p.key) h.img.setImageBitmap(bmp)
            }
        }

        h.itemView.setOnClickListener {
            if (!selected.remove(p.key)) selected += p.key
            notifyDataSetChanged()
            onSelectionChanged(selected.size)
        }
    }
}
