package mx.jorge.cornucopia

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.muse.niimbot.RfidInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LogicTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val rnd = Random(20261204)

    private fun digits(n: Int) = (1..n).map { '0' + rnd.nextInt(10) }.joinToString("")

    private fun expectError(block: () -> Unit) {
        try { block(); fail("se esperaba un error") } catch (_: IllegalArgumentException) {}
    }

    // ---------------------------------------------------------------- fórmulas

    @Test
    fun t1_checkDigit_matchesIndependentOracle() {
        repeat(5000) {
            val code = digits(7); val price = digits(6); val weight = digits(5)
            val base = code + price + weight
            var sum = 0
            base.forEachIndexed { i, c -> sum += (c - '0') * (if (i % 2 == 0) 3 else 1) }
            val expected = base + ((10 - sum % 10) % 10)
            assertEquals(expected, FormulaEngine.calculateT1(code, price, weight))
        }
        assertEquals("2503538003200010259".length, FormulaEngine.calculateT1("2503538", "003200", "01025").length)
    }

    @Test
    fun t1_rejectsBadInput() {
        expectError { FormulaEngine.calculateT1("250353", "003200", "01025") }
        expectError { FormulaEngine.calculateT1("25035A8", "003200", "01025") }
        expectError { FormulaEngine.calculateT1("2503538", "3200", "01025") }
        expectError { FormulaEngine.calculateT1("2503538", "003200", "1025") }
        expectError { FormulaEngine.calculateT1(null, "003200", "01025") }
        expectError { FormulaEngine.calculateT1("2503538", "003200", "0102 ") }
        expectError { FormulaEngine.calculateT1("２５０３５３８", "003200", "01025") } // dígitos de ancho completo
    }

    @Test
    fun t12_payloadAndSuffix() {
        val r = FormulaEngine.calculateT12("2503538", "00300", "0", "00322", "P")
        assertEquals(19, r.barcodePayload.length)
        assertEquals(r.barcodePayload + "P", r.finalCode)
        expectError { FormulaEngine.calculateT12("2503538", "00300", "0", "00322", "PP") }
        expectError { FormulaEngine.calculateT12("2503538", "00300", "0", "00322", "-") }
        expectError { FormulaEngine.calculateT12("2503538", "00300", "0", "00322", null) }
        // El patrón T1.2 decodifica a los mismos dígitos.
        val enc = Code128Codec.encodeT12Digits(r.barcodePayload)
        assertEquals(r.barcodePayload, Code128Codec.decodeAndValidate(enc.symbols))
    }

    @Test
    fun t2_amountsAndLimits() {
        assertEquals("02563", FormulaEngine.calculateT2("55", "0.466", "0201058").amountDigits) // 25.63
        assertEquals("03040", FormulaEngine.calculateT2("32", "0.95", "0201088").amountDigits)
        assertEquals("00000", FormulaEngine.calculateT2("0", "1", "0201088").amountDigits)
        assertEquals(13, FormulaEngine.calculateT2("88", "1,02", "0201814").finalCode.length) // coma decimal
        expectError { FormulaEngine.calculateT2("1000", "100", "0201088") }   // 100000.00 no cabe
        expectError { FormulaEngine.calculateT2("-5", "1", "0201088") }
        expectError { FormulaEngine.calculateT2("5", "", "0201088") }
        expectError { FormulaEngine.calculateT2("5", "12345", "0201088") }   // 5 cifras de precio
        expectError { FormulaEngine.calculateT2("1e3", "1", "0201088") }
        // Redondeo HALF_UP en la frontera de medio centavo.
        assertEquals("00001", FormulaEngine.calculateT2("1", "0.005", "0201088").amountDigits)
    }

    @Test
    fun t3_amountRoundingAndGs1CheckDigit() {
        // Los cinco códigos reales: el verificador GS1 coincide.
        val real = listOf("025121000017450", "025119000027241", "026645000107021",
            "025484000091159", "023090000037084")
        for (code in real) assertEquals(code.last() - '0', FormulaEngine.gs1CheckDigit(code.substring(0, 14)))
        // Ejemplo del usuario: 23.4457 → 23.45 → 002345.
        assertEquals("002345", FormulaEngine.calculateT3("02548400", "23.4457", "1").amountDigits)
        assertEquals("002345", FormulaEngine.calculateT3("02548400", "1", "23.4457").amountDigits)
        assertEquals("002344", FormulaEngine.calculateT3("02548400", "23.4449", "1").amountDigits)
        assertEquals("002345", FormulaEngine.calculateT3("02548400", "23.445", "1").amountDigits)
        assertEquals("000911", FormulaEngine.calculateT3("02548400", "91.1", "0,1").amountDigits)
        assertEquals("999999", FormulaEngine.calculateT3("02548400", "9999.99", "1").amountDigits)
        assertEquals("000000", FormulaEngine.calculateT3("02548400", "0", "5").amountDigits)
        // Código completo = código + importe + verificador.
        assertEquals("025484000091159", FormulaEngine.calculateT3("02548400", "91.15", "1").finalCode)
        assertEquals("023090000037084", FormulaEngine.calculateT3("02309000", "18.54", "2").finalCode)
        repeat(3000) {
            val c = digits(8)
            val p = "${rnd.nextInt(500)}.${digits(2)}"; val w = "${rnd.nextInt(20)}.${digits(3)}"
            val cents = java.math.BigDecimal(p).multiply(java.math.BigDecimal(w))
                .setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).toInt()
            val base = c + "%06d".format(cents)
            var sum = 0
            base.reversed().forEachIndexed { i, ch -> sum += (ch - '0') * (if (i % 2 == 0) 3 else 1) }
            assertEquals(base + ((10 - sum % 10) % 10), FormulaEngine.calculateT3(c, p, w).finalCode)
        }
        expectError { FormulaEngine.calculateT3("0254840", "1", "1") }        // 7 dígitos
        expectError { FormulaEngine.calculateT3("0254840A", "1", "1") }
        expectError { FormulaEngine.calculateT3("02548400", "", "1") }
        expectError { FormulaEngine.calculateT3("02548400", "1", "abc") }
        expectError { FormulaEngine.calculateT3("02548400", "-1", "1") }
        expectError { FormulaEngine.calculateT3("02548400", "10000", "1") }   // no cabe en 6 posiciones
        expectError { FormulaEngine.calculateT3("02548400", "9999.995", "1") } // redondea a 10000.00
        // El PNG usa el patrón de las etiquetas originales: Start C, 7 pares, Code B, dígito.
        val enc = Code128Codec.encodeT12Digits("023090000037084")
        assertEquals(listOf(105, 2, 30, 90, 0, 0, 37, 8, 100, 20, 47, 106), enc.symbols.toList())
        // La impresión directa de T3 usa exactamente esas barras.
        val spec = DirectLabels.forBarcode("023090000037084", "023090000037084", BarcodeKind.CODE128, false, true)
        assertEquals(listOf(105, 2, 30, 90, 0, 0, 37, 8, 100, 20, 47, 106), symbolsFromWidths(spec.widths))
    }

    @Test
    fun codeDetails_formulasAndArmado() {
        fun text(lines: List<CodeDetails.Line>) = lines.joinToString("\n") { it.text }
        val t1 = FormulaEngine.calculateT1("2503538", "003200", "01025")
        val a1 = text(CodeDetails.analyze(BarcodeKind.CODE128, t1, null, null))
        assertTrue(a1, a1.contains("COINCIDE CON LA FÓRMULA DE T1") && a1.contains("LA CÁMARA SOLO ENTREGA"))
        val m1 = text(CodeDetails.analyze(BarcodeKind.CODE128, t1, Code128Codec.encodeStartB(t1).symbols.toList(), null))
        assertTrue(m1, m1.contains("MISMO ARMADO QUE T1 (ETIQUETAS"))
        assertEquals("START B → 1 CARÁCTER → CODE C → 9 PARES → STOP",
            CodeDetails.describe(Code128Codec.encodeStartB(t1).symbols.toList()))
        // Las etiquetas «PLU:» reales medidas en las fotos.
        assertEquals(listOf(104, 18, 99, 50, 36, 56, 1, 60, 0, 0, 25, 9, 21, 106),
            Code128Codec.encodeStartB("2503656016000002509").symbols.toList())
        assertEquals(listOf(104, 18, 99, 50, 24, 28, 2, 49, 0, 0, 32, 67, 58, 106),
            Code128Codec.encodeStartB("2502428024900003267").symbols.toList())
        // T1 de Cornucopia (PNG e impresión directa) usa ese armado.
        val spec1 = DirectLabels.forBarcode(t1, t1, BarcodeKind.CODE128, false, false, true)
        assertEquals(Code128Codec.encodeStartB(t1).symbols.toList(), symbolsFromWidths(spec1.widths))

        val t12 = FormulaEngine.calculateT12("2503538", "00300", "0", "00322", "P").barcodePayload
        assertTrue(text(CodeDetails.analyze(BarcodeKind.CODE128, t12, null, null)).contains("T1.2"))

        val t3 = "025119000027241"
        val sym = Code128Codec.encodeT12Digits(t3).symbols.toList()
        val a3 = text(CodeDetails.analyze(BarcodeKind.CODE128, t3, sym, null))
        assertTrue(a3, a3.contains("COINCIDE CON LA FÓRMULA DE T3") && a3.contains("IMPORTE 27.24") &&
            a3.contains("MISMO ARMADO QUE T1.3, T3"))
        assertEquals("START C → 7 PARES → CODE B → 1 CARÁCTER → STOP", CodeDetails.describe(sym))
        // Armado ajeno: todo en juego B.
        val allB = listOf(104) + t3.map { it.code - 32 } + listOf(0, 106)
        assertTrue(text(CodeDetails.analyze(BarcodeKind.CODE128, t3, allB, null)).contains("ARMADO DISTINTO"))

        val t2 = FormulaEngine.calculateT2("32", "0.95", "0201088").finalCode
        val a2 = text(CodeDetails.analyze(BarcodeKind.EAN13, t2, null, null))
        assertTrue(a2, a2.contains("FORMA DE T2") && a2.contains("IMPORTE 30.40"))

        val none = text(CodeDetails.analyze(BarcodeKind.CODE128, "ABC-1234", null, null))
        assertTrue(none, none.contains("NO COINCIDE"))
    }

    @Test
    fun t13_matchesTheSixNoPluLabels() {
        val real = listOf("2503524009200012003", "2503524009200010153", "2503538003000009051",
            "2503538003000008658", "2503538003000007859", "2503538003000007507")
        for (c in real) assertEquals(c, FormulaEngine.calculateT13(c.substring(0, 7), c.substring(7, 13), c.substring(13, 18)))
        // T1 (fórmula anterior) da otro verificador para estas mismas etiquetas.
        assertEquals('7', FormulaEngine.calculateT1("2503538", "003000", "00905").last())
        expectError { FormulaEngine.calculateT13("250353", "003000", "00905") }
        // Armado de las etiquetas reales: START C → 9 pares → CODE B → último dígito.
        val c = "2503538003000007859"
        assertEquals(listOf(105, 25, 3, 53, 80, 3, 0, 0, 7, 85, 100, 25, 48, 106), Code128Codec.encodeT12Digits(c).symbols.toList())
        val spec = DirectLabels.forBarcode(c, c, BarcodeKind.CODE128, false, true)
        assertEquals("START C → 9 PARES → CODE B → 1 CARÁCTER → STOP", CodeDetails.describe(symbolsFromWidths(spec.widths)))
        val d = CodeDetails.analyze(BarcodeKind.CODE128, c, Code128Codec.encodeT12Digits(c).symbols.toList(), null)
            .joinToString("\n") { it.text }
        assertTrue(d, d.contains("T1.3") && d.contains("MISMO ARMADO QUE T1.3"))
    }

    @Test
    fun codeDetails_findsSavedProducts() {
        val store = CatalogStore(ctx)
        store.saveT3(CatalogStore.T3Item("x", "POLLHIGA", "02511900", "41.9", "0.65"))
        val t3 = FormulaEngine.calculateT3("02511900", "41.9", "0.65").finalCode
        val a = CodeDetails.analyze(BarcodeKind.CODE128, t3, null, store).joinToString("\n") { it.text }
        assertTrue(a, a.contains("T3 · POLLHIGA"))
    }

    @Test
    fun ean13_checkDigit() {
        assertEquals("7501055363056", Ean13Codec.appendCheckDigit("750105536305"))
        repeat(2000) {
            val d = digits(12)
            var s = 0
            d.forEachIndexed { i, c -> s += (c - '0') * (if (i % 2 == 0) 1 else 3) }
            assertEquals(d + ((10 - s % 10) % 10), Ean13Codec.appendCheckDigit(d))
            Ean13Codec.validate(Ean13Codec.appendCheckDigit(d))
        }
        expectError { Ean13Codec.validate("7501055363057") }
    }

    // ---------------------------------------------------------------- CODE 128

    /** Decodificador independiente: anchos → símbolos con la tabla oficial. */
    private fun symbolsFromWidths(widths: List<Int>): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < widths.size) {
            val n = if (widths.size - i == 7) 7 else 6
            val pattern = widths.subList(i, i + n).joinToString("")
            val idx = Code128Codec.PATTERNS.indexOf(pattern)
            assertTrue("patrón desconocido $pattern", idx >= 0)
            out.add(idx); i += n
        }
        return out
    }

    @Test
    fun code128_roundTrip_randomPayloads() {
        val printable = (32..126).map { it.toChar() }
        repeat(3000) { k ->
            val payload = if (k % 2 == 0) digits(1 + rnd.nextInt(30))
            else (1..(1 + rnd.nextInt(20))).map { printable[rnd.nextInt(printable.size)] }.joinToString("")
            val spec = DirectLabels.forBarcode(payload, payload, BarcodeKind.CODE128, false)
            assertEquals(0, spec.widths.size % 6 - 1) // 6 por símbolo + 7 del Stop = 6n+1
            val symbols = symbolsFromWidths(spec.widths)
            assertEquals(payload, Code128Codec.decodeAndValidate(symbols))
            // Cada símbolo suma 11 módulos (Stop 13).
            var i = 0
            while (i < spec.widths.size) {
                val n = if (spec.widths.size - i == 7) 7 else 6
                assertEquals(if (n == 7) 13 else 11, spec.widths.subList(i, i + n).sum()); i += n
            }
        }
    }

    @Test
    fun code128_rejectsNonPrintable() {
        expectError { Code128Codec.encode("") }
        expectError { Code128Codec.encode("ÑANDÚ") }
        expectError { Code128Codec.encode("A\tB") }
    }

    // ---------------------------------------------------------------- búsqueda

    @Test
    fun search_textAndWeight() {
        assertEquals("NUEZ PECANA", Search.normalize("  Nuéz   pecana "))
        assertTrue(Search.matchesText("pecana nuez", "NUEZ PECANA 500"))
        assertTrue(Search.matchesText("ñ", "PIÑA")) // ñ → n sin tilde… y la consulta igual
        assertTrue(Search.matchesText("", "X"))
        assertFalse(Search.matchesText("almendra", "NUEZ PECANA"))
        assertTrue(Search.matchesText("7501", "COCA", "7501055363057"))
        assertEquals(1.5, Search.parseNumber("1,5")!!, 1e-9)
        assertEquals(0.5, Search.parseNumber(".5")!!, 1e-9)
        assertEquals(5.0, Search.parseNumber("5.")!!, 1e-9)
        assertNull(Search.parseNumber("1e3"))
        assertNull(Search.parseNumber("NaN"))
        assertNull(Search.parseNumber("Infinity"))
        assertNull(Search.parseNumber("1.2.3"))
        assertNull(Search.parseNumber("-5"))
        assertNull(Search.parseNumber(null))
        assertEquals(20.0, Search.weightDiff("100", "120")!!, 1e-9)
        assertEquals(-20.0, Search.weightDiff("100", "80")!!, 1e-9)
        assertNull(Search.weightDiff("100", "120.01"))
        assertNull(Search.weightDiff("100", ""))
        assertNull(Search.weightDiff("abc", "100"))
    }

    // ---------------------------------------------------------------- rollos

    private fun rfid(code: String, total: Int) = RfidInfo("u", code, "s", total, 0, 1)

    @Test
    fun rollDetector_priorities() {
        assertNull(RollDetector.labelLengthMm(ctx, null))
        assertEquals(50, RollDetector.labelLengthMm(ctx, rfid("092323003", 150)))
        assertEquals(40, RollDetector.labelLengthMm(ctx, rfid("01222281", 186)))
        assertEquals(30, RollDetector.labelLengthMm(ctx, rfid("T15*30-210", 210)))
        assertEquals(50, RollDetector.labelLengthMm(ctx, rfid("XYZ", 125)))
        assertEquals(40, RollDetector.labelLengthMm(ctx, rfid("XYZ", 160)))
        assertNull(RollDetector.labelLengthMm(ctx, rfid("XYZ", 999)))
        // Lo aprendido gana sobre lo conocido.
        RollDetector.learn(ctx, "092323003", 40)
        assertEquals(40, RollDetector.labelLengthMm(ctx, rfid("092323003", 150)))
        RollDetector.learn(ctx, "   ", 40) // vacío: se ignora
        // Un tamaño absurdo en el código no se usa.
        assertNull(RollDetector.labelLengthMm(ctx, rfid("12*999", 7)))
    }

    @Test
    fun recipes_lengthScalesForShortEan() {
        val base = DirectPrinter(ctx).params(DirectLabels.forBarcode("96385074", "96385074", BarcodeKind.EAN8, false), 1, 1)
        val applied = Recipes.applyTo(ctx, base, PrinterProfile.D11_H, 50)
        assertEquals(38.0 * 67 / 95, applied.barsLengthMm, 1e-6)
        assertEquals(50.0, applied.labelMm, 1e-9)
    }
}
