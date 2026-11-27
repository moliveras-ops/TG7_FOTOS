package cl.iqs.tg7fotos

import android.content.Context

class Prefs(ctx: Context) {

    private val sp = ctx.getSharedPreferences("tg7", Context.MODE_PRIVATE)

    fun list(key: String, defaults: List<String>): List<String> =
        sp.getString("list_$key", null)
            ?.split("\n")?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() } ?: defaults

    fun setList(key: String, items: List<String>) =
        sp.edit().putString("list_$key", items.joinToString("\n")).apply()

    fun selected(key: String): String? = sp.getString("sel_$key", null)

    fun setSelected(key: String, value: String) = sp.edit().putString("sel_$key", value).apply()

    var singularidad: String
        get() = sp.getString("sing", "AP 1") ?: "AP 1"
        set(v) = sp.edit().putString("sing", v).apply()

    /** Índice del tamaño de descarga por Wi-Fi (0 = original). */
    var sizeIndex: Int
        get() = sp.getInt("sizeIdx", 0)
        set(v) = sp.edit().putInt("sizeIdx", v).apply()

    /** Fotos ya guardadas (para marcarlas en la grilla). */
    val done: Set<String>
        get() = sp.getStringSet("done", emptySet())?.toSet() ?: emptySet()

    fun markDone(key: String) {
        val s = done.toMutableSet()
        s += key
        sp.edit().putStringSet("done", s).apply()
    }
}
