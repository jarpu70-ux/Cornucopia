package mx.jorge.cornucopia.reloj

import java.text.Normalizer
import java.util.Locale

/**
 * Búsqueda de productos por nombre (sin importar acentos ni mayúsculas, todas las
 * palabras en cualquier orden) o por peso (± [WEIGHT_TOLERANCE]).
 */
object Search {
    const val WEIGHT_TOLERANCE = 20.0

    /** "Nuéz  Pecana" -> "NUEZ PECANA" */
    @JvmStatic
    fun normalize(text: String?): String {
        if (text == null) return ""
        val noAccents = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return noAccents.uppercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
    }

    /** true si todas las palabras de [query] aparecen en alguno de [fields]. Consulta vacía = todo. */
    @JvmStatic
    fun matchesText(query: String?, vararg fields: String?): Boolean {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = fields.joinToString(" ") { normalize(it) }
        return words.all { haystack.contains(it) }
    }

    /** Número con punto o coma; null si no es un número. */
    @JvmStatic
    fun parseNumber(text: String?): Double? {
        val clean = text?.trim()?.replace(',', '.') ?: return null
        if (clean.isEmpty() || !Regex("[0-9]*\\.?[0-9]+|[0-9]+\\.").matches(clean)) return null
        return clean.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** Diferencia de peso si está dentro de la tolerancia; null si no aplica. */
    @JvmStatic
    fun weightDiff(query: String?, weight: String?): Double? {
        val q = parseNumber(query) ?: return null
        val w = parseNumber(weight) ?: return null
        val diff = w - q
        return if (Math.abs(diff) <= WEIGHT_TOLERANCE + 1e-9) diff else null
    }
}
