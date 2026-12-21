package mx.jorge.cornucopia

import java.math.BigDecimal

/**
 * Lo que llega del lector Steren es solo texto (los dígitos del código). Aquí se decide qué
 * código es, en qué sección o en el Catálogo ya está, y cómo se reparten sus cifras en los
 * campos de T1, T1.2, T1.3, T2 o T3.
 */
object ScanCode {

    class Read(@JvmField val kind: BarcodeKind, @JvmField val payload: String)

    /** Producto de la app que tiene ese código. section: T1, T1.2, T1.3, T2, T3 o CATÁLOGO. */
    class Match(@JvmField val section: String, @JvmField val id: String, @JvmField val name: String) {
        val label: String get() = "$section · ${if (name.isBlank()) "SIN NOMBRE" else name}"
    }

    /**
     * Texto del lector → código. 13 cifras con verificador correcto: EAN-13; 12 cifras con
     * verificador UPC: el mismo producto como EAN-13 (con 0 adelante, así lo guarda la app);
     * 8 cifras con verificador: EAN-8; cualquier otra cantidad de cifras: CODE 128.
     * null si no es un código de producto (un QR con una dirección, texto…).
     */
    @JvmStatic
    fun classify(raw: String?): Read? {
        if (raw == null) return null
        var text = raw.replace("\u001d", "").trim()
        // Prefijo AIM (]C1, ]E0…) por si el lector lo tiene activado.
        if (Regex("^\\][A-Za-z][0-9A-Za-z]").containsMatchIn(text)) text = text.substring(3)
        if (!text.matches(Regex("[0-9]{6,40}"))) return null
        return when {
            text.length == 13 && eanCheck(text.substring(0, 12)) == text.last() - '0' -> Read(BarcodeKind.EAN13, text)
            text.length == 12 && eanCheck("0" + text.substring(0, 11)) == text.last() - '0' -> Read(BarcodeKind.EAN13, "0$text")
            text.length == 8 && eanCheck(text.substring(0, 7)) == text.last() - '0' -> Read(BarcodeKind.EAN8, text)
            else -> Read(BarcodeKind.CODE128, text)
        }
    }

    /**
     * Lo que leyó la cámara (escáner de Google). UPC-A se toma como EAN-13 con 0 adelante,
     * igual que lo que manda el lector Steren. null si el formato no lo usa la app.
     */
    @JvmStatic
    fun fromCamera(format: Int, raw: String?): Read? {
        if (raw.isNullOrEmpty()) return null
        return when (format) {
            com.google.mlkit.vision.barcode.common.Barcode.FORMAT_EAN_13 -> Read(BarcodeKind.EAN13, raw)
            com.google.mlkit.vision.barcode.common.Barcode.FORMAT_EAN_8 -> Read(BarcodeKind.EAN8, raw)
            com.google.mlkit.vision.barcode.common.Barcode.FORMAT_UPC_A ->
                if (raw.length == 12) Read(BarcodeKind.EAN13, "0$raw") else Read(BarcodeKind.UPCA, raw)
            com.google.mlkit.vision.barcode.common.Barcode.FORMAT_UPC_E -> Read(BarcodeKind.UPCE, raw)
            com.google.mlkit.vision.barcode.common.Barcode.FORMAT_CODE_128 -> Read(BarcodeKind.CODE128, raw)
            else -> null
        }
    }

    /** Verificador EAN/UPC (pesos 3 y 1 desde la derecha). */
    private fun eanCheck(digits: String): Int {
        var sum = 0
        for ((i, c) in digits.reversed().withIndex()) sum += (c - '0') * (if (i % 2 == 0) 3 else 1)
        return (10 - sum % 10) % 10
    }

    /** Mismo código aunque uno venga como UPC-A (12 cifras) y el otro como EAN-13 (0 + 12). */
    @JvmStatic
    fun sameCode(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        if (a == b) return true
        if (a.length == 13 && b.length == 12) return a[0] == '0' && a.substring(1) == b
        if (a.length == 12 && b.length == 13) return b[0] == '0' && b.substring(1) == a
        return false
    }

    /**
     * Dónde está el código: T1, T1.3, T1.2, T2 y T3 por su código de producto (si el código
     * leído tiene la fórmula de esa sección); el Catálogo por el código completo.
     */
    @JvmStatic
    fun matches(kind: BarcodeKind, payload: String, catalog: CatalogStore): List<Match> {
        val formulas = CodeDetails.formulas(kind, payload)
        val out = ArrayList<Match>()
        if ("T1" in formulas) catalog.t1.filter { it.code == payload.substring(0, 7) }.forEach { out.add(Match("T1", it.id, it.name)) }
        if ("T1.3" in formulas) catalog.t13.filter { it.code == payload.substring(0, 7) }.forEach { out.add(Match("T1.3", it.id, it.name)) }
        if ("T1.2" in formulas) catalog.t12.filter { it.first == payload.substring(0, 7) }.forEach { out.add(Match("T1.2", it.id, it.name)) }
        if ("T2" in formulas) catalog.t2.filter { it.productCode == payload.substring(0, 7) }.forEach { out.add(Match("T2", it.id, it.name)) }
        if ("T3" in formulas) catalog.t3.filter { it.code == payload.substring(0, 8) }.forEach { out.add(Match("T3", it.id, it.name)) }
        catalog.scanned.filter { sameCode(it.payload, payload) }.forEach { out.add(Match("CATÁLOGO", it.id, it.name)) }
        return out
    }

    /** Producto del Catálogo con ese código (UPC-A y EAN-13 cuentan como el mismo), o null. */
    @JvmStatic
    fun findInCatalog(catalog: CatalogStore, payload: String): CatalogStore.ScannedItem? =
        catalog.scanned.firstOrNull { sameCode(it.payload, payload) }

    /** Secciones que se ofrecen para un código que no está en ninguna parte. */
    @JvmStatic
    fun addOptions(read: Read): List<String> = when {
        read.kind == BarcodeKind.EAN13 -> listOf("CATÁLOGO", "T2")
        read.kind == BarcodeKind.CODE128 && read.payload.length == 19 -> listOf("T1", "T1.2", "T1.3")
        read.kind == BarcodeKind.CODE128 && read.payload.length == 15 -> listOf("T3")
        else -> listOf("CATÁLOGO")
    }

    // ---------------------------------------------------------------- campos repartidos

    /** T1 y T1.3: 7, 6 y 5 cifras (sin el verificador, que la app vuelve a calcular). */
    @JvmStatic
    fun draftT1(payload: String) = CatalogStore.T1Item("", "", payload.substring(0, 7),
        payload.substring(7, 13), payload.substring(13, 18))

    /** T1.2: 7, 5, 1 y 5 cifras; el sufijo no viene en las barras. */
    @JvmStatic
    fun draftT12(payload: String) = CatalogStore.T12Item("", "", payload.substring(0, 7),
        payload.substring(7, 12), payload.substring(12, 13), payload.substring(13, 18), "")

    /** T3: código de 8 cifras; el importe (6 cifras) queda como precio y el peso en 1. */
    @JvmStatic
    fun draftT3(payload: String) = CatalogStore.T3Item("", "", payload.substring(0, 8),
        money(payload.substring(8, 14)), "1")

    /**
     * T2: código de 7 cifras; el importe (5 cifras) queda en el tercer campo con cantidad 1.
     * Si el importe tiene más de 4 cifras (el tercer campo admite 4), va en el segundo y el
     * tercero queda en 1.
     */
    @JvmStatic
    fun draftT2(payload: String): CatalogStore.T2Item {
        val amount = money(payload.substring(7, 12))
        val digits = amount.count { it.isDigit() }
        return if (digits <= 4) CatalogStore.T2Item("", "", "1", amount, payload.substring(0, 7))
        else CatalogStore.T2Item("", "", amount, "1", payload.substring(0, 7))
    }

    /** "008320" → "83.2"; "000100" → "1". */
    @JvmStatic
    fun money(cents: String): String {
        val value = BigDecimal(cents.toLong()).movePointLeft(2).stripTrailingZeros()
        return if (value.signum() == 0) "0" else value.toPlainString()
    }
}
