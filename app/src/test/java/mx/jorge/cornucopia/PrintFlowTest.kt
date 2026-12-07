package mx.jorge.cornucopia

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.muse.niimbot.NiimbotTransport
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Impresión simulada de punta a punta: DirectPrinter → PrintSession → PrinterLink →
 * driver NIIMBOT → impresora simulada (protocolo real) → papel térmico simulado → ZXing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrintFlowTest {

    private lateinit var ctx: Context
    private val factoryCalls = AtomicInteger()

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        PrinterLink.keepAliveMs = 180_000
        runBlocking { PrinterLink.closeNow() }
        factoryCalls.set(0)
    }

    @After
    fun tearDown() {
        runBlocking { PrinterLink.closeNow() }
    }

    class Outcome(val printed: Int, val total: Int, val error: String?, val statuses: List<String>)

    private fun useFakes(vararg fakes: FakeNiimbot) {
        val queue = ArrayDeque(fakes.toList())
        var last: NiimbotTransport = fakes.last()
        PrinterLink.transportFactory = { _, _ ->
            factoryCalls.incrementAndGet()
            val next = queue.removeFirstOrNull() ?: last
            if (!(next as FakeNiimbot).alive) throw com.muse.niimbot.NiimbotException("No NIIMBOT printer could be reached")
            last = next
            next
        }
    }

    private fun print(
        spec: DirectLabels.Spec, densities: IntArray, request: PrintLog.Request? = null,
        printer: DirectPrinter = DirectPrinter(ctx),
    ): Outcome = waitFor(start(spec, densities, request, printer))

    private fun start(
        spec: DirectLabels.Spec, densities: IntArray, request: PrintLog.Request?, printer: DirectPrinter,
    ): Array<Outcome?> {
        val box = arrayOfNulls<Outcome>(1)
        val statuses = ArrayList<String>()
        printer.print(spec, densities, object : DirectPrinter.Callback {
            override fun onStatus(message: String) { statuses.add(message) }
            override fun onDone(printed: Int, total: Int) { box[0] = Outcome(printed, total, null, statuses) }
            override fun onError(message: String, printed: Int, total: Int) { box[0] = Outcome(printed, total, message, statuses) }
        }, request)
        return box
    }

    private fun waitFor(box: Array<Outcome?>, timeoutMs: Long = 40_000): Outcome {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (box[0] == null) {
            // El reloj de Robolectric no avanza solo: los delay() del hilo principal
            // (sondeo de estado cada 90 ms) necesitan que avance junto con el real.
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3))
            if (System.currentTimeMillis() > deadline) throw AssertionError("la impresión no terminó en ${timeoutMs} ms")
            Thread.sleep(2)
        }
        return box[0]!!
    }

    // ------------------------------------------------------------------ productos

    data class Product(val origin: String, val name: String, val payload: String, val display: String,
                       val kind: BarcodeKind, val t12: Boolean, val expected: String = payload)

    private fun products(report: MutableList<String>): List<Product> {
        val store = CatalogStore(ctx)
        val out = ArrayList<Product>()
        for (p in store.t1) {
            val code = FormulaEngine.calculateT1(p.code, p.price, p.weight)
            out.add(Product("T1", p.name, code, code, BarcodeKind.CODE128, false))
        }
        for (p in store.t12) {
            val r = FormulaEngine.calculateT12(p.first, p.second, p.third, p.measure, p.suffix)
            out.add(Product("T1.2", p.name, r.barcodePayload, r.finalCode, BarcodeKind.CODE128, true))
        }
        for (p in store.t2) {
            try {
                val r = FormulaEngine.calculateT2(p.quantity, p.unitPrice, p.productCode)
                out.add(Product("T2", p.name, r.finalCode, r.finalCode, BarcodeKind.EAN13, false))
            } catch (e: Exception) {
                report.add("- T2 **${p.name}** no genera código: ${e.message} (dato de fábrica incompleto)")
            }
        }
        val t13 = FormulaEngine.calculateT13("2503538", "003000", "00785")
        out.add(Product("T3", "T1.3 NO PLU", t13, t13, BarcodeKind.CODE128, false))
        for ((code, price, weight) in listOf(Triple("02309000", "18.54", "2"), Triple("02548400", "23.4457", "3.9"))) {
            val full = FormulaEngine.calculateT3(code, price, weight).finalCode
            out.add(Product("T3", full.takeLast(4), full, full, BarcodeKind.CODE128, false))
        }
        out.add(Product("CATÁLOGO", "EAN13 SUPER", "7501055363056", "7501055363056", BarcodeKind.EAN13, false))
        out.add(Product("CATÁLOGO", "EAN8", "96385074", "96385074", BarcodeKind.EAN8, false))
        out.add(Product("CATÁLOGO", "UPC-A", "036000291452", "036000291452", BarcodeKind.UPCA, false))
        out.add(Product("CATÁLOGO", "UPC-E", "01234565", "01234565", BarcodeKind.UPCE, false))
        out.add(Product("CATÁLOGO", "ALFANUM", "ABC-1234-xyz", "ABC-1234-xyz", BarcodeKind.CODE128, false))
        out.add(Product("CATÁLOGO", "NUM 24", "123456789012345678901234", "123456789012345678901234", BarcodeKind.CODE128, false))
        out.add(Product("CATÁLOGO", "LARGO 27", "CORNUCOPIA-NUEZ-PECANA-2026", "CORNUCOPIA-NUEZ-PECANA-2026", BarcodeKind.CODE128, false))
        return out
    }

    private fun sameCode(decoded: String?, expected: String): Boolean =
        decoded != null && (decoded == expected || decoded == "0$expected" || "0$decoded" == expected)

    // ------------------------------------------------------------------ matriz completa

    @Test
    fun everyProduct_everyPrinter_everyRoll_printsAndReads() {
        val report = ArrayList<String>()
        val failures = ArrayList<String>()
        val prods = products(report)
        report.add("")
        report.add("| Impresora | Rollo | Origen | Producto | Módulo | Largo/centro | Nominal | Se corre | Débil | Peor elemento | Espacio mín. |")
        report.add("|---|---|---|---|---|---|---|---|---|---|---|")
        val rolls = listOf(Triple("092323003", 150, 50), Triple("01222281", 186, 40))
        for (profile in PrinterProfile.values()) for ((chip, total, mm) in rolls) {
            for (p in prods) {
                runBlocking { PrinterLink.closeNow() }
                val fake = FakeNiimbot(profile.modelId, rollBarcode = chip, rollTotal = total, rollUsed = 3)
                useFakes(fake)
                val spec = try {
                    DirectLabels.forBarcode(p.payload, p.display, p.kind, p.t12, p.origin == "T3", p.origin == "T1")
                } catch (e: Exception) {
                    report.add("| ${profile.name} | $mm | ${p.origin} | ${p.name} | — | RECHAZADO: ${e.message} | | | | | |"); continue
                }
                val code128 = p.kind == BarcodeKind.CODE128
                val density = Recipes.factory(profile, mm, if (code128) Symbology.CODE128 else Symbology.EAN).density
                val outcome = print(spec, intArrayOf(density))
                if (outcome.error != null) {
                    val expectedReject = p.name == "LARGO 27" || (p.name == "NUM 24" && profile == PrinterProfile.D110_M && mm == 40)
                    report.add("| ${profile.name} | $mm | ${p.origin} | ${p.name} | — | NO IMPRIME: ${outcome.error} | | | | | |")
                    if (!expectedReject && !outcome.error.contains("demasiado largo")) failures.add("${profile.name}/$mm/${p.name}: ${outcome.error}")
                    continue
                }
                assertTrue("errores de protocolo: ${fake.protocolErrors}", fake.protocolErrors.isEmpty())
                assertEquals(1, fake.pages.size)
                assertEquals(density, fake.pageDensities[0])
                val land = PrintSim.landscape(fake.pages[0])
                assertEquals("largo de página ${profile.name} $mm", profile.labelPx(mm.toDouble()), land[0].size)
                assertEquals(profile.headPx, land.size)

                // Largo y centrado reales de las barras (fila con más transiciones).
                val params = DirectPrinter(ctx).params(spec, 1, density)
                val modules = spec.widths.sum()
                val moduleDots = params.barsLengthMm * profile.dotsPerMm / modules
                var bestY = 0; var bestT = -1
                for (y in land.indices) { var t = 0; for (x in 1 until land[y].size) if (land[y][x] != land[y][x - 1]) t++; if (t > bestT) { bestT = t; bestY = y } }
                val first = land[bestY].indexOfFirst { it }; val last = land[bestY].indexOfLast { it }
                val lengthMm = (last - first + 1) / profile.dotsPerMm
                val leftMm = first / profile.dotsPerMm
                val rightMm = (land[bestY].size - 1 - last) / profile.dotsPerMm
                val centerMm = (leftMm - rightMm) / 2
                if (abs(centerMm - params.offsetMm) > 0.25) failures.add("${profile.name}/$mm/${p.name}: centrado ${"%.2f".format(centerMm)} mm, receta ${params.offsetMm}")
                if (abs(lengthMm - params.barsLengthMm) > 0.35) failures.add("${profile.name}/$mm/${p.name}: largo ${"%.2f".format(lengthMm)} mm, receta ${params.barsLengthMm}")

                val cells = PrintSim.ALL.map { c ->
                    val paper = PrintSim.printPaper(land, c)
                    val (px, size) = PrintSim.scannerView(paper, c)
                    val decoded = PrintSim.decode(px, size[0], size[1])
                    val ok = sameCode(decoded, p.expected)
                    if (c == PrintSim.NOMINAL && !ok) failures.add("${profile.name}/$mm/${p.origin}/${p.name}: no se lee en condición nominal (leyó $decoded)")
                    Pair(ok, if (c == PrintSim.NOMINAL) PrintSim.measure(paper, spec.widths, moduleDots) else null)
                }
                val m = cells[0].second!!
                report.add("| ${profile.name} | $mm | ${p.origin} | ${p.name} | ${"%.3f".format(moduleDots / profile.dotsPerMm)} mm (${"%.2f".format(moduleDots)} pt) | " +
                    "L${"%.1f".format(lengthMm)} C${"%+.2f".format(centerMm)} | " +
                    cells.joinToString(" | ") { if (it.first) "✅" else "❌" } +
                    " | ${if (m.second >= 99) "fusionados (${m.first}/${spec.widths.size})" else "%.2f mód".format(m.second)} | ${"%.2f".format(m.third)} pt |")
            }
        }
        QaReport.section("Impresión simulada: T1, T1.2, T2 y catálogo × impresora × rollo", report)
        assertTrue("Fallas:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    // ------------------------------------------------------------------ conexión

    private fun t1Spec(): DirectLabels.Spec {
        val code = FormulaEngine.calculateT1("2503538", "003200", "01025")
        return DirectLabels.forBarcode(code, code, BarcodeKind.CODE128, false)
    }

    @Test
    fun keepAlive_secondPrintReusesConnection() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId)
        useFakes(fake)
        val t0 = System.currentTimeMillis()
        assertNull(print(t1Spec(), intArrayOf(1)).error)
        val first = System.currentTimeMillis() - t0
        assertTrue(PrinterLink.isOpen)
        val t1 = System.currentTimeMillis()
        val second = print(t1Spec(), intArrayOf(1))
        assertNull(second.error)
        assertNull(print(t1Spec(), intArrayOf(1)).error)
        assertEquals("una sola conexión para tres impresiones", 1, factoryCalls.get())
        assertEquals(3, fake.pages.size)
        assertTrue(second.statuses.any { it.contains("CONEXIÓN ABIERTA") })
        QaReport.section("Conexión persistente", listOf(
            "- 3 impresiones seguidas → ${factoryCalls.get()} conexión. Primera ${first} ms, segunda ${System.currentTimeMillis() - t1} ms (simulado, sin la búsqueda Bluetooth real de 2–6 s).",
        ))
    }

    @Test
    fun keepAlive_expiresAndReconnects() {
        PrinterLink.keepAliveMs = 300
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId)
        useFakes(fake)
        assertNull(print(t1Spec(), intArrayOf(1)).error)
        Thread.sleep(800)
        assertFalse("se suelta sola al vencer el tiempo", PrinterLink.isOpen)
        assertFalse(fake.connected)
        assertNull(print(t1Spec(), intArrayOf(1)).error)
        assertEquals(2, factoryCalls.get())
    }

    @Test
    fun printerTurnedOffBetweenPrints_reconnectsWithoutDuplicates() {
        val first = FakeNiimbot(PrinterProfile.D11_H.modelId).apply { dieAfterJobs = 1 }
        val second = FakeNiimbot(PrinterProfile.D11_H.modelId)
        useFakes(first, second)
        assertNull(print(t1Spec(), intArrayOf(1)).error)
        Thread.sleep(50)
        val t = System.currentTimeMillis()
        val again = print(t1Spec(), intArrayOf(1))
        assertNull("reconecta sola: ${again.error}", again.error)
        assertEquals(1, first.pages.size)
        assertEquals(1, second.pages.size)
        QaReport.section("Impresora apagada entre impresiones", listOf(
            "- La conexión guardada no responde → se descarta y se reconecta sola. Costo extra: ${System.currentTimeMillis() - t} ms (prueba de vida de 2.5 s). Sin etiquetas duplicadas.",
        ))
    }

    @Test
    fun dyingMidBatch_reportsPartialAndClosesLink() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId).apply { dieAfterPages = 1 }
        useFakes(fake, FakeNiimbot(PrinterProfile.D11_H.modelId))
        val req = PrintLog.Request("PYMAM", "x", "x", BarcodeKind.CODE128, false, intArrayOf(1, 2))
        val out = print(t1Spec(), intArrayOf(1, 2), req)
        assertNotNull(out.error)
        assertEquals(2, out.total)
        assertFalse("tras un error la conexión se cierra", PrinterLink.isOpen)
        val hist = PrintLog.entries(ctx)
        QaReport.section("Se apaga a la mitad de D1 & 2", listOf(
            "- Resultado: impresas ${out.printed} de ${out.total}. Mensaje: “${out.error}”.",
            "- Físicamente salió 1 etiqueta (${fake.pages.size}), pero la app cuenta ${out.printed}: la impresora se apagó antes de confirmar el fin del trabajo (PrintEnd).",
            "- Historial: ${hist.take(2).joinToString { (if (it.ok) "✓ " else "✗ ") + it.details }}",
        ))
        assertEquals("la etiqueta que sí salió cuenta como impresa", 1, out.printed)
        assertTrue(hist.first().let { !it.ok })
    }

    @Test
    fun printerErrorOnPage_friendlyMessage() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId).apply { errorOnPage = 1 }
        useFakes(fake)
        val out = print(t1Spec(), intArrayOf(1))
        assertNotNull(out.error)
        assertTrue(out.error!!, out.error!!.contains("tapa"))
        assertEquals(0, out.printed)
    }

    @Test
    fun wrongPrinterModel_isRejectedClearly() {
        useFakes(FakeNiimbot(4096))
        val out = print(t1Spec(), intArrayOf(1))
        assertNotNull(out.error)
        assertTrue(out.error!!, out.error!!.contains("D110_M o D11_H"))
    }

    @Test
    fun printerOff_atFirstConnect() {
        useFakes(FakeNiimbot(PrinterProfile.D11_H.modelId).apply { alive = false })
        val out = print(t1Spec(), intArrayOf(1))
        assertNotNull(out.error)
        assertTrue(out.error!!, out.error!!.contains("impresora"))
        assertFalse(PrinterLink.isOpen)
    }

    @Test
    fun twoScreensPrintingAtOnce_areSerialized() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId)
        useFakes(fake)
        val a = start(t1Spec(), intArrayOf(1), null, DirectPrinter(ctx))
        val b = start(t1Spec(), intArrayOf(2), null, DirectPrinter(ctx))
        val ra = waitFor(a); val rb = waitFor(b)
        assertNull(ra.error); assertNull(rb.error)
        assertEquals(2, fake.pages.size)
        assertTrue(fake.protocolErrors.toString(), fake.protocolErrors.isEmpty())
        assertEquals(listOf(1, 2), fake.pageDensities.toList())
    }

    @Test
    fun sameScreenDoubleTap_secondIgnored() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId)
        useFakes(fake)
        val dp = DirectPrinter(ctx)
        val a = start(t1Spec(), intArrayOf(1), null, dp)
        val b = start(t1Spec(), intArrayOf(1), null, dp)
        waitFor(a)
        repeat(50) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(5)); Thread.sleep(5) }
        assertNull("el segundo toque no hace nada", b[0])
        assertEquals(1, fake.pages.size)
    }

    @Test
    fun rollWithoutChip_uses50mm() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId, rollBarcode = null)
        useFakes(fake)
        assertNull(print(t1Spec(), intArrayOf(1)).error)
        assertEquals(PrinterProfile.D11_H.labelPx(50.0), fake.pages[0].size)
        assertEquals(-1, PrinterStatusStore.remaining(ctx))
    }

    @Test
    fun lowRoll_isDetectedAfterPrinting() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId, rollTotal = 150, rollUsed = 135)
        useFakes(fake)
        assertNull(print(t1Spec(), intArrayOf(1)).error)
        assertEquals(14, PrinterStatusStore.remaining(ctx))
        assertTrue(PrinterStatusStore.rollIsLow(ctx))
        assertTrue(PrinterStatusStore.compactLine(ctx), PrinterStatusStore.compactLine(ctx).contains("14/150"))
    }

    @Test
    fun historyLastRequestAndWidgetImage_afterPrint() {
        useFakes(FakeNiimbot(PrinterProfile.D11_H.modelId))
        val req = PrintLog.Request("PYMAM", "250353800320001025X", "250353800320001025X", BarcodeKind.CODE128, false, intArrayOf(1))
        assertNull(print(t1Spec(), intArrayOf(1), req).error)
        val last = PrintLog.lastRequest(ctx)
        assertNotNull(last)
        assertEquals("PYMAM", last!!.name)
        assertNotNull("imagen para el widget", PrintLog.lastImage(ctx))
        val details = PrintLog.lastDetails(ctx)!!
        assertTrue(details, details.contains("D11_H") && details.contains("50 MM") && details.contains("L47") && details.contains("D1"))
        CornucopiaWidget.updateAll(ctx) // sin widgets puestos: no debe fallar
    }

    @Test
    fun preview_matchesWhatIsPrinted() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId, rollBarcode = "01222281", rollTotal = 186)
        useFakes(fake)
        assertNull(print(t1Spec(), intArrayOf(1)).error)    // aprende impresora y rollo 40 mm
        val dp = DirectPrinter(ctx)
        val preview = dp.preview(t1Spec(), 1)
        assertEquals(PrinterProfile.D11_H.labelPx(40.0) + 6, preview.width)
        assertTrue(dp.previewText(t1Spec()), dp.previewText(t1Spec()).contains("40 MM"))
        // Mismos puntos que la página enviada.
        val land = PrintSim.landscape(fake.pages[0])
        var diff = 0
        for (y in land.indices) for (x in land[0].indices) {
            val black = (preview.getPixel(x + 3, y + 3) and 0xFF) < 128
            if (black != land[y][x]) diff++
        }
        assertEquals("la vista previa es idéntica a lo impreso", 0, diff)
    }
}
