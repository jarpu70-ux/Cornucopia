package mx.jorge.cornucopia

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Una etiqueta impresa y si el lector la leyó. */
data class HistoryEntry(
    val id: Int,
    val time: Long,
    val summary: String,
    val payload: String,
    /** null = sin calificar, true = la leyó, false = no la leyó. */
    val reads: Boolean?,
)

/** Historial de pruebas guardado en el teléfono (sobrevive a cerrar la app). */
class History(context: Context) {
    private val prefs = context.getSharedPreferences("cornucopia_history", Context.MODE_PRIVATE)

    fun nextId(): Int = prefs.getInt("next_id", 1)

    fun reserveIds(count: Int): Int {
        val first = nextId()
        prefs.edit().putInt("next_id", first + count).apply()
        return first
    }

    fun all(): List<HistoryEntry> {
        val raw = prefs.getString("entries", "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        val list = ArrayList<HistoryEntry>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            list.add(
                HistoryEntry(
                    id = o.optInt("id"),
                    time = o.optLong("time"),
                    summary = o.optString("summary"),
                    payload = o.optString("payload"),
                    reads = if (o.has("reads") && !o.isNull("reads")) o.optBoolean("reads") else null,
                )
            )
        }
        return list
    }

    fun add(entry: HistoryEntry) {
        val list = listOf(entry) + all()
        save(list.take(MAX_ENTRIES))
    }

    fun setReads(id: Int, reads: Boolean?) {
        save(all().map { if (it.id == id) it.copy(reads = reads) else it })
    }

    fun clear() {
        prefs.edit().putString("entries", "[]").apply()
    }

    private fun save(list: List<HistoryEntry>) {
        val array = JSONArray()
        for (e in list) {
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("time", e.time)
                    .put("summary", e.summary)
                    .put("payload", e.payload)
                    .put("reads", e.reads ?: JSONObject.NULL)
            )
        }
        prefs.edit().putString("entries", array.toString()).apply()
    }

    private companion object {
        const val MAX_ENTRIES = 200
    }
}
