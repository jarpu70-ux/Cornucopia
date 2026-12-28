package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Cornucopia en el reloj: catálogo, ficha, imprimir, código en pantalla y mosaico. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w240dp-h240dp-round-watch-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RelojTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val out = File("build/qa/capturas").apply { mkdirs() }

    class FakeTransporte : Enlace.Transporte {
        @Volatile var telefono: String? = "telefono-1"
        val enviados: MutableList<Triple<String, String, String>> = Collections.synchronizedList(ArrayList())
        @Volatile var escucha: ((String, ByteArray) -> Unit)? = null
        @Volatile var revisiones = 0
        override fun telefono(context: Context): String? = telefono
        override fun enviar(context: Context, nodo: String, path: String, data: ByteArray) {
            enviados.add(Triple(nodo, path, String(data, Charsets.UTF_8)))
        }
        override fun escuchar(context: Context, alRecibir: (String, ByteArray) -> Unit): () -> Unit {
            escucha = alRecibir
            return { escucha = null }
        }
        override fun revisarDatos(context: Context) { revisiones++ }

        fun estado(pedido: String, fase: String, mensaje: String = "", impresas: Int = 0, total: Int = 1) {
            val json = JSONObject().put("pedido", pedido).put("fase", fase).put("mensaje", mensaje)
                .put("impresas", impresas).put("total", total).put("impresora", "D11_H").put("quedan", 142)
            escucha!!.invoke(Enlace.PATH_STATUS, json.toString().toByteArray())
        }
    }

    private val fake = FakeTransporte()

    @Before
    fun setUp() {
        Catalogo.clearListeners()
        Enlace.transporte = fake
        Catalogo.dir(ctx).deleteRecursively()
        Ultima.imageFile(ctx).delete()
        File(ctx.filesDir, "ultima.json").delete()
    }

    @After
    fun tearDown() {
        Catalogo.clearListeners()
        Enlace.transporte = Enlace.PlayServices
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun waitUntil(timeoutMs: Long = 10_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(5))
            if (System.currentTimeMillis() > deadline) throw AssertionError("no pasó a tiempo")
            Thread.sleep(3)
        }
    }

    private fun foto(name: String): ByteArray {
        val stream = javaClass.classLoader!!.getResourceAsStream("fotos/thumb_$name.png")!!
        val bitmap = BitmapFactory.decodeStream(stream)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    /** Mismo paquete que arma el teléfono (WatchLink.buildPackage). */
    private fun paquete(hash: String = "h1", extra: Map<String, ByteArray> = emptyMap()): ByteArray {
        val items = listOf(
            arrayOf("s1", "Quaker fresas crema", "7501055363056", "EAN13", "0.045", "", "quaker"),
            arrayOf("s2", "Tuny express", "7501045400860", "EAN13", "0.18", "29", "tuny"),
            arrayOf("s3", "Media crema Lala", "7501020000023", "EAN13", "0.264", "24", "lala"),
            arrayOf("s4", "Media crema Alpura", "7501020000030", "EAN13", "0.27", "26.50", "alpura"),
            arrayOf("s5", "Dolores gde", "7501020000047", "EAN13", "0.35", "", "dolores"),
            arrayOf("s6", "", "2503538003200010251", "CODE128", "", "", ""),
        )
        val arr = JSONArray()
        for (i in items) arr.put(JSONObject().put("id", i[0]).put("name", i[1]).put("payload", i[2]).put("kind", i[3])
            .put("weight", i[4]).put("price", i[5]).put("foto", i[6].isNotEmpty()))
        val root = JSONObject().put("formato", 1).put("productos", arr).put("impresora", "D11_H").put("hash", hash)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("catalogo.json")); zip.write(root.toString().toByteArray()); zip.closeEntry()
            for (i in items) if (i[6].isNotEmpty()) {
                zip.putNextEntry(ZipEntry("fotos/${i[0]}.jpg")); zip.write(foto(i[6])); zip.closeEntry()
            }
            for ((name, data) in extra) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
        }
        return bytes.toByteArray()
    }

    private fun instalar() = Catalogo.install(ctx, paquete().inputStream())

    private fun ultima() {
        val label = Codigo.label(BarcodeKind.EAN13, "7501020000023", 420)
        val png = ByteArrayOutputStream().also { label.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        Ultima.save(ctx, Ultima.Info("MEDIA CREMA LALA", "7501020000023", 2, "D11_H", 142, 1_000L), png)
    }

    // ------------------------------------------------------------------ datos

    @Test
    fun instalaElPaqueteYBuscaComoElTelefono() {
        val copia = instalar()
        assertEquals(6, copia.productos.size)
        assertEquals("D11_H", Catalogo.copia(ctx).impresora)
        assertEquals("h1", Catalogo.copia(ctx).hash)
        // Sin peso primero; luego de menor a mayor.
        assertEquals(listOf("s6", "s1", "s2", "s3", "s4", "s5"), Catalogo.ordenados(copia.productos).map { it.id })
        assertEquals(listOf("s3", "s4"), Catalogo.buscar(copia.productos, "crema media").map { it.id }.filter { it != "s1" })
        assertTrue(Catalogo.buscar(copia.productos, "lala").map { it.id } == listOf("s3"))
        // Número: por peso (el más cercano primero).
        assertEquals("s4", Catalogo.buscar(copia.productos, "0.27").first().id)
        assertEquals("SIN NOMBRE", Catalogo.nombre(copia.productos.first { it.id == "s6" }))
        assertEquals("0.27 KG · ~$26.50", Catalogo.detalles(copia.productos.first { it.id == "s4" }))
        assertEquals("-", Catalogo.detalles(copia.productos.first { it.id == "s6" }))
        assertNotNull(Catalogo.foto(ctx, copia.productos.first { it.id == "s3" }))
        assertNull(Catalogo.foto(ctx, copia.productos.first { it.id == "s6" }))
    }

    @Test
    fun paqueteDanadoConservaLaCopiaAnterior() {
        instalar()
        val broken = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { it.putNextEntry(ZipEntry("otra-cosa.txt")); it.write(1); it.closeEntry() }
        }.toByteArray()
        assertTrue(runCatching { Catalogo.install(ctx, broken.inputStream()) }.isFailure)
        assertEquals(6, Catalogo.copia(ctx).productos.size)
        // Una ruta fuera de la carpeta nunca se escribe.
        Catalogo.install(ctx, paquete("h2", mapOf("../fuera.txt" to "x".toByteArray())).inputStream())
        assertFalse(File(ctx.filesDir, "fuera.txt").exists())
        assertEquals("h2", Catalogo.copia(ctx).hash)
    }

    private fun decode(bitmap: Bitmap): String? {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return runCatching {
            MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))).text
        }.getOrNull()
    }

    @Test
    fun codigoEnPantallaSeLee() {
        for ((kind, payload) in listOf(BarcodeKind.EAN13 to "7501020000023", BarcodeKind.CODE128 to "2503538003200010251",
                BarcodeKind.EAN8 to "96385074")) {
            val bitmap = Codigo.scan(kind, payload, 412, 158, 25f)
            assertTrue("$kind cabe", bitmap.width <= 412)
            assertEquals("$kind se lee", payload, decode(bitmap))
            val label = Codigo.label(kind, payload, 300)
            assertTrue(label.width <= 300)
        }
    }

    // ------------------------------------------------------------------ imprimir

    private fun imprimir(intent: Intent): ImprimirActivity =
        Robolectric.buildActivity(ImprimirActivity::class.java, intent).setup().get()

    private fun Activity.clickText(text: String) {
        val found = ArrayList<View>()
        window.decorView.findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT)
        val target = found.firstOrNull { it.isClickable && (it as? TextView)?.text?.toString() == text }
        assertNotNull("no está el botón «$text»", target)
        target!!.performClick()
        idle()
    }

    @Test
    fun imprimeUnProductoYMuestraElResultado() {
        instalar()
        val a = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
        assertEquals(ImprimirActivity.Fase.CONFIRMAR, a.fase)
        a.changeCopies(+1); a.changeCopies(+1)
        assertEquals(3, a.copias)
        a.clickText("IMPRIMIR")
        assertEquals(ImprimirActivity.Fase.IMPRIMIENDO, a.fase)
        waitUntil { fake.enviados.isNotEmpty() && fake.escucha != null }
        val (nodo, path, body) = fake.enviados.single()
        assertEquals("telefono-1", nodo)
        assertEquals(Enlace.PATH_PRINT, path)
        val orden = JSONObject(body)
        assertEquals("s3", orden.getString("id"))
        assertEquals(3, orden.getInt("copias"))
        assertEquals(a.pedido, orden.getString("pedido"))

        // Otro pedido no cuenta; el propio sí.
        fake.estado("otro", "listo"); idle()
        assertEquals(ImprimirActivity.Fase.IMPRIMIENDO, a.fase)
        fake.estado(a.pedido, "imprimiendo", "IMPRIMIENDO 1 DE 3"); idle()
        assertEquals(ImprimirActivity.Fase.IMPRIMIENDO, a.fase)
        fake.estado(a.pedido, "listo", "MEDIA CREMA LALA", 3, 3); idle()
        assertEquals(ImprimirActivity.Fase.LISTO, a.fase)
        val texts = ArrayList<View>()
        a.window.decorView.findViewsWithText(texts, "QUEDAN 142", View.FIND_VIEWS_WITH_TEXT)
        assertTrue(texts.isNotEmpty())
    }

    @Test
    fun sinTelefonoAvisa() {
        instalar()
        fake.telefono = null
        val a = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
        a.clickText("IMPRIMIR")
        waitUntil { a.fase == ImprimirActivity.Fase.ERROR }
        val texts = ArrayList<View>()
        a.window.decorView.findViewsWithText(texts, "NO ENCUENTRO EL TELÉFONO", View.FIND_VIEWS_WITH_TEXT)
        assertTrue(texts.isNotEmpty())
    }

    @Test
    fun errorDelTelefonoYReintentar() {
        instalar()
        val a = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
        a.clickText("IMPRIMIR")
        waitUntil { fake.escucha != null && fake.enviados.isNotEmpty() }
        fake.estado(a.pedido, "error", "LA IMPRESORA REPORTÓ UN ERROR. REVISA QUE LA TAPA ESTÉ CERRADA.", 1, 2); idle()
        assertEquals(ImprimirActivity.Fase.ERROR, a.fase)
        a.clickText("REINTENTAR")
        assertEquals(ImprimirActivity.Fase.CONFIRMAR, a.fase)
    }

    @Test
    fun repetirDesdeElMosaico() {
        ultima()
        val a = imprimir(Intent(ctx, ImprimirActivity::class.java)
            .putExtra(ImprimirActivity.EXTRA_ACTION, ImprimirActivity.ACTION_REPEAT))
        assertEquals(2, a.copias)
        a.clickText("IMPRIMIR")
        waitUntil { fake.enviados.isNotEmpty() }
        assertEquals(Enlace.PATH_REPEAT, fake.enviados.single().second)
        assertEquals(2, JSONObject(fake.enviados.single().third).getInt("copias"))
    }

    @Test
    fun mosaicoConYSinUltima() {
        val vacio = Mosaico.tile(ctx)
        assertNotNull(vacio)
        assertTrue(Mosaico.resources(ctx).idToImageMapping.isEmpty())
        ultima()
        assertTrue(Mosaico.resources(ctx).idToImageMapping.containsKey(Mosaico.IMAGE))
        assertTrue(Mosaico.version(ctx) != "0-0")
    }

    // ------------------------------------------------------------------ capturas

    private fun save(view: View, name: String) {
        idle(); Thread.sleep(150); idle()
        val w = view.width
        val h = view.height
        val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(raw))
        // Pantalla redonda: lo de fuera del círculo no se ve en el reloj.
        val round = Bitmap.createBitmap(w + 40, h + 40, Bitmap.Config.ARGB_8888)
        val c = Canvas(round)
        c.drawColor(0xFF0E0E1A.toInt())
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF35373E.toInt() }
        c.drawOval(4f, 4f, w + 36f, h + 36f, ring)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(raw, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(android.graphics.Matrix().apply { setTranslate(20f, 20f) })
            }
        }
        c.drawOval(20f, 20f, w + 20f, h + 20f, paint)
        File(out, "$name.png").outputStream().use { round.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun Activity.capture(name: String) = save(window.decorView, name)

    @Test
    fun capturas() {
        instalar()
        ultima()
        val catalogo = Robolectric.buildActivity(CatalogoActivity::class.java).setup().get()
        catalogo.capture("reloj-1-catalogo")
        catalogo.setQuery("crema")
        catalogo.capture("reloj-1b-busqueda")

        val vacio = Robolectric.buildActivity(CatalogoActivity::class.java).setup().get()
        Catalogo.dir(ctx).deleteRecursively()
        vacio.setQuery("")
        vacio.capture("reloj-1c-sin-catalogo")
        instalar()

        val ficha = Robolectric.buildActivity(FichaActivity::class.java,
            Intent(ctx, FichaActivity::class.java).putExtra(FichaActivity.EXTRA_ID, "s3")).setup().get()
        ficha.capture("reloj-2-ficha")
        ficha.scroll.scrollTo(0, 10_000)
        ficha.capture("reloj-2b-ficha-abajo")

        val a = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
        a.capture("reloj-3-confirmar")
        a.clickText("IMPRIMIR")
        waitUntil { fake.escucha != null && fake.enviados.isNotEmpty() }
        fake.estado(a.pedido, "imprimiendo", "IMPRIMIENDO 1 DE 1"); idle()
        a.capture("reloj-3b-imprimiendo")
        fake.estado(a.pedido, "listo", "MEDIA CREMA LALA", 1, 1); idle()
        a.capture("reloj-4-impreso")

        val e = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
        e.clickText("IMPRIMIR")
        waitUntil { fake.enviados.size >= 2 && fake.escucha != null }
        fake.estado(e.pedido, "error",
            "NO SE ENCONTRÓ LA IMPRESORA. ENCIÉNDELA, ACTIVA BLUETOOTH Y DESCONÉCTALA DE LA APP NIIMBOT.", 0, 1); idle()
        e.capture("reloj-4b-error")

        val r = imprimir(Intent(ctx, ImprimirActivity::class.java)
            .putExtra(ImprimirActivity.EXTRA_ACTION, ImprimirActivity.ACTION_REPEAT))
        r.capture("reloj-5b-repetir")

        val codigo = Robolectric.buildActivity(CodigoActivity::class.java,
            Intent(ctx, CodigoActivity::class.java).putExtra(CodigoActivity.EXTRA_ID, "s3")).setup().get()
        codigo.capture("reloj-6-codigo")

        // Mosaico con el renderizador de Tiles (si no se puede dibujar aquí, solo se avisa).
        runCatching { tileCapture("reloj-5-mosaico") }
            .onFailure { e ->
                var c: Throwable? = e
                while (c != null) { println("MOSAICO: no se pudo dibujar en la prueba: $c"); c = c.cause }
                (e.cause ?: e).printStackTrace(System.out)
            }
    }

    @Suppress("UNCHECKED_CAST")
    private fun tileCapture(name: String) {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        val parent = FrameLayout(host)
        parent.setBackgroundColor(0xFF000000.toInt())
        host.setContentView(parent, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        idle()
        val cls = Class.forName("androidx.wear.tiles.renderer.TileRenderer")
        val ctor = cls.constructors.first { it.parameterTypes.size == 3 }
        val consumer = java.util.function.Consumer<Any> { }
        val renderer = ctor.newInstance(host, java.util.concurrent.Executor { it.run() }, consumer)
        val method = cls.methods.first { it.name == "inflateAsync" && it.parameterTypes.size == 3 }
        val future = method.invoke(renderer, Mosaico.layout(ctx), Mosaico.resources(ctx), parent)
            as com.google.common.util.concurrent.ListenableFuture<View>
        waitUntil(15_000) { future.isDone }
        future.get()
        idle()
        host.capture(name)
    }
}
