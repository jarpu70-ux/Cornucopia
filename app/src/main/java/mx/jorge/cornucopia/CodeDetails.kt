package mx.jorge.cornucopia

import mx.jorge.cornucopia.BarcodeImage.Level

/**
 * Detalles de un código escaneado: qué contiene, si cuadra con la fórmula de T1, T1.2, T2
 * o T3, si ya está en el catálogo, y su armado CODE 128 (cuando se conocen las barras).
 *
 * La cámara (escáner de Google) solo entrega el contenido, no las barras: con el mismo
 * contenido hay varios armados posibles. El armado real solo se sabe midiendo las barras
 * en una foto o imagen ([symbols]).
 */
object CodeDetails {

    class Line(@JvmField val level: Level, @JvmField val text: String)

    @JvmStatic
    fun analyze(
        kind: BarcodeKind, payload: String, symbols: List<Int>?,
        catalog: CatalogStore?,
    ): List<Line> {
        val out = ArrayList<Line>()
        val digitsOnly = payload.matches(Regex("[0-9]+"))
        out.add(Line(Level.INFO, "TIPO: ${kind.label} · ${payload.length} " +
            (if (digitsOnly) "DÍGITOS" else "CARACTERES") + "\nCONTENIDO: $payload"))

        // ------------------------------------------------ fórmulas
        val matches = ArrayList<String>()
        if (kind == BarcodeKind.CODE128 && payload.matches(Regex("[0-9]{19}"))) {
            val code = payload.substring(0, 7)
            val t1 = runCatching {
                FormulaEngine.calculateT1(code, payload.substring(7, 13), payload.substring(13, 18))
            }.getOrNull()
            if (t1 == payload) {
                matches.add("T1")
                out.add(Line(Level.OK, "COINCIDE CON LA FÓRMULA DE T1\nCÓDIGO $code · PRECIO ${payload.substring(7, 13)} · " +
                    "PESO ${payload.substring(13, 18)} · VERIFICADOR ${payload.last()} ✓"))
            }
            if (FormulaEngine.gs1CheckDigit(payload.substring(0, 18)) == payload.last() - '0') {
                matches.add("T1.3")
                out.add(Line(Level.OK, "COINCIDE CON LA FÓRMULA DE T1.3 (ETIQUETAS NO PLU)\nCÓDIGO $code · PRECIO ${payload.substring(7, 13)} · " +
                    "PESO ${payload.substring(13, 18)} · VERIFICADOR ${payload.last()} ✓"))
            }
            val t12 = runCatching {
                FormulaEngine.calculateT12(code, payload.substring(7, 12), payload.substring(12, 13),
                    payload.substring(13, 18), "A").barcodePayload
            }.getOrNull()
            if (t12 == payload) {
                matches.add("T1.2")
                out.add(Line(Level.OK, "COINCIDE CON LA FÓRMULA DE T1.2\nCAMPOS $code · ${payload.substring(7, 12)} · " +
                    "${payload.substring(12, 13)} · ${payload.substring(13, 18)} · VERIFICADOR ${payload.last()} ✓\n" +
                    "(LA LETRA DEL SUFIJO NO VA EN LAS BARRAS, SOLO IMPRESA)"))
            }
        }
        if (kind == BarcodeKind.CODE128 && payload.matches(Regex("[0-9]{15}")) &&
            FormulaEngine.gs1CheckDigit(payload.substring(0, 14)) == payload.last() - '0'
        ) {
            matches.add("T3")
            out.add(Line(Level.OK, "COINCIDE CON LA FÓRMULA DE T3\nCÓDIGO ${payload.substring(0, 8)} · " +
                "IMPORTE ${amount(payload.substring(8, 14))} · VERIFICADOR ${payload.last()} ✓"))
        }
        if (kind == BarcodeKind.EAN13 && payload.length == 13 && payload.startsWith("02")) {
            matches.add("T2")
            out.add(Line(Level.OK, "TIENE LA FORMA DE T2 (EAN-13 DE PESO VARIABLE, PREFIJO 02)\nCÓDIGO ${payload.substring(0, 7)} · " +
                "IMPORTE ${amount(payload.substring(7, 12))} · VERIFICADOR ${payload.last()} ✓"))
        }
        if (matches.isEmpty()) {
            out.add(Line(Level.WARN, "NO COINCIDE CON LA FÓRMULA DE T1, T1.2, T1.3, T2 NI T3."))
        }

        // ------------------------------------------------ catálogo
        if (catalog != null) {
            val found = locate(kind, payload, catalog)
            if (found.isNotEmpty()) out.add(Line(Level.INFO, "YA ESTÁ EN TU APP:\n" + found.joinToString("\n")))
        }

        // ------------------------------------------------ armado
        if (kind == BarcodeKind.CODE128) {
            val t1 = runCatching { Code128Codec.encodeStartB(payload).symbols.toList() }.getOrNull()
            val normal = runCatching { Code128Codec.encode(payload).symbols.toList() }.getOrNull()
            val original = runCatching { Code128Codec.encodeT12Digits(payload).symbols.toList() }.getOrNull()
            if (symbols == null) {
                out.add(Line(Level.INFO, "ARMADO: LA CÁMARA SOLO ENTREGA EL CONTENIDO, NO LAS BARRAS. " +
                    "TOCA «VER ARMADO CON FOTO» PARA MEDIRLAS."))
                if (t1 != null) out.add(Line(Level.INFO, "POSIBLE ARMADO T1 (PLU): ${describe(t1)}"))
                if (original != null) out.add(Line(Level.INFO, "POSIBLE ARMADO T1.3 / T3 (NO PLU): ${describe(original)}"))
            } else {
                out.add(Line(Level.INFO, "ARMADO MEDIDO: ${describe(symbols)}"))
                when (symbols) {
                    t1 -> out.add(Line(Level.OK, "MISMO ARMADO QUE T1 (ETIQUETAS «PLU:»)."))
                    original -> out.add(Line(Level.OK, "MISMO ARMADO QUE T1.3, T3 Y EL PNG DE T1.2."))
                    normal -> out.add(Line(Level.OK, "MISMO ARMADO QUE LA IMPRESIÓN DIRECTA DE T1.2."))
                    else -> out.add(Line(Level.WARN, "ARMADO DISTINTO AL DE T1, T1.2, T1.3 Y T3: HECHO CON OTRO SISTEMA."))
                }
            }
        } else {
            out.add(Line(Level.INFO, "ARMADO: ${kind.label} SIEMPRE SE ARMA IGUAL" +
                (if (kind == BarcodeKind.EAN13) " (COMO T2)." else ".")))
        }
        return out
    }

    /** Fórmulas con las que cuadra el código: "T1", "T1.3", "T1.2", "T3", "T2". */
    @JvmStatic
    fun formulas(kind: BarcodeKind, payload: String): List<String> {
        val out = ArrayList<String>()
        if (kind == BarcodeKind.CODE128 && payload.matches(Regex("[0-9]{19}"))) {
            val code = payload.substring(0, 7)
            val t1 = runCatching {
                FormulaEngine.calculateT1(code, payload.substring(7, 13), payload.substring(13, 18))
            }.getOrNull()
            if (t1 == payload) out.add("T1")
            if (FormulaEngine.gs1CheckDigit(payload.substring(0, 18)) == payload.last() - '0') out.add("T1.3")
            val t12 = runCatching {
                FormulaEngine.calculateT12(code, payload.substring(7, 12), payload.substring(12, 13),
                    payload.substring(13, 18), "A").barcodePayload
            }.getOrNull()
            if (t12 == payload) out.add("T1.2")
        }
        if (kind == BarcodeKind.CODE128 && payload.matches(Regex("[0-9]{15}")) &&
            FormulaEngine.gs1CheckDigit(payload.substring(0, 14)) == payload.last() - '0'
        ) out.add("T3")
        if (kind == BarcodeKind.EAN13 && payload.length == 13 && payload.startsWith("02")) out.add("T2")
        return out
    }

    /**
     * Productos de la app con los que coincide el código, con su ubicación:
     * "T1 · PYMAM", "CATÁLOGO · NUEZ"… (T1, T1.2, T1.3, T2 y T3 por su código de
     * producto; el Catálogo por el contenido completo). Lista vacía si no coincide.
     */
    @JvmStatic
    fun locate(kind: BarcodeKind, payload: String, catalog: CatalogStore): List<String> {
        val matches = formulas(kind, payload)
        val found = ArrayList<String>()
        if ("T1" in matches) catalog.t1.filter { it.code == payload.substring(0, 7) }.forEach { found.add("T1 · ${it.name}") }
        if ("T1.3" in matches) catalog.t13.filter { it.code == payload.substring(0, 7) }.forEach { found.add("T1.3 · ${it.name}") }
        if ("T1.2" in matches) catalog.t12.filter { it.first == payload.substring(0, 7) }.forEach { found.add("T1.2 · ${it.name}") }
        if ("T2" in matches) catalog.t2.filter { it.productCode == payload.substring(0, 7) }.forEach { found.add("T2 · ${it.name}") }
        if ("T3" in matches) catalog.t3.filter { it.code == payload.substring(0, 8) }.forEach { found.add("T3 · ${it.name}") }
        catalog.scanned.filter { it.payload == payload }.forEach { found.add("CATÁLOGO · ${it.name}") }
        return found
    }

    /**
     * Texto para la línea verde de un código escaneado: con qué producto coincide y dónde está.
     */
    @JvmStatic
    fun matchSummary(kind: BarcodeKind, payload: String, catalog: CatalogStore): String {
        val found = locate(kind, payload, catalog)
        if (found.isNotEmpty()) {
            return (if (found.size == 1) "COINCIDE CON: " else "COINCIDE CON ${found.size} PRODUCTOS: ") +
                found.joinToString("; ")
        }
        val matches = formulas(kind, payload)
        return if (matches.isEmpty()) "NO COINCIDE CON NINGÚN PRODUCTO DE LA APP."
        else "NO COINCIDE CON NINGÚN PRODUCTO DE LA APP (TIENE LA FORMA DE ${matches.joinToString(", ")})."
    }

    /** "START C → 7 PARES → CODE B → 1 CARÁCTER → STOP" */
    @JvmStatic
    fun describe(symbols: List<Int>): String {
        if (symbols.size < 3) return "?"
        val parts = ArrayList<String>()
        var set = when (symbols[0]) { 103 -> 'A'; 104 -> 'B'; 105 -> 'C'; else -> '?' }
        parts.add("START $set")
        var count = 0
        fun flush() {
            if (count == 0) return
            parts.add(if (set == 'C') "$count ${if (count == 1) "PAR" else "PARES"}"
            else "$count ${if (count == 1) "CARÁCTER" else "CARACTERES"}")
            count = 0
        }
        for (s in symbols.subList(1, symbols.size - 2)) {
            val switch = when {
                s == 99 && set != 'C' -> 'C'
                s == 100 && set != 'B' -> 'B'
                s == 101 && set != 'A' -> 'A'
                else -> null
            }
            if (switch != null) { flush(); set = switch; parts.add("CODE $switch") } else count++
        }
        flush()
        parts.add("STOP")
        return parts.joinToString(" → ")
    }

    private fun amount(digits: String): String {
        val n = digits.toLong()
        return "%d.%02d".format(java.util.Locale.US, n / 100, n % 100)
    }
}
