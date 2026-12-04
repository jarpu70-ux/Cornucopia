package mx.jorge.cornucopia

import android.content.Context

/**
 * Ajustes del botón IMPRIMIR (impresión directa).
 *
 * Impresora: se guarda automáticamente la última que se conectó (D110_M o D11_H),
 * para que la vista previa, el registro y el corrimiento usen su resolución.
 *
 * Corrimiento (por impresora): en las fotos de prueba la D110_M dejó el código
 * ~0.8 mm cargado a la izquierda, así que su valor inicial es +0.8 mm. La D11_H
 * calibra la etiqueta sola: valor inicial 0. Se cambia en CALIBRACIÓN DE IMPRESORA.
 */
object PrintSettings {
    private const val PREFS = "cornucopia_print"
    private const val KEY_PRINTER = "printer"
    /** Clave original (1.2–1.6): corrimiento de la D110_M. */
    private const val KEY_OFFSET_D110 = "offset_mm"

    @JvmStatic
    fun printer(context: Context): PrinterProfile =
        PrinterProfile.fromName(prefs(context).getString(KEY_PRINTER, null)) ?: PrinterProfile.D110_M

    @JvmStatic
    fun setPrinter(context: Context, printer: PrinterProfile) {
        prefs(context).edit().putString(KEY_PRINTER, printer.name).apply()
    }

    @JvmStatic
    fun offsetMm(context: Context): Double = offsetMm(context, printer(context))

    @JvmStatic
    fun offsetMm(context: Context, printer: PrinterProfile): Double =
        prefs(context).getFloat(offsetKey(printer), printer.defaultOffsetMm.toFloat()).toDouble()
            .let { Math.round(it * 100.0) / 100.0 }

    @JvmStatic
    fun setOffsetMm(context: Context, value: Double) = setOffsetMm(context, printer(context), value)

    @JvmStatic
    fun setOffsetMm(context: Context, printer: PrinterProfile, value: Double) {
        prefs(context).edit().putFloat(offsetKey(printer), value.toFloat()).apply()
    }

    private fun offsetKey(printer: PrinterProfile) =
        if (printer == PrinterProfile.D110_M) KEY_OFFSET_D110 else "offset_mm_${printer.name}"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
