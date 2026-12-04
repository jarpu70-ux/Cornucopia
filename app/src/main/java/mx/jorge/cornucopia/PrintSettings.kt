package mx.jorge.cornucopia

import android.content.Context

/**
 * Ajustes de impresión directa.
 *
 * - Impresora: la última que se conectó (D110_M o D11_H).
 * - Largo de etiqueta: AUTO (lo detecta el chip del rollo al conectar) o fijo 40/50 mm.
 * - Corrimiento por impresora (versiones 1.2–1.8): ahora vive en las recetas; se conserva
 *   solo para migrar el valor ajustado a mano.
 */
object PrintSettings {
    private const val PREFS = "cornucopia_print"
    private const val KEY_PRINTER = "printer"
    private const val KEY_OFFSET_D110 = "offset_mm"
    private const val KEY_LABEL_MODE = "label_mode"
    private const val KEY_LABEL_DETECTED = "label_detected"

    /** 0 = automático. */
    const val LABEL_AUTO = 0

    @JvmStatic
    fun printer(context: Context): PrinterProfile =
        PrinterProfile.fromName(prefs(context).getString(KEY_PRINTER, null)) ?: PrinterProfile.D110_M

    @JvmStatic
    fun setPrinter(context: Context, printer: PrinterProfile) {
        prefs(context).edit().putString(KEY_PRINTER, printer.name).apply()
    }

    @JvmStatic
    fun labelMode(context: Context): Int = prefs(context).getInt(KEY_LABEL_MODE, LABEL_AUTO)

    @JvmStatic
    fun setLabelMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_LABEL_MODE, mode).apply()
    }

    /** Último largo detectado por el chip, o null. */
    @JvmStatic
    fun detectedLabelMm(context: Context): Int? =
        prefs(context).getInt(KEY_LABEL_DETECTED, 0).takeIf { it > 0 }

    @JvmStatic
    fun setDetectedLabelMm(context: Context, mm: Int?) {
        prefs(context).edit().apply { if (mm == null) remove(KEY_LABEL_DETECTED) else putInt(KEY_LABEL_DETECTED, mm) }.apply()
    }

    /** Largo que se usa: el fijo, o en AUTO el último detectado (50 si nunca se detectó). */
    @JvmStatic
    fun effectiveLabelMm(context: Context): Int {
        val mode = labelMode(context)
        return if (mode != LABEL_AUTO) mode else detectedLabelMm(context) ?: 50
    }

    // ---- corrimiento heredado (1.2–1.8), solo rollo de 50 mm

    fun hasCustomOffset(context: Context, printer: PrinterProfile): Boolean =
        prefs(context).contains(offsetKey(printer))

    fun offsetMm(context: Context, printer: PrinterProfile): Double =
        prefs(context).getFloat(offsetKey(printer), printer.defaultOffsetMm.toFloat()).toDouble()
            .let { Math.round(it * 100.0) / 100.0 }

    fun clearCustomOffset(context: Context, printer: PrinterProfile) {
        prefs(context).edit().remove(offsetKey(printer)).apply()
    }

    private fun offsetKey(printer: PrinterProfile) =
        if (printer == PrinterProfile.D110_M) KEY_OFFSET_D110 else "offset_mm_${printer.name}"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
