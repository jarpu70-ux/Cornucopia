package mx.jorge.cornucopia

import android.content.Context

/**
 * Lo que muestra el widget del Catálogo: la última búsqueda (vacía = todos los productos) o
 * el último código escaneado desde el widget (su PNG y sus opciones).
 */
object WidgetState {
    private const val PREFS = "cornucopia_widget"

    const val ACTION_OPEN_PRODUCT = "mx.jorge.cornucopia.WIDGET_OPEN_PRODUCT"
    const val ACTION_OPEN_MATCH = "mx.jorge.cornucopia.WIDGET_OPEN_MATCH"
    const val ACTION_ADD_SCANNED = "mx.jorge.cornucopia.WIDGET_ADD_SCANNED"
    const val EXTRA_PRODUCT_ID = "mx.jorge.cornucopia.PRODUCT_ID"
    const val EXTRA_SECTION = "mx.jorge.cornucopia.SECTION"
    const val EXTRA_PAYLOAD = "mx.jorge.cornucopia.PAYLOAD"
    const val EXTRA_KIND = "mx.jorge.cornucopia.KIND"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @JvmStatic
    fun query(context: Context): String = prefs(context).getString("query", "") ?: ""

    @JvmStatic
    fun setQuery(context: Context, query: String) {
        prefs(context).edit().putString("query", query.trim()).apply()
    }

    /** Código escaneado desde el widget, o null si muestra la lista. */
    @JvmStatic
    fun scan(context: Context): ScanCode.Read? {
        val p = prefs(context)
        val payload = p.getString("scanPayload", null) ?: return null
        val kind = runCatching { BarcodeKind.valueOf(p.getString("scanKind", "") ?: "") }.getOrNull() ?: return null
        return ScanCode.Read(kind, payload)
    }

    @JvmStatic
    fun setScan(context: Context, read: ScanCode.Read) {
        prefs(context).edit().putString("scanPayload", read.payload).putString("scanKind", read.kind.name).apply()
    }

    @JvmStatic
    fun clearScan(context: Context) {
        prefs(context).edit().remove("scanPayload").remove("scanKind").apply()
    }
}
