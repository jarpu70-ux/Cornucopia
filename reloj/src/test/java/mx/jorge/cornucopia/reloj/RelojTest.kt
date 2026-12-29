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
        // Las pruebas de 1.0/1.1 van por el teléfono; las de impresión directa lo prenden.
        Directo.setActivo(ctx, false)
        Enlace.transporte = fake
        Catalogo.dir(ctx).deleteRecursively()
        File(ctx.filesDir, "pendientes.json").delete()
        Ultima.imageFile(ctx).delete()
        File(ctx.filesDir, "ultima.json").delete()
    }

    @After
    fun tearDown() {
        Catalogo.clearListeners()
        kotlinx.coroutines.runBlocking { mx.jorge.cornucopia.PrinterLink.closeNow() }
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
        val secciones = JSONObject()
            .put("T1", JSONArray()
                .put(JSONObject().put("id", "t1-1").put("name", "PYMAM").put("code", "2503538").put("price", "003200").put("weight", "01025"))
                .put(JSONObject().put("id", "t1-2").put("name", "CCHBCO").put("code", "2503659").put("price", "016300").put("weight", "00272")))
            .put("T1.2", JSONArray().put(JSONObject().put("id", "t12-1").put("name", "PYMAM").put("first", "2503538")
                .put("second", "00300").put("third", "0").put("measure", "00322").put("suffix", "P")))
            .put("T1.3", JSONArray())
            .put("T2", JSONArray().put(JSONObject().put("id", "t2-1").put("name", "PYMAM").put("productCode", "0201088")
                .put("quantity", "32").put("unitPrice", "0.95")))
            .put("T3", JSONArray().put(JSONObject().put("id", "t3-1").put("name", "BISTEC RES").put("code", "02309000")
                .put("price", "18.54").put("weight", "2")))
        val root = JSONObject().put("formato", 1).put("productos", arr).put("impresora", "D11_H").put("hash", hash)
            .put("secciones", secciones).put("sugerida", JSONObject().put("CODE128", 1).put("EAN", 2))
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
        Ultima.save(ctx, Ultima.Info("MEDIA CREMA LALA", "7501020000023", 2, "D11_H", 142, 1_000L, "1,1"), png)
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

    // ------------------------------------------------------------------ 1.1: secciones T y densidad

    @Test
    fun seccionesConLasFormulasDelTelefono() {
        instalar()
        val copia = Catalogo.copia(ctx)
        assertEquals(2, copia.secciones["T1"]!!.size)
        assertEquals(0, copia.secciones["T1.3"]!!.size)
        assertEquals(1, copia.sugerida(BarcodeKind.CODE128))
        assertEquals(2, copia.sugerida(BarcodeKind.EAN13))
        val t1 = Catalogo.findT(ctx, "T1", "t1-1")!!
        assertEquals("2503538003200010251", Secciones.calcular(t1).payload)
        assertEquals("PRECIO 003200 · PESO 01025", Secciones.resumen(t1))
        val t3 = Secciones.calcular(Catalogo.findT(ctx, "T3", "t3-1")!!)
        assertEquals("023090000037084", t3.payload)
        assertEquals("IMPORTE · SE CALCULA" to "$37.08 · 003708", t3.extras.single())
        val t2 = Secciones.calcular(Catalogo.findT(ctx, "T2", "t2-1")!!)
        assertEquals("0201088030402", t2.payload)
        assertEquals(BarcodeKind.EAN13, t2.kind)
        val t12 = Secciones.calcular(Catalogo.findT(ctx, "T1.2", "t12-1")!!)
        assertTrue(t12.display.endsWith("P"))
        assertEquals(t12.payload + "P", t12.display)
        // Un campo incompleto da el mismo aviso que el teléfono.
        val roto = t1.copy(campos = t1.campos + ("weight" to "123"))
        assertTrue(runCatching { Secciones.calcular(roto) }.isFailure)
        assertEquals("FALTAN 2 DÍGITOS", Secciones.problema(Secciones.Campo("weight", "", 5), "123"))
        assertNull(Secciones.problema(Secciones.Campo("price", "", 0), "18.54"))
        assertEquals("ESCRIBE UN NÚMERO", Secciones.problema(Secciones.Campo("price", "", 0), "18."))
    }

    @Test
    fun cambioEnElRelojSeVeYSeMandaAlTelefono() {
        instalar()
        val cambiado = Catalogo.editarT(ctx, "T1", "t1-1", "weight", "00850")!!
        assertEquals("00850", cambiado.campos["weight"])
        assertTrue(cambiado.pendiente)
        assertEquals("2503538003200008502", Secciones.calcular(cambiado).payload)
        assertEquals(1, Catalogo.pendientesPorMandar(ctx).size)
        Enlace.guardar(ctx, cambiado)
        waitUntil { fake.enviados.any { it.second == Enlace.PATH_SAVE } }
        val body = JSONObject(fake.enviados.first { it.second == Enlace.PATH_SAVE }.third)
        assertEquals("T1", body.getString("seccion"))
        assertEquals("t1-1", body.getString("id"))
        assertEquals("00850", body.getJSONObject("campos").getString("weight"))

        // Al abrir la app se vuelve a mandar lo pendiente.
        fake.enviados.clear()
        Enlace.sincronizar(ctx)
        waitUntil { fake.enviados.any { it.second == Enlace.PATH_SYNC } }
        assertTrue(fake.enviados.any { it.second == Enlace.PATH_SAVE })

        // Llega la copia del teléfono con el cambio: ya no está pendiente.
        Catalogo.install(ctx, paqueteConPeso("h3", "00850").inputStream())
        val confirmado = Catalogo.findT(ctx, "T1", "t1-1")!!
        assertFalse(confirmado.pendiente)
        assertEquals("00850", confirmado.campos["weight"])
        assertTrue(Catalogo.pendientesPorMandar(ctx).isEmpty())

        // Si el teléfono no lo acepta, se vuelve a lo del teléfono.
        Catalogo.editarT(ctx, "T1", "t1-2", "price", "000001")
        Datos.estadoGuardado(ctx, Enlace.Estado("x", "no_guardado", "NO", 0, 0, "", -1, "T1", "t1-2"))
        assertEquals("016300", Catalogo.findT(ctx, "T1", "t1-2")!!.campos["price"])
    }

    /** Igual que [paquete], con otro peso para PYMAM de T1 (como si el teléfono ya lo guardó). */
    private fun paqueteConPeso(hash: String, peso: String): ByteArray {
        val original = java.util.zip.ZipInputStream(paquete(hash).inputStream())
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            while (true) {
                val e = original.nextEntry ?: break
                var data = original.readBytes()
                if (e.name == "catalogo.json") {
                    val root = JSONObject(String(data))
                    root.getJSONObject("secciones").getJSONArray("T1").getJSONObject(0).put("weight", peso)
                    data = root.toString().toByteArray()
                }
                zip.putNextEntry(ZipEntry(e.name)); zip.write(data); zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun tecladoNumerico() {
        val digitos = Robolectric.buildActivity(TecladoActivity::class.java, Intent(ctx, TecladoActivity::class.java)
            .putExtra(TecladoActivity.EXTRA_KEY, "weight").putExtra(TecladoActivity.EXTRA_LABEL, "PESO KG · 5 DÍGITOS")
            .putExtra(TecladoActivity.EXTRA_VALUE, "01025").putExtra(TecladoActivity.EXTRA_DIGITS, 5)).setup().get()
        assertEquals("01025", digitos.texto)
        for (c in listOf("0", "0", "8", "5")) digitos.escribir(c)
        assertEquals("0085", digitos.texto)
        digitos.aceptar()
        assertFalse("con 4 cifras no se acepta", digitos.isFinishing)
        digitos.escribir("0"); digitos.escribir("9")
        assertEquals("00850", digitos.texto)
        digitos.escribir(".")
        assertEquals("00850", digitos.texto)
        digitos.aceptar()
        assertTrue(digitos.isFinishing)
        val result = shadowOf(digitos).resultIntent
        assertEquals("00850", result.getStringExtra(TecladoActivity.EXTRA_VALUE))
        assertEquals("weight", result.getStringExtra(TecladoActivity.EXTRA_KEY))

        val decimal = Robolectric.buildActivity(TecladoActivity::class.java, Intent(ctx, TecladoActivity::class.java)
            .putExtra(TecladoActivity.EXTRA_KEY, "price").putExtra(TecladoActivity.EXTRA_VALUE, "18.54")
            .putExtra(TecladoActivity.EXTRA_DIGITS, 0)).setup().get()
        decimal.borrarUno()
        for (c in listOf("2", "3", ".", "4", ".", "5")) decimal.escribir(c)
        assertEquals("23.45", decimal.texto)
        decimal.aceptar()
        assertTrue(decimal.isFinishing)
    }

    @Test
    fun fichaTCambiaUnCampo() {
        instalar()
        val ficha = Robolectric.buildActivity(FichaTActivity::class.java, Intent(ctx, FichaTActivity::class.java)
            .putExtra(FichaTActivity.EXTRA_SECCION, "T1").putExtra(FichaTActivity.EXTRA_ID, "t1-1")).setup().get()
        ficha.cambiar("weight", "00850")
        idle()
        val found = ArrayList<View>()
        ficha.window.decorView.findViewsWithText(found, "00850", View.FIND_VIEWS_WITH_TEXT)
        assertTrue(found.isNotEmpty())
        waitUntil { fake.enviados.any { it.second == Enlace.PATH_SAVE } }
    }

    @Test
    fun imprimirTConDensidad() {
        instalar()
        Catalogo.editarT(ctx, "T1", "t1-1", "weight", "00850")
        val a = imprimir(Intent(ctx, ImprimirActivity::class.java)
            .putExtra(ImprimirActivity.EXTRA_SECCION, "T1").putExtra(ImprimirActivity.EXTRA_ID, "t1-1"))
        assertEquals(listOf(1), a.patron.toList())
        a.elegirPatron(intArrayOf(1, 2))
        a.changeCopies(+1)
        a.clickText("IMPRIMIR")
        waitUntil { fake.enviados.any { it.second == Enlace.PATH_PRINT } }
        val orden = JSONObject(fake.enviados.first { it.second == Enlace.PATH_PRINT }.third)
        assertEquals("T1", orden.getString("seccion"))
        assertEquals("t1-1", orden.getString("id"))
        assertEquals("00850", orden.getJSONObject("campos").getString("weight"))
        assertEquals(2, orden.getInt("copias"))
        val d = orden.getJSONArray("densidades")
        assertEquals(listOf(1, 2), (0 until d.length()).map { d.getInt(it) })

        // Catálogo: la sugerida del EAN-13 es D2.
        val c = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
        assertEquals(listOf(2), c.patron.toList())

        // REPETIR toma el patrón de la última impresión.
        Ultima.save(ctx, Ultima.Info("PYMAM", "2503538003200010251", 4, "D11_H", 100, 2_000L, "1,2,1,2"), null)
        val r = imprimir(Intent(ctx, ImprimirActivity::class.java)
            .putExtra(ImprimirActivity.EXTRA_ACTION, ImprimirActivity.ACTION_REPEAT))
        assertEquals(listOf(1, 2), r.patron.toList())
        assertEquals(2, r.copias)
    }

    @Test
    fun inicioMuestraLasSecciones() {
        instalar()
        val inicio = Robolectric.buildActivity(InicioActivity::class.java).setup().get()
        for (text in listOf("CATÁLOGO", "T1", "T1.2", "T1.3", "T2", "T3")) {
            val found = ArrayList<View>()
            inicio.window.decorView.findViewsWithText(found, text, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            assertTrue("falta $text", found.isNotEmpty())
        }
        val seccion = Robolectric.buildActivity(SeccionActivity::class.java, Intent(ctx, SeccionActivity::class.java)
            .putExtra(SeccionActivity.EXTRA_SECCION, "T1")).setup().get()
        assertEquals(2, seccion.list.adapter.count - seccion.list.headerViewsCount - seccion.list.footerViewsCount)
        seccion.setQuery("cchbco")
        assertEquals(1, seccion.list.adapter.count - seccion.list.headerViewsCount - seccion.list.footerViewsCount)
    }

    // ------------------------------------------------------------------ 1.2: impresión directa

    private val realFactory = mx.jorge.cornucopia.PrinterLink.transportFactory

    private fun ajustesD11() {
        Directo.aplicarAjustes(ctx, JSONObject().put("cornucopia_print", JSONObject()
            .put("printer", JSONObject().put("t", "s").put("v", "D11_H")))
            .put("cornucopia_recipes", JSONObject()).toString())
    }

    private fun directoConImpresora(fakePrinter: mx.jorge.cornucopia.FakeNiimbot?) {
        Directo.setActivo(ctx, true)
        ajustesD11()
        shadowOf(ctx as android.app.Application).grantPermissions(*Directo.PERMISOS)
        mx.jorge.cornucopia.PrinterLink.transportFactory = { _, _ ->
            fakePrinter ?: throw com.muse.niimbot.NiimbotException("No NIIMBOT printer found nearby")
        }
    }

    @Test
    fun ajustesDelTelefono() {
        assertFalse(Directo.listo(ctx))
        ajustesD11()
        assertTrue(Directo.listo(ctx))
        assertEquals("D11_H", Directo.impresora(ctx))
        val json = JSONObject().put("cornucopia_recipes", JSONObject()
            .put("D11_H.50.CODE128.length", JSONObject().put("t", "f").put("v", 39.6))
            .put("D11_H.50.CODE128.density", JSONObject().put("t", "i").put("v", 2)))
        Directo.aplicarAjustes(ctx, json.toString())
        val prefs = ctx.getSharedPreferences("cornucopia_recipes", Context.MODE_PRIVATE)
        assertEquals(39.6f, prefs.getFloat("D11_H.50.CODE128.length", 0f), 0.0001f)
        assertEquals(2, prefs.getInt("D11_H.50.CODE128.density", 0))
    }

    @Test
    fun imprimeDirectoConLaImpresora() {
        instalar()
        val printer = mx.jorge.cornucopia.FakeNiimbot(mx.jorge.cornucopia.PrinterProfile.D11_H.modelId)
        directoConImpresora(printer)
        try {
            val a = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
            a.elegirPatron(intArrayOf(1, 2))
            a.clickText("IMPRIMIR")
            waitUntil(60_000) { a.fase != ImprimirActivity.Fase.IMPRIMIENDO }
            assertEquals(ImprimirActivity.Fase.LISTO, a.fase)
            assertEquals(2, printer.pages.size)
            assertEquals(listOf(1, 2), printer.pageDensities.toList())
            // No pasó por el teléfono para imprimir; solo le avisa para su registro.
            waitUntil { fake.enviados.any { it.second == Enlace.PATH_PRINTED } }
            assertTrue(fake.enviados.none { it.second == Enlace.PATH_PRINT })
            val aviso = JSONObject(fake.enviados.first { it.second == Enlace.PATH_PRINTED }.third)
            assertEquals(2, aviso.getInt("impresas"))
            assertEquals("s3", aviso.getString("id"))
            // El mosaico ya tiene esta etiqueta para REPETIR directo.
            val u = Ultima.load(ctx)!!
            assertEquals("7501020000023", u.payload)
            assertEquals("EAN13", u.tipo)
            assertEquals("1,2", u.densidades)
            assertNotNull(Ultima.image(ctx))
        } finally {
            mx.jorge.cornucopia.PrinterLink.transportFactory = realFactory
        }
    }

    @Test
    fun seccionTDirectoConSusBanderas() {
        instalar()
        val printer = mx.jorge.cornucopia.FakeNiimbot(mx.jorge.cornucopia.PrinterProfile.D11_H.modelId)
        directoConImpresora(printer)
        try {
            val t = Directo.seccion(Catalogo.findT(ctx, "T1", "t1-1")!!, intArrayOf(1), 1)
            assertEquals("2503538003200010251", t.payload)
            assertTrue(t.spec.code128)
            var r: Directo.Resultado? = null
            val worker = Thread { r = kotlinx.coroutines.runBlocking { Directo.imprimir(ctx, t) { } } }
            worker.start()
            waitUntil(60_000) { !worker.isAlive }
            assertEquals(1, r!!.impresas)
            assertNull(r!!.error)
            assertEquals(1, printer.pages.size)
        } finally {
            mx.jorge.cornucopia.PrinterLink.transportFactory = realFactory
        }
    }

    @Test
    fun sinImpresoraCercaLoMandaPorElTelefono() {
        instalar()
        directoConImpresora(null)
        try {
            val a = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
            a.clickText("IMPRIMIR")
            waitUntil(60_000) { fake.enviados.any { it.second == Enlace.PATH_PRINT } }
            assertEquals(ImprimirActivity.Fase.IMPRIMIENDO, a.fase)
            fake.estado(a.pedido, "listo", "MEDIA CREMA LALA", 1, 1); idle()
            assertEquals(ImprimirActivity.Fase.LISTO, a.fase)
        } finally {
            mx.jorge.cornucopia.PrinterLink.transportFactory = realFactory
        }
    }

    @Test
    fun errorAMediaImpresionNoSeRepite() {
        instalar()
        val printer = mx.jorge.cornucopia.FakeNiimbot(mx.jorge.cornucopia.PrinterProfile.D11_H.modelId)
        printer.errorOnPage = 2
        directoConImpresora(printer)
        try {
            val a = imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
            a.elegirPatron(intArrayOf(1, 2))
            a.clickText("IMPRIMIR")
            waitUntil(60_000) { a.fase != ImprimirActivity.Fase.IMPRIMIENDO }
            assertEquals(ImprimirActivity.Fase.ERROR, a.fase)
            Thread.sleep(300); idle()
            assertTrue("no se manda otra vez por el teléfono", fake.enviados.none { it.second == Enlace.PATH_PRINT })
        } finally {
            mx.jorge.cornucopia.PrinterLink.transportFactory = realFactory
        }
    }

    @Test
    fun interruptorDeImpresionDirecta() {
        instalar()
        Directo.setActivo(ctx, true)
        val inicio = Robolectric.buildActivity(InicioActivity::class.java).setup().get()
        inicio.clickText("IMPRIMIR DIRECTO: SÍ")
        assertFalse(Directo.activo(ctx))
        inicio.clickText("IMPRIMIR DIRECTO: NO")
        assertTrue(Directo.activo(ctx))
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

        // 1.1: inicio, secciones T, teclado y densidad.
        val inicio = Robolectric.buildActivity(InicioActivity::class.java).setup().get()
        inicio.capture("reloj-0-inicio")
        val lista = Robolectric.buildActivity(SeccionActivity::class.java, Intent(ctx, SeccionActivity::class.java)
            .putExtra(SeccionActivity.EXTRA_SECCION, "T1")).setup().get()
        lista.capture("reloj-7-lista-t1")
        val fichaT = Robolectric.buildActivity(FichaTActivity::class.java, Intent(ctx, FichaTActivity::class.java)
            .putExtra(FichaTActivity.EXTRA_SECCION, "T1").putExtra(FichaTActivity.EXTRA_ID, "t1-1")).setup().get()
        fichaT.capture("reloj-8-ficha-t1")
        fichaT.scroll.scrollTo(0, 10_000)
        fichaT.capture("reloj-8b-ficha-t1-abajo")
        val teclado = Robolectric.buildActivity(TecladoActivity::class.java, Intent(ctx, TecladoActivity::class.java)
            .putExtra(TecladoActivity.EXTRA_KEY, "weight").putExtra(TecladoActivity.EXTRA_LABEL, "PESO KG · 5 DÍGITOS")
            .putExtra(TecladoActivity.EXTRA_VALUE, "01025").putExtra(TecladoActivity.EXTRA_DIGITS, 5)).setup().get()
        for (c in listOf("0", "0", "8", "5")) teclado.escribir(c)
        teclado.capture("reloj-9-teclado")
        val tecladoDec = Robolectric.buildActivity(TecladoActivity::class.java, Intent(ctx, TecladoActivity::class.java)
            .putExtra(TecladoActivity.EXTRA_KEY, "price").putExtra(TecladoActivity.EXTRA_LABEL, "PRECIO")
            .putExtra(TecladoActivity.EXTRA_VALUE, "18.54").putExtra(TecladoActivity.EXTRA_DIGITS, 0)).setup().get()
        tecladoDec.capture("reloj-9b-teclado-decimal")
        val fichaT3 = Robolectric.buildActivity(FichaTActivity::class.java, Intent(ctx, FichaTActivity::class.java)
            .putExtra(FichaTActivity.EXTRA_SECCION, "T3").putExtra(FichaTActivity.EXTRA_ID, "t3-1")).setup().get()
        fichaT3.scroll.scrollTo(0, 10_000)
        fichaT3.capture("reloj-10-ficha-t3-abajo")
        val confirmarT = imprimir(Intent(ctx, ImprimirActivity::class.java)
            .putExtra(ImprimirActivity.EXTRA_SECCION, "T1").putExtra(ImprimirActivity.EXTRA_ID, "t1-1"))
        confirmarT.elegirPatron(intArrayOf(1, 2))
        confirmarT.capture("reloj-11-confirmar-densidad")

        // 1.2: inicio con el interruptor y confirmar en modo directo.
        Directo.setActivo(ctx, true)
        ajustesD11()
        val inicioDirecto = Robolectric.buildActivity(InicioActivity::class.java).setup().get()
        inicioDirecto.scroll.scrollTo(0, 10_000)
        inicioDirecto.capture("reloj-12-inicio-directo")
        imprimir(Intent(ctx, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, "s3"))
            .capture("reloj-13-confirmar-directo")
        Directo.setActivo(ctx, false)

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
