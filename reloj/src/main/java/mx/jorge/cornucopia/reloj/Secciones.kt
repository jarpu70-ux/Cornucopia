package mx.jorge.cornucopia.reloj

import java.util.Locale

/** Un producto de T1, T1.2, T1.3, T2 o T3 (copia del teléfono, con los cambios del reloj encima). */
data class ProductoT(
    val seccion: String,
    val id: String,
    val name: String,
    val campos: Map<String, String>,
    /** true = tiene cambios del reloj que el teléfono aún no confirma. */
    val pendiente: Boolean = false,
)

/** Secciones T con los mismos campos y fórmulas que el teléfono. */
object Secciones {
    /** [digitos] > 0 = exactamente esas cifras; 0 = número con punto decimal. */
    class Campo(val key: String, val label: String, val digitos: Int, val editable: Boolean = true, val corto: String = "")

    class Seccion(val key: String, val titulo: String, val etiqueta: String, val campos: List<Campo>)

    private val T1_CAMPOS = listOf(
        Campo("code", "CÓDIGO · 7 DÍGITOS", 7),
        Campo("price", "PRECIO · 6 DÍGITOS", 6, corto = "PRECIO"),
        Campo("weight", "PESO KG · 5 DÍGITOS", 5, corto = "PESO"),
    )

    val TODAS = listOf(
        Seccion("T1", "T1 · CODE 128", "T1", T1_CAMPOS),
        Seccion("T1.2", "T1.2 · CODE 128", "1.2", listOf(
            Campo("first", "PRIMER CAMPO · 7 DÍGITOS", 7),
            Campo("second", "SEGUNDO CAMPO · 5 DÍGITOS", 5, corto = " "),
            Campo("third", "TERCER CAMPO · 1 DÍGITO", 1, corto = " "),
            Campo("measure", "CUARTO CAMPO · 5 DÍGITOS", 5, corto = " "),
            Campo("suffix", "SUFIJO · SE CAMBIA EN EL TELÉFONO", 1, editable = false, corto = " "),
        )),
        Seccion("T1.3", "T1.3 · CODE 128", "1.3", T1_CAMPOS),
        Seccion("T2", "T2 · EAN-13", "T2", listOf(
            Campo("productCode", "PRIMER CAMPO · CÓDIGO DE 7 DÍGITOS", 7),
            Campo("quantity", "SEGUNDO CAMPO", 0, corto = " "),
            Campo("unitPrice", "TERCER CAMPO", 0, corto = " "),
        )),
        Seccion("T3", "T3 · CODE 128", "T3", listOf(
            Campo("code", "CÓDIGO · 8 DÍGITOS", 8),
            Campo("price", "PRECIO", 0, corto = "PRECIO"),
            Campo("weight", "PESO", 0, corto = "PESO"),
        )),
    )

    fun get(key: String?): Seccion? = TODAS.firstOrNull { it.key == key }

    /** "PRECIO 003200 · PESO 01025" (los campos que cambian; el código no). */
    fun resumen(p: ProductoT): String {
        val s = get(p.seccion) ?: return ""
        return s.campos.filter { it.corto.isNotEmpty() }.joinToString(" · ") { c ->
            val v = p.campos[c.key].orEmpty().ifEmpty { "-" }
            if (c.corto.isBlank()) v else "${c.corto} $v"
        }
    }

    /** Código calculado y los datos que se muestran debajo (importe, verificador). */
    class Calculo(
        val payload: String,
        val display: String,
        val kind: BarcodeKind,
        val extras: List<Pair<String, String>>,
    )

    /** Lanza IllegalArgumentException con el mismo mensaje del teléfono si un campo no cuadra. */
    fun calcular(p: ProductoT): Calculo {
        fun v(key: String) = p.campos[key].orEmpty().trim()
        return when (p.seccion) {
            "T1" -> {
                val code = FormulaEngine.calculateT1(v("code"), v("price"), v("weight"))
                Calculo(code, code, BarcodeKind.CODE128, listOf("DÍGITO VERIFICADOR" to code.takeLast(1)))
            }
            "T1.3" -> {
                val code = FormulaEngine.calculateT13(v("code"), v("price"), v("weight"))
                Calculo(code, code, BarcodeKind.CODE128, listOf("DÍGITO VERIFICADOR" to code.takeLast(1)))
            }
            "T1.2" -> {
                val r = FormulaEngine.calculateT12(v("first"), v("second"), v("third"), v("measure"), v("suffix"))
                Calculo(r.barcodePayload, r.finalCode, BarcodeKind.CODE128, listOf("VERIFICADOR" to r.verifier))
            }
            "T2" -> {
                val r = FormulaEngine.calculateT2(v("quantity"), v("unitPrice"), v("productCode"))
                Calculo(r.finalCode, r.finalCode, BarcodeKind.EAN13,
                    listOf("IMPORTE · SE CALCULA" to money(r.product) + " · " + r.amountDigits))
            }
            "T3" -> {
                val r = FormulaEngine.calculateT3(v("code"), v("price"), v("weight"))
                Calculo(r.finalCode, r.finalCode, BarcodeKind.CODE128,
                    listOf("IMPORTE · SE CALCULA" to money(r.amount) + " · " + r.amountDigits))
            }
            else -> throw IllegalArgumentException("Sección desconocida: ${p.seccion}")
        }
    }

    private fun money(value: java.math.BigDecimal): String = "$" + String.format(Locale.US, "%.2f", value)

    /** ¿Es válido este valor para el campo? null = sí; si no, por qué (para el teclado). */
    fun problema(campo: Campo, valor: String): String? {
        val v = valor.trim()
        if (campo.digitos > 0) {
            return when {
                v.length < campo.digitos -> {
                    val faltan = campo.digitos - v.length
                    if (faltan == 1) "FALTA 1 DÍGITO" else "FALTAN $faltan DÍGITOS"
                }
                v.length > campo.digitos -> "SON ${campo.digitos} DÍGITOS"
                !v.all { it.isDigit() } -> "SOLO NÚMEROS"
                else -> null
            }
        }
        if (!Regex("[0-9]+(\\.[0-9]+)?").matches(v)) return "ESCRIBE UN NÚMERO"
        if (v.toBigDecimal().signum() <= 0) return "DEBE SER MAYOR QUE 0"
        return null
    }
}
