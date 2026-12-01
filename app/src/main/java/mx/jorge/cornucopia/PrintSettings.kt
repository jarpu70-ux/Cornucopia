package mx.jorge.cornucopia

import android.content.Context

/**
 * Ajustes del botón IMPRIMIR (impresión directa).
 *
 * Corrimiento: en las fotos de prueba la D110_M dejó el código ~0.8 mm cargado
 * a la izquierda en 4 de 5 etiquetas, y con 47 mm sobre 50 mm solo hay 1.5 mm de
 * margen por lado. Por eso el valor inicial mueve el código 0.8 mm a la derecha.
 * Se cambia en CALIBRACIÓN DE IMPRESORA.
 */
object PrintSettings {
    private const val PREFS = "cornucopia_print"
    private const val KEY_OFFSET = "offset_mm"
    const val DEFAULT_OFFSET_MM = 0.8

    @JvmStatic
    fun offsetMm(context: Context): Double =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getFloat(KEY_OFFSET, DEFAULT_OFFSET_MM.toFloat()).toDouble()
            .let { Math.round(it * 100.0) / 100.0 }

    @JvmStatic
    fun setOffsetMm(context: Context, value: Double) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_OFFSET, value.toFloat()).apply()
    }
}
