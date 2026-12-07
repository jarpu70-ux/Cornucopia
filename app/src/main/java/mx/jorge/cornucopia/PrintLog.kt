package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Historial de impresiones directas y "última impresión".
 *
 * - Cada etiqueta impresa (o fallida) se guarda con producto, impresora, etiqueta,
 *   receta y densidad. Se conservan las últimas [MAX] entradas.
 * - La última solicitud (qué producto y con qué densidades) sirve para REPETIR.
 * - La imagen de la última etiqueta impresa se guarda para el widget.
 */
object PrintLog {
    private const val PREFS = "cornucopia_print_log"
    private const val KEY_ENTRIES = "entries"
    private const val KEY_LAST = "last_request"
    const val MAX = 200
    private const val LAST_IMAGE = "last_label.png"

    /** Lo necesario para volver a imprimir un producto. */
    class Request @JvmOverloads constructor(
        @JvmField val name: String,
        @JvmField val payload: String,
        @JvmField val displayCode: String,
        @JvmField val kind: BarcodeKind,
        @JvmField val t12: Boolean,
        @JvmField val densities: IntArray,
        /** true = imprimir con el patrón de la etiqueta original (T3: Start C … Code B). */
        @JvmField val original: Boolean = false,
        /** true = armado de T1 (START B, como las etiquetas "PLU:"). */
        @JvmField val startB: Boolean = false,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("name", name).put("payload", payload).put("displayCode", displayCode)
            .put("kind", kind.name).put("t12", t12).put("original", original).put("startB", startB)
            .put("densities", JSONArray().apply { densities.forEach { put(it) } })

        fun densitiesText(): String = densities.joinToString(" & ") { "D$it" }

        companion object {
            @JvmStatic
            fun fromJson(o: JSONObject): Request? = runCatching {
                val arr = o.optJSONArray("densities") ?: JSONArray().put(1)
                Request(
                    o.optString("name", ""), o.getString("payload"),
                    o.optString("displayCode", o.getString("payload")),
                    BarcodeKind.valueOf(o.optString("kind", "CODE128")),
                    o.optBoolean("t12", false),
                    IntArray(arr.length()) { arr.getInt(it).coerceIn(1, 5) },
                    o.optBoolean("original", false),
                    o.optBoolean("startB", false),
                )
            }.getOrNull()
        }
    }

    class Entry(
        @JvmField val time: Long,
        @JvmField val ok: Boolean,
        @JvmField val request: Request?,
        @JvmField val details: String,
    ) {
        fun title(): String {
            val t = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(time))
            val name = request?.name?.ifBlank { null } ?: request?.displayCode ?: "?"
            return "$t · $name"
        }
    }

    @JvmStatic
    fun recordPrinted(context: Context, request: Request?, params: LabelParams) {
        add(context, true, request, describe(params))
        saveLastImage(context, params)
    }

    @JvmStatic
    fun recordFailed(context: Context, request: Request?, message: String) {
        add(context, false, request, message)
    }

    @JvmStatic
    fun setLastRequest(context: Context, request: Request) {
        prefs(context).edit().putString(KEY_LAST, request.toJson().toString()).apply()
    }

    @JvmStatic
    fun lastRequest(context: Context): Request? =
        prefs(context).getString(KEY_LAST, null)?.let { runCatching { Request.fromJson(JSONObject(it)) }.getOrNull() }

    @JvmStatic
    fun entries(context: Context): List<Entry> {
        val arr = runCatching { JSONArray(prefs(context).getString(KEY_ENTRIES, "[]")) }.getOrDefault(JSONArray())
        val out = ArrayList<Entry>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Entry(o.optLong("time"), o.optBoolean("ok"),
                o.optJSONObject("request")?.let { Request.fromJson(it) }, o.optString("details")))
        }
        return out
    }

    @JvmStatic
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_ENTRIES).apply()
    }

    /** "D11_H · 50 MM · L47 R0 C0 · D1" */
    @JvmStatic
    fun describe(p: LabelParams): String =
        "${p.printer.name} · ${LabelParams.trim(p.labelMm)} MM · L${LabelParams.trim(p.barsLengthMm)} " +
            "R${LabelParams.trim(p.reductionMm)} C${LabelParams.trim(p.offsetMm)} · D${p.density}" +
            (if (p.dither) " · ASE" else " · LISO")

    // ------------------------------------------------------------------ imagen

    @JvmStatic
    fun lastImageFile(context: Context) = File(context.filesDir, LAST_IMAGE)

    @JvmStatic
    fun lastImage(context: Context): Bitmap? =
        lastImageFile(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }

    @JvmStatic
    fun lastDetails(context: Context): String? = entries(context).firstOrNull { it.ok }?.let {
        it.title() + "\n" + it.details
    }

    private fun saveLastImage(context: Context, params: LabelParams) {
        runCatching {
            val label = LabelRenderer.renderLandscape(params)
            // Marco gris = orilla de la etiqueta, para ver el centrado.
            val pad = 4
            val out = Bitmap.createBitmap(label.width + pad * 2, label.height + pad * 2, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(Neu.LABEL_EDGE)
            c.drawBitmap(label, pad.toFloat(), pad.toFloat(), Paint())
            label.recycle()
            lastImageFile(context).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.recycle()
        }
    }

    private fun add(context: Context, ok: Boolean, request: Request?, details: String) {
        val p = prefs(context)
        val arr = runCatching { JSONArray(p.getString(KEY_ENTRIES, "[]")) }.getOrDefault(JSONArray())
        arr.put(JSONObject().put("time", System.currentTimeMillis()).put("ok", ok)
            .put("request", request?.toJson()).put("details", details))
        val trimmed = JSONArray()
        val from = (arr.length() - MAX).coerceAtLeast(0)
        for (i in from until arr.length()) trimmed.put(arr.get(i))
        p.edit().putString(KEY_ENTRIES, trimmed.toString()).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
