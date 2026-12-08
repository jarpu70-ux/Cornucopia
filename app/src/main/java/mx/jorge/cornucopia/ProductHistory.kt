package mx.jorge.cornucopia

import android.content.Context
import org.json.JSONObject

/**
 * Valores de cada producto para el botón DESHACER.
 *
 * - **Valores anteriores**: los de la última vez que se pulsó GUARDAR Y GENERAR.
 *   (Antes de la 1.20 un producto solo se guardaba al generar, así que la primera vez
 *   que se abre se toman sus valores guardados.)
 * - **Valores originales**: los de fábrica si el producto es nativo de la app (T1, T1.2,
 *   T2); si no, los que tenía en el último respaldo; si no hay respaldo, los anteriores.
 *
 * Los valores van como JSON con las mismas llaves que el catálogo (name, code, price…).
 */
object ProductHistory {
    private const val PREFS = "cornucopia_product_history"

    private fun key(section: String, id: String) = "generado|$section|$id"

    @JvmStatic
    fun generated(context: Context, section: String, id: String): JSONObject? =
        prefs(context).getString(key(section, id), null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    @JvmStatic
    fun setGenerated(context: Context, section: String, id: String, values: JSONObject) {
        prefs(context).edit().putString(key(section, id), values.toString()).apply()
    }

    /** Guarda [values] como "anteriores" solo si aún no hay ninguno para ese producto. */
    @JvmStatic
    fun ensureGenerated(context: Context, section: String, id: String, values: JSONObject) {
        if (!prefs(context).contains(key(section, id))) setGenerated(context, section, id, values)
    }

    /** Valores del producto en el último respaldo (null si no hay respaldo o no estaba). */
    @JvmStatic
    fun fromLastBackup(context: Context, section: String, id: String): JSONObject? {
        val backup = CatalogBackup.lastBackupJson(context) ?: return null
        val name = CatalogBackup.sectionOf(section) ?: return null
        val sections = backup.optJSONObject("secciones") ?: return null
        val list = sections.optJSONArray(name) ?: return null
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optString("id") == id) return item
        }
        return null
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
