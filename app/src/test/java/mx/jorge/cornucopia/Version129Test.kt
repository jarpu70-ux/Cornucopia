package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.zip.ZipInputStream

/** 1.29: enlace con Cornucopia en el reloj (catálogo, última etiqueta e impresiones). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version129Test {
    private lateinit var ctx: Context

    class FakeSender : WatchLink.Sender {
        val data: MutableList<Pair<String, Map<String, Any>>> = Collections.synchronizedList(ArrayList())
        val messages: MutableList<Triple<String, String, String>> = Collections.synchronizedList(ArrayList())
        override fun putData(context: Context, path: String, values: Map<String, Any>) { data.add(path to values) }
        override fun sendMessage(context: Context, nodeId: String, path: String, data: ByteArray) {
            messages.add(Triple(nodeId, path, String(data, Charsets.UTF_8)))
        }
    }

    private val sender = FakeSender()
    private val realFactory = PrinterLink.transportFactory

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_reloj", "cornucopia_print_log"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        WatchLink.sender = sender
        PrinterLink.keepAliveMs = 180_000
        runBlocking { PrinterLink.closeNow() }
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "MEDIA CREMA LALA", "7501020000023", "EAN13", "0.264", "24"))
        store.saveScanned(CatalogStore.ScannedItem("s2", "PYMAM", "2503538003200010251", "CODE128", ""))
        val photo = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2E86C1.toInt()) }
        ProductPhotos.file(ctx, "s1").outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    @After
    fun tearDown() {
        WatchLink.sender = WatchLink.PlayServicesSender
        runBlocking { PrinterLink.closeNow() }
        PrinterLink.transportFactory = realFactory
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                out[e.name] = zip.readBytes()
            }
        }
        return out
    }

    private fun waitUntil(timeoutMs: Long = 20_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3))
            if (System.currentTimeMillis() > deadline) throw AssertionError("no pasó a tiempo")
            Thread.sleep(2)
        }
    }

    @Test
    fun paqueteDelCatalogo() {
        val pkg = WatchLink.buildPackage(ctx)
        assertEquals(2, pkg.products)
        assertEquals(1, pkg.photos)
        val files = unzip(pkg.bytes)
        val json = JSONObject(String(files.getValue("catalogo.json"), Charsets.UTF_8))
        val productos = json.getJSONArray("productos")
        assertEquals(2, productos.length())
        val lala = (0 until productos.length()).map { productos.getJSONObject(it) }.first { it.getString("id") == "s1" }
        assertEquals("MEDIA CREMA LALA", lala.getString("name"))
        assertEquals("7501020000023", lala.getString("payload"))
        assertEquals("EAN13", lala.getString("kind"))
        assertEquals("0.264", lala.getString("weight"))
        assertTrue(lala.getBoolean("foto"))
        assertEquals(pkg.hash, json.getString("hash"))
        val thumb = files.getValue("fotos/s1.jpg")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(thumb, 0, thumb.size, bounds)
        assertTrue("miniatura de ${bounds.outWidth}×${bounds.outHeight}", maxOf(bounds.outWidth, bounds.outHeight) <= WatchLink.THUMB_PX)

        // Mismo catálogo = mismo hash; otro nombre = hash distinto.
        assertEquals(pkg.hash, WatchLink.buildPackage(ctx).hash)
        CatalogStore(ctx).saveScanned(CatalogStore.ScannedItem("s2", "PYMAM CHICO", "2503538003200010251", "CODE128", ""))
        assertNotEquals(pkg.hash, WatchLink.buildPackage(ctx).hash)
    }

    @Test
    fun sinRelojNoSeMandaNada() {
        assertFalse(WatchLink.watchSeen(ctx))
        CatalogBackup.markChanged(ctx)
        WatchLink.lastChanged(ctx)
        Thread.sleep(2_600)
        assertTrue(sender.data.isEmpty())
    }

    @Test
    fun conRelojSoloSeMandaSiCambia() {
        WatchLink.markWatchSeen(ctx)
        WatchLink.pushCatalog(ctx, false)
        WatchLink.pushCatalog(ctx, false)
        assertEquals(1, sender.data.count { it.first == WatchLink.PATH_CATALOG })
        val values = sender.data.first().second
        assertTrue(values["paquete"] is ByteArray)
        CatalogStore(ctx).saveScanned(CatalogStore.ScannedItem("s3", "NUEVO", "7501045400860", "EAN13", "0.35"))
        WatchLink.pushCatalog(ctx, false)
        assertEquals(2, sender.data.count { it.first == WatchLink.PATH_CATALOG })
        // El aviso de cambio (markChanged) llega solo, 2 s después.
        CatalogStore(ctx).saveScanned(CatalogStore.ScannedItem("s4", "OTRO", "7501079011001", "EAN13", "0.19"))
        CatalogBackup.markChanged(ctx)
        val deadline = System.currentTimeMillis() + 8_000
        while (sender.data.count { it.first == WatchLink.PATH_CATALOG } < 3 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(3, sender.data.count { it.first == WatchLink.PATH_CATALOG })
    }

    @Test
    fun ordenesDelReloj() {
        val print = WatchPrinter.Order.fromMessage("nodo", WatchLink.PATH_PRINT,
            """{"id":"s1","copias":3,"pedido":"p1"}""".toByteArray())!!
        assertFalse(print.repeat)
        assertEquals(3, print.copies)
        val resolved = WatchPrinter.resolve(ctx, print)
        assertEquals("MEDIA CREMA LALA", resolved.name)
        assertEquals(3, resolved.densities.size)
        val suggested = Recipes.suggestedDensity(ctx, false)
        assertTrue(resolved.densities.all { it == suggested })

        val tooMany = WatchPrinter.Order.fromMessage("nodo", WatchLink.PATH_PRINT, """{"id":"s1","copias":99}""".toByteArray())!!
        assertEquals(WatchPrinter.MAX_COPIES, tooMany.copies)

        val repeat = WatchPrinter.Order.fromMessage("nodo", WatchLink.PATH_REPEAT, """{"copias":2,"pedido":"p2"}""".toByteArray())!!
        assertTrue(repeat.repeat)
        val noLast = runCatching { WatchPrinter.resolve(ctx, repeat) }.exceptionOrNull()
        assertTrue(noLast?.message.orEmpty().contains("AÚN NO HAY IMPRESIONES"))
        PrintLog.setLastRequest(ctx, PrintLog.Request("PYMAM", "2503538003200010251", "2503538003200010251",
            BarcodeKind.CODE128, false, intArrayOf(1, 2)))
        val again = WatchPrinter.resolve(ctx, repeat)
        assertEquals(listOf(1, 2), again.densities.toList())

        val gone = WatchPrinter.Order.fromMessage("nodo", WatchLink.PATH_PRINT, """{"id":"zzz"}""".toByteArray())!!
        assertTrue(runCatching { WatchPrinter.resolve(ctx, gone) }.exceptionOrNull()?.message.orEmpty().contains("YA NO ESTÁ"))

        // La orden viaja al servicio y regresa igual.
        val back = WatchPrinter.Order.fromJson(print.toJson())!!
        assertEquals("nodo", back.nodeId); assertEquals("s1", back.id); assertEquals(3, back.copies); assertEquals("p1", back.pedido)
    }

    @Test
    fun sinPermisoDeBluetoothAvisaAlReloj() {
        val order = WatchPrinter.Order("nodo", false, "s1", 1, "p3")
        WatchPrinter.handle(ctx, order)
        waitUntil { sender.messages.isNotEmpty() }
        val reply = JSONObject(sender.messages.last().third)
        assertEquals("error", reply.getString("fase"))
        assertEquals("p3", reply.getString("pedido"))
        assertTrue(reply.getString("mensaje").contains("PERMISO"))
        assertTrue(WatchLink.watchSeen(ctx))
    }

    @Test
    fun imprimeLoQuePideElRelojYLeAvisa() {
        val fake = FakeNiimbot(PrinterProfile.D11_H.modelId)
        PrinterLink.transportFactory = { _, _ -> fake }
        WatchLink.markWatchSeen(ctx)
        val order = WatchPrinter.Order("nodo", false, "s1", 2, "p4")
        val worker = Thread { runBlocking { WatchPrinter.execute(ctx, order) } }
        worker.start()
        waitUntil(60_000) { !worker.isAlive }
        waitUntil { sender.messages.any { JSONObject(it.third).getString("fase") == "listo" } }
        val phases = sender.messages.map { JSONObject(it.third).getString("fase") }
        assertEquals("imprimiendo", phases.first())
        val done = JSONObject(sender.messages.first { JSONObject(it.third).getString("fase") == "listo" }.third)
        assertEquals("p4", done.getString("pedido"))
        assertEquals(2, done.getInt("impresas"))
        assertEquals("D11_H", done.getString("impresora"))
        assertTrue(sender.messages.all { it.first == "nodo" && it.second == WatchLink.PATH_STATUS })
        assertEquals("MEDIA CREMA LALA", PrintLog.lastRequest(ctx)?.name)
        // El mosaico recibe la última etiqueta con su PNG.
        waitUntil { sender.data.any { it.first == WatchLink.PATH_LAST } }
        val last = sender.data.last { it.first == WatchLink.PATH_LAST }.second
        assertEquals("MEDIA CREMA LALA", last["nombre"])
        assertEquals(2, last["copias"])
        val png = last["etiqueta"] as ByteArray
        assertNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
    }

    @Test
    fun estadoCorto() {
        assertEquals("IMPRIMIENDO 1 DE 2", WatchPrinter.shortStatus("Imprimiendo 1 de 2: EAN-13 7501020000023"))
        assertEquals("IMPRESORA CONECTADA", WatchPrinter.shortStatus("CONEXIÓN ABIERTA: D11_H · ETIQUETA 50 MM"))
        assertEquals("CONECTANDO CON LA IMPRESORA NIIMBOT…", WatchPrinter.shortStatus("Conectando con la impresora NIIMBOT…"))
    }
}
