package mx.jorge.cornucopia

import android.content.Context
import com.muse.niimbot.RfidInfo

/** Familia de código: CODE 128 (T1, T1.2, escaneados) o EAN/UPC (T2 y escaneados). */
enum class Symbology(val label: String) { CODE128("CODE 128"), EAN("EAN-13") }

/**
 * Receta del botón IMPRIMIR para una combinación impresora × largo de etiqueta × código.
 * [lengthMm] es el largo de las barras (para EAN, el de un EAN-13 de 95 módulos; EAN-8
 * y UPC se escalan con el mismo ancho de módulo).
 */
data class Recipe(val lengthMm: Double, val reductionMm: Double, val offsetMm: Double, val density: Int) {
    fun describe(): String = "L${LabelParams.trim(lengthMm)} R${LabelParams.trim(reductionMm)} " +
        "C${if (offsetMm > 0) "+" else ""}${LabelParams.trim(offsetMm)} · D$density"
}

object Recipes {
    private const val PREFS = "cornucopia_recipes"

    /**
     * Recetas de fábrica (las probadas con el lector):
     *  D11_H 50 mm: CODE 128 L47 C0 D1 · EAN L38 C0 D1
     *  D11_H 40 mm: CODE 128 L38 C0 D1 · EAN L36 C0 D1 (EAN por confirmar)
     *  D110_M 50 mm: CODE 128 L47 C+0.8 D1 · EAN L38 C+0.8 D2
     *  D110_M 40 mm: CODE 128 L38 C0 D1 · EAN L36 C0 D2 (por confirmar)
     * Otros largos: CODE 128 = largo − 2 mm (máx. 47), EAN = largo − 4 mm (máx. 38).
     */
    @JvmStatic
    fun factory(printer: PrinterProfile, labelMm: Int, sym: Symbology): Recipe {
        val length = when (sym) {
            Symbology.CODE128 -> minOf(47.0, labelMm - 2.0)
            Symbology.EAN -> minOf(38.0, labelMm - 4.0)
        }
        val offset = if (printer == PrinterProfile.D110_M && labelMm == 50) 0.8 else 0.0
        val density = if (printer == PrinterProfile.D110_M && sym == Symbology.EAN) 2 else 1
        return Recipe(length, 0.0, offset, density)
    }

    @JvmStatic
    fun get(context: Context, printer: PrinterProfile, labelMm: Int, sym: Symbology): Recipe {
        val p = prefs(context)
        val k = key(printer, labelMm, sym)
        val base = factory(printer, labelMm, sym).let {
            // Corrimiento ajustado a mano en versiones 1.2–1.8 (rollo de 50 mm).
            if (labelMm == 50 && PrintSettings.hasCustomOffset(context, printer))
                it.copy(offsetMm = PrintSettings.offsetMm(context, printer)) else it
        }
        if (!p.contains("$k.length")) return base
        return Recipe(
            p.getFloat("$k.length", base.lengthMm.toFloat()).toDouble().round2(),
            p.getFloat("$k.reduction", base.reductionMm.toFloat()).toDouble().round2(),
            p.getFloat("$k.offset", base.offsetMm.toFloat()).toDouble().round2(),
            p.getInt("$k.density", base.density),
        )
    }

    @JvmStatic
    fun isCustom(context: Context, printer: PrinterProfile, labelMm: Int, sym: Symbology): Boolean =
        prefs(context).contains("${key(printer, labelMm, sym)}.length")

    @JvmStatic
    fun save(context: Context, printer: PrinterProfile, labelMm: Int, sym: Symbology, r: Recipe) {
        val k = key(printer, labelMm, sym)
        prefs(context).edit()
            .putFloat("$k.length", r.lengthMm.toFloat())
            .putFloat("$k.reduction", r.reductionMm.toFloat())
            .putFloat("$k.offset", r.offsetMm.toFloat())
            .putInt("$k.density", r.density)
            .apply()
    }

    @JvmStatic
    fun reset(context: Context, printer: PrinterProfile, labelMm: Int, sym: Symbology) {
        val k = key(printer, labelMm, sym)
        prefs(context).edit().remove("$k.length").remove("$k.reduction")
            .remove("$k.offset").remove("$k.density").apply()
        if (labelMm == 50) PrintSettings.clearCustomOffset(context, printer)
    }

    /** Densidad sugerida para la ventana IMPRIMIR (impresora y etiqueta actuales). */
    @JvmStatic
    fun suggestedDensity(context: Context, code128: Boolean): Int = get(
        context, PrintSettings.printer(context), PrintSettings.effectiveLabelMm(context),
        if (code128) Symbology.CODE128 else Symbology.EAN,
    ).density

    /** Aplica la receta a una etiqueta del botón IMPRIMIR: largo, engrosado y corrimiento. */
    fun applyTo(context: Context, job: LabelParams, printer: PrinterProfile, labelMm: Int): LabelParams {
        val r = get(context, printer, labelMm, job.symbology)
        val modules = job.widths?.sum() ?: 95
        val length = if (job.symbology == Symbology.EAN) r.lengthMm * modules / 95.0 else r.lengthMm
        return job.copy(
            printer = printer, labelMm = labelMm.toDouble(),
            barsLengthMm = length, reductionMm = r.reductionMm, offsetMm = r.offsetMm,
        )
    }

    private fun key(printer: PrinterProfile, labelMm: Int, sym: Symbology) = "${printer.name}.$labelMm.${sym.name}"
    private fun Double.round2() = Math.round(this * 100.0) / 100.0
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Detecta el largo de la etiqueta con el chip RFID del rollo, en este orden:
 * 1. Rollos que el usuario enseñó (botones "ESTE ROLLO ES DE …" en la pantalla principal).
 * 2. Códigos de chip ya conocidos.
 * 3. Tamaño escrito en el código (p. ej. "14*50").
 * 4. Conteo de etiquetas conocido.
 */
object RollDetector {
    private const val LEARNED_PREFS = "cornucopia_rolls"

    /** Guarda que el rollo con este código de chip mide [mm]. */
    @JvmStatic
    fun learn(context: Context, barcode: String, mm: Int) {
        if (barcode.isBlank()) return
        context.applicationContext.getSharedPreferences(LEARNED_PREFS, Context.MODE_PRIVATE)
            .edit().putInt(barcode.trim(), mm).apply()
    }

    private fun learned(context: Context, barcode: String): Int? =
        context.applicationContext.getSharedPreferences(LEARNED_PREFS, Context.MODE_PRIVATE)
            .getInt(barcode.trim(), 0).takeIf { it > 0 }

    private val SIZE = Regex("""(\d{2})\s*[*xX×]\s*(\d{2,3})""")

    /** Códigos de rollo (chip) ya identificados → largo en mm. */
    private val KNOWN_BARCODES = mapOf(
        "01222281" to 40,   // 12×40 que trae la D11_H (186 etiquetas, tipo 1)
        "092323003" to 50,  // 14×50 T14*50-125, lote PE0I8275 (el chip reporta 150, tipo 1)
    )

    /** Largo en mm, o null si el rollo no se reconoce. */
    fun labelLengthMm(context: Context, rfid: RfidInfo?): Int? {
        if (rfid == null) return null
        learned(context, rfid.barcode)?.let { return it }
        KNOWN_BARCODES[rfid.barcode.trim()]?.let { return it }
        SIZE.find(rfid.barcode)?.let { m ->
            val len = m.groupValues[2].toIntOrNull()
            if (len != null && len in 20..100) return len
        }
        return when (rfid.totalLabels) {
            125, 150 -> 50   // T14*50 (el chip del lote PE0I8275 reporta 150)
            160, 186 -> 40   // 12×40 (el de la D11_H reporta 186 en el chip)
            else -> null
        }
    }
}
