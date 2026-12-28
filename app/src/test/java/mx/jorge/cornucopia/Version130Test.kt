package mx.jorge.cornucopia

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** 1.30: secciones T en el reloj (campos editables que se guardan en el teléfono) y densidad. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version130Test {
    private lateinit var ctx: Context
    private val sender = Version129Test.FakeSender()
    private val realFactory = PrinterLink.transportFactory

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_reloj", "cornucopia_print_log",
                "cornucopia_product_history"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        WatchLink.sender = sender
        PrinterLink.keepAliveMs = 180_000
        runBlocking { PrinterLink.closeNow() }
        val store = CatalogStore(ctx)
        store.saveT3(CatalogStore.T3Item("t3-1", "BISTEC RES", "02309000", "18.54", "2"))
        store.saveScanned(CatalogStore.ScannedItem("s1", "MEDIA CREMA LALA", "7501020000023", "EAN13", "0.264", "24"))
    }

    @After
    fun tearDown() {
        WatchLink.sender = WatchLink.PlayServicesSender
        runBlocking { PrinterLink.closeNow() }
        PrinterLink.transportFactory = realFactory
    }

    private fun waitUntil(timeoutMs: Long = 20_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3))
            if (System.currentTimeMillis() > deadline) throw AssertionError("no pasó a tiempo")
            Thread.sleep(2)
        }
    }

    private fun order(json: String, path: String = WatchLink.PATH_PRINT) =
        WatchPrinter.Order.fromMessage("nodo", path, json.toByteArray())!!

    @Test
    fun elPaqueteLlevaLasSeccionesYLaSugerida() {
        val pkg = WatchLink.buildPackage(ctx)
        var json: JSONObject? = null
        ZipInputStream(ByteArrayInputStream(pkg.bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name == "catalogo.json") json = JSONObject(String(zip.readBytes(), Charsets.UTF_8))
            }
        }
        val secciones = json!!.getJSONObject("secciones")
        assertEquals(4, secciones.getJSONArray("T1").length())
        assertEquals("PYMAM", secciones.getJSONArray("T1").getJSONObject(0).getString("name"))
        assertEquals("01025", secciones.getJSONArray("T1").getJSONObject(0).getString("weight"))
        assertEquals("P", secciones.getJSONArray("T1.2").getJSONObject(0).getString("suffix"))
        assertEquals("0201088", secciones.getJSONArray("T2").getJSONObject(0).getString("productCode"))
        assertEquals("18.54", secciones.getJSONArray("T3").getJSONObject(0).getString("price"))
        assertEquals(0, secciones.getJSONArray("T1.3").length())
        val sugerida = json!!.getJSONObject("sugerida")
        assertEquals(Recipes.suggestedDensity(ctx, true), sugerida.getInt("CODE128"))
        assertEquals(Recipes.suggestedDensity(ctx, false), sugerida.getInt("EAN"))
        // Un cambio en T1 cambia el paquete.
        val before = pkg.hash
        CatalogStore(ctx).saveT1(CatalogStore.T1Item("t1-1", "PYMAM", "2503538", "003200", "00850"))
        assertTrue(before != WatchLink.buildPackage(ctx).hash)
    }

    @Test
    fun ordenesDeSeccionesT() {
        val t1 = order("""{"pedido":"a","seccion":"T1","id":"t1-1","copias":2,"densidades":[1,2],"campos":{"weight":"00850"}}""")
        assertEquals("T1", t1.section)
        val r1 = WatchPrinter.resolve(ctx, t1)
        assertEquals("2503538003200008502", r1.request.payload)
        assertTrue(r1.request.startB)
        assertFalse(r1.request.t12)
        assertEquals(listOf(1, 2, 1, 2), r1.densities.toList())
        // Sin imprimir todavía no se guarda.
        assertEquals("01025", CatalogStore(ctx).t1.first { it.id == "t1-1" }.weight)
        WatchPrinter.resolve(ctx, t1, save = true)
        assertEquals("00850", CatalogStore(ctx).t1.first { it.id == "t1-1" }.weight)
        assertEquals("00850", ProductHistory.generated(ctx, "T1", "t1-1")?.optString("weight"))

        val t3 = WatchPrinter.resolve(ctx, order("""{"seccion":"T3","id":"t3-1","campos":{"weight":"2.5"}}"""))
        assertEquals(FormulaEngine.calculateT3("02309000", "18.54", "2.5").finalCode, t3.request.payload)
        assertTrue(t3.request.original)
        assertEquals(1, t3.densities.size)

        val t2 = WatchPrinter.resolve(ctx, order("""{"seccion":"T2","id":"t2-1","densidades":[2]}"""))
        assertEquals(BarcodeKind.EAN13, t2.request.kind)
        assertEquals(FormulaEngine.calculateT2("32", "0.95", "0201088").finalCode, t2.request.payload)
        assertEquals(listOf(2), t2.densities.toList())

        val t12 = WatchPrinter.resolve(ctx, order("""{"seccion":"T1.2","id":"t12-1","campos":{"measure":"00400"}}"""))
        assertTrue(t12.request.t12)
        assertTrue(t12.request.displayCode.endsWith("P"))
        assertEquals(FormulaEngine.calculateT12("2503538", "00300", "0", "00400", "P").finalCode, t12.request.displayCode)

        // Densidad elegida en el reloj también en el Catálogo.
        val cat = WatchPrinter.resolve(ctx, order("""{"id":"s1","copias":3,"densidades":[2]}"""))
        assertEquals(listOf(2, 2, 2), cat.densities.toList())

        // Campo inválido: el mismo aviso del teléfono.
        val bad = runCatching { WatchPrinter.resolve(ctx, order("""{"seccion":"T1","id":"t1-1","campos":{"weight":"123"}}""")) }
        assertTrue(bad.exceptionOrNull()?.message.orEmpty().contains("Peso"))

        // La orden viaja al servicio de impresión y regresa igual.
        val back = WatchPrinter.Order.fromJson(t1.toJson())!!
        assertEquals("T1", back.section)
        assertEquals("00850", back.fields?.optString("weight"))
        assertEquals(listOf(1, 2), back.densities?.toList())
    }

    @Test
    fun cambiosDeCamposSinImprimir() {
        WatchLink.markWatchSeen(ctx)
        WatchPrinter.saveFields(ctx, order("""{"pedido":"g1","seccion":"T3","id":"t3-1","campos":{"price":"20","weight":"1.5"}}""",
            WatchLink.PATH_SAVE))
        waitUntil { sender.messages.isNotEmpty() }
        val ok = JSONObject(sender.messages.last().third)
        assertEquals("guardado", ok.getString("fase"))
        assertEquals("T3", ok.getString("seccion"))
        assertEquals("t3-1", ok.getString("id"))
        val saved = CatalogStore(ctx).t3.first { it.id == "t3-1" }
        assertEquals("20", saved.price)
        assertEquals("1.5", saved.weight)

        WatchPrinter.saveFields(ctx, order("""{"pedido":"g2","seccion":"T1","id":"t1-1","campos":{"price":"12"}}""",
            WatchLink.PATH_SAVE))
        waitUntil { sender.messages.size >= 2 }
        val no = JSONObject(sender.messages.last().third)
        assertEquals("no_guardado", no.getString("fase"))
        assertEquals("003200", CatalogStore(ctx).t1.first { it.id == "t1-1" }.price)

        // El reloj recibe el catálogo con el cambio (2 s después del aviso).
        waitUntil(10_000) { sender.data.any { it.first == WatchLink.PATH_CATALOG } }
    }

    @Test
    fun imprimeUnProductoTConDosDensidades() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId)
        PrinterLink.transportFactory = { _, _ -> fake }
        WatchLink.markWatchSeen(ctx)
        val t1 = order("""{"pedido":"p","seccion":"T1","id":"t1-1","copias":2,"densidades":[1,2],"campos":{"weight":"00850"}}""")
        val worker = Thread { runBlocking { WatchPrinter.execute(ctx, t1) } }
        worker.start()
        waitUntil(60_000) { !worker.isAlive }
        waitUntil { sender.messages.any { JSONObject(it.third).getString("fase") == "listo" } }
        val done = JSONObject(sender.messages.first { JSONObject(it.third).getString("fase") == "listo" }.third)
        assertEquals(4, done.getInt("impresas"))
        assertEquals("00850", CatalogStore(ctx).t1.first { it.id == "t1-1" }.weight)
        val last = PrintLog.lastRequest(ctx)!!
        assertEquals("2503538003200008502", last.payload)
        assertEquals(listOf(1, 2, 1, 2), last.densities.toList())
        // El mosaico sabe el patrón para REPETIR.
        waitUntil { sender.data.any { it.first == WatchLink.PATH_LAST } }
        assertEquals("1,2,1,2", sender.data.last { it.first == WatchLink.PATH_LAST }.second["densidades"])
        @Suppress("UNUSED_VARIABLE") val unused = JSONArray()
    }
}
