package mx.jorge.cornucopia

/**
 * Impresoras compatibles con la impresión directa.
 *
 * - D110_M: 203 dpi (8 puntos/mm), cabezal de 96 puntos. Validada con el lector.
 * - D11_H: 300 dpi (11.81 puntos/mm), cabezal de 144 puntos = 12 mm (wiki de la
 *   comunidad, printers.niim.blue). Misma familia de protocolo; trae calibración
 *   automática de la etiqueta, por eso su corrimiento inicial es 0.
 *
 * El largo de la etiqueta (40 o 50 mm) viene de LabelParams.labelMm.
 */
enum class PrinterProfile(
    val modelId: Int,
    val displayName: String,
    val dotsPerMm: Double,
    val headPx: Int,
    val defaultOffsetMm: Double,
) {
    D110_M(2320, "NIIMBOT D110_M", 8.0, 96, 0.8),
    D11_H(528, "NIIMBOT D11_H", 300.0 / 25.4, 144, 0.0);

    /** Largo de la etiqueta en puntos de esta impresora. */
    fun labelPx(labelMm: Double = LABEL_MM): Int = Math.round(labelMm * dotsPerMm).toInt()

    /** Convierte un tamaño pensado a 8 puntos/mm (D110_M) a esta impresora. */
    fun scalePx(px203: Int): Int = Math.max(1, Math.round(px203 * dotsPerMm / 8.0).toInt())

    companion object {
        const val LABEL_MM = 50.0

        @JvmStatic
        fun fromModelId(id: Int): PrinterProfile? = values().firstOrNull { it.modelId == id }

        @JvmStatic
        fun fromName(name: String?): PrinterProfile? = values().firstOrNull { it.name == name }
    }
}
