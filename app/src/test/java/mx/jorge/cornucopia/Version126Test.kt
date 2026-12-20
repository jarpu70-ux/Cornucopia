package mx.jorge.cornucopia

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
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
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.Duration

/**
 * Cornucopia 1.26: lector Steren (lecturas desde cualquier pantalla), INGRESAR PRODUCTO en el
 * Catálogo y botones del PNG de los productos en orden IMPRIMIR, GUARDAR, VER, CANCELAR.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version126Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clean() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_product_history", "cornucopia_print_log"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "ultimo-respaldo.json").delete()
        ShadowDialog.reset()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun views(root: View): List<View> {
        val out = ArrayList<View>()
        fun walk(v: View) {
            out.add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun MainActivity.all() = views(window.decorView)
    private fun MainActivity.buttonTexts() =
        all().filterIsInstance<Button>().filter { it.isShown }.map { it.text.toString().replace('\n', ' ') }
    private fun MainActivity.texts() =
        all().filter { it.isShown && it is TextView && it !is Button && it !is EditText }.map { (it as TextView).text.toString() }
    private fun MainActivity.click(text: String) {
        all().filterIsInstance<Button>().first { it.isShown && it.text.toString() == text }.performClick()
        idle()
    }
    private fun MainActivity.field(hint: String) =
        all().filterIsInstance<EditText>().first { it.isShown && it.hint?.toString() == hint }
    private fun MainActivity.fieldTexts() =
        all().filterIsInstance<EditText>().filter { it.isShown }.map { it.text.toString() }

    private fun MainActivity.invoke(method: String, vararg args: Pair<Class<*>, Any?>) {
        MainActivity::class.java.getDeclaredMethod(method, *args.map { it.first }.toTypedArray())
            .apply { isAccessible = true }.invoke(this, *args.map { it.second }.toTypedArray())
        idle()
    }

    private fun start(): MainActivity {
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        // En la prueba, el "lector" es el teclado con el número 77.
        activity.scannerInput.isScannerEvent = { it.deviceId == SCANNER }
        idle()
        return activity
    }

    /** Teclas como las manda el receptor del lector: cifras y Enter. */
    private fun keys(text: String, deviceId: Int = SCANNER): List<KeyEvent> {
        val out = ArrayList<KeyEvent>()
        for (c in text) {
            val code = KeyEvent.KEYCODE_0 + (c - '0')
            out.add(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, 0, deviceId, 0))
            out.add(KeyEvent(0, 0, KeyEvent.ACTION_UP, code, 0, 0, deviceId, 0))
        }
        out.add(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, deviceId, 0))
        out.add(KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0, 0, deviceId, 0))
        return out
    }

    private fun MainActivity.scan(text: String) {
        for (e in keys(text)) assertTrue(dispatchKeyEvent(e))
        idle()
    }

    private fun popup(): AlertDialog = ShadowDialog.getLatestDialog() as AlertDialog
    private fun AlertDialog.title() = shadowOf(this).title.toString()
    private fun AlertDialog.buttonTexts() =
        views(window!!.decorView).filterIsInstance<Button>().filter { it.isShown }.map { it.text.toString() }
    private fun AlertDialog.texts() =
        views(window!!.decorView).filter { it.isShown && it is TextView && it !is Button }.map { (it as TextView).text.toString() }
    private fun AlertDialog.click(text: String) {
        views(window!!.decorView).filterIsInstance<Button>().first { it.isShown && it.text.toString() == text }.performClick()
        idle()
    }

    // ------------------------------------------------------------ qué se leyó

    @Test
    fun classify_readsWhatTheScannerSends() {
        fun c(t: String) = ScanCode.classify(t)?.let { "${it.kind}:${it.payload}" }
        assertEquals("EAN13:7502252481000", c("7502252481000"))
        assertEquals("EAN13:0201030083203", c("201030083203")) // UPC-A = EAN-13 con 0
        assertEquals("CODE128:2503538003200012301", c("2503538003200012301"))
        assertEquals("CODE128:023090000031020", c("023090000031020"))
        assertEquals("EAN13:7502252481000", c("]E07502252481000"))
        assertNull(c("http://illy.com/classico125"))
        assertNull(c("Pymam"))
        assertTrue(ScanCode.sameCode("0201030083203", "201030083203"))
        assertFalse(ScanCode.sameCode("0201030083203", "201030083204"))
    }

    @Test
    fun drafts_splitTheDigits_withoutTheCheckDigit() {
        val t1 = FormulaEngine.calculateT1("2509999", "001500", "00750")
        val d1 = ScanCode.draftT1(t1)
        assertEquals(listOf("2509999", "001500", "00750"), listOf(d1.code, d1.price, d1.weight))

        val t3 = "023090000031020"
        val d3 = ScanCode.draftT3(t3)
        assertEquals(listOf("02309000", "31.02", "1"), listOf(d3.code, d3.price, d3.weight))
        assertEquals(t3, FormulaEngine.calculateT3(d3.code, d3.price, d3.weight).finalCode)

        val t2 = "0201030083203"
        val d2 = ScanCode.draftT2(t2)
        assertEquals(listOf("0201030", "1", "83.2"), listOf(d2.productCode, d2.quantity, d2.unitPrice))
        assertEquals(t2, FormulaEngine.calculateT2(d2.quantity, d2.unitPrice, d2.productCode).finalCode)

        val big = ScanCode.draftT2("7501055363056") // importe 363.05: 5 cifras → segundo campo
        assertEquals(listOf("7501055", "363.05", "1"), listOf(big.productCode, big.quantity, big.unitPrice))

        val d12 = ScanCode.draftT12("2503524008490007320")
        assertEquals(listOf("2503524", "00849", "0", "00732"), listOf(d12.first, d12.second, d12.third, d12.measure))
    }

    @Test
    fun scannerInput_onlyTakesTheExternalKeyboard_andDeliversOnEnterOrPause() {
        val got = ArrayList<String>()
        val input = ScannerInput { got.add(it) }
        input.isScannerEvent = { it.deviceId == SCANNER }
        // Teclado en pantalla: no se toca.
        for (e in keys("123", KeyEventDevice.VIRTUAL)) assertFalse(input.handle(e))
        assertTrue(got.isEmpty())
        for (e in keys("7502252481000")) assertTrue(input.handle(e))
        assertEquals(listOf("7502252481000"), got)
        // Sin Enter: se entrega al dejar de llegar teclas.
        for (e in keys("4567").dropLast(2)) input.handle(e)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ScannerInput.IDLE_MS + 50))
        assertEquals(listOf("7502252481000", "4567"), got)
    }

    // ------------------------------------------------------------ ventana emergente

    @Test
    fun newT1Code_asksT1T12T13_andOpensTheNewCodeFormWithTheDigits() {
        val activity = start()
        val before = CatalogStore(ctx).t1.size
        activity.scan(FormulaEngine.calculateT1("2509999", "001500", "00750"))
        val dialog = popup()
        assertTrue(dialog.texts().any { it.contains("NO ESTÁ EN NINGUNA SECCIÓN") && it.contains("FÓRMULA DE T1") })
        assertEquals(listOf("AGREGAR A T1", "AGREGAR A T1.2", "AGREGAR A T1.3"),
            dialog.buttonTexts().filter { it.startsWith("AGREGAR") })
        dialog.click("AGREGAR A T1")
        assertFalse(dialog.isShowing)
        assertTrue(activity.texts().contains("T1 · CÓDIGO NUEVO"))
        assertEquals(listOf("", "2509999", "001500", "00750"), activity.fieldTexts().take(4))
        // Aún no se guarda: es el formulario de AGREGAR OTRO CÓDIGO.
        assertEquals(before, CatalogStore(ctx).t1.size)
    }

    @Test
    fun knownCode_saysWhereItIs_andOpensItsFields() {
        CatalogStore(ctx).saveT1(CatalogStore.T1Item("t1-x", "PRUEBA", "2509999", "001500", "00750"))
        val activity = start()
        activity.scan(FormulaEngine.calculateT1("2509999", "002000", "00100"))
        val dialog = popup()
        assertTrue(dialog.texts().any { it.contains("YA ESTÁ EN: T1 · PRUEBA") })
        dialog.click("ABRIR T1 · PRUEBA")
        assertTrue(activity.texts().contains("T1 · PRUEBA"))
    }

    @Test
    fun upcFromTheScanner_findsTheT2Product() {
        CatalogStore(ctx).saveT2(CatalogStore.T2Item("t2-m", "MUSLFSCO", "1", "83.20", "0201030"))
        val activity = start()
        activity.scan("201030083203")
        assertTrue(popup().title().contains("0201030083203"))
        assertTrue(popup().texts().any { it.contains("T2 · MUSLFSCO") })
    }

    @Test
    fun newEan13_offersCatalogAndT2_andT2GetsTheDigits() {
        val activity = start()
        activity.scan("7501055363056")
        assertEquals(listOf("AGREGAR AL CATÁLOGO", "AGREGAR A T2"), popup().buttonTexts().filter { it.startsWith("AGREGAR") })
        popup().click("AGREGAR A T2")
        assertTrue(activity.texts().contains("T2 · CÓDIGO NUEVO"))
        assertEquals(listOf("", "7501055", "363.05", "1"), activity.fieldTexts().take(4))
    }

    @Test
    fun aScanWhileAPopupIsOpen_replacesIt() {
        val activity = start()
        activity.scan("7501055363056")
        val first = popup()
        for (e in keys("7502252481000")) first.dispatchKeyEvent(e)
        idle()
        assertFalse(first.isShowing)
        assertTrue(popup().title().contains("7502252481000"))
    }

    // ------------------------------------------------------------ INGRESAR PRODUCTO

    private fun MainActivity.openIntake() {
        invoke("showScannedCatalog")
        all().filterIsInstance<Button>().single { it.isShown && it.contentDescription == "INGRESAR PRODUCTO" }.performClick()
        idle()
    }

    @Test
    fun intake_waits_generates_savesAndWaitsForTheNext() {
        val activity = start()
        activity.openIntake()
        assertTrue(activity.texts().contains("ESPERANDO CÓDIGO…"))
        assertTrue(activity.buttonTexts().contains("USAR LA CÁMARA"))

        activity.scan("7501055363056")
        assertTrue(activity.texts().contains("CÓDIGO NUEVO: 7501055363056"))
        assertEquals(listOf("GUARDAR Y SIGUIENTE", "CANCELAR"), activity.buttonTexts().takeLast(2))
        activity.field("NOMBRE DEL PRODUCTO").setText("nuez")
        activity.field("PESO").setText("0.5")
        activity.click("GUARDAR Y SIGUIENTE")

        val saved = CatalogStore(ctx).scanned.single()
        assertEquals(listOf("NUEZ", "7501055363056", "EAN13", "0.5"), listOf(saved.name, saved.payload, saved.kind, saved.weight))
        assertTrue(activity.texts().contains("ESPERANDO CÓDIGO…"))
        assertTrue(activity.texts().contains("GUARDADOS EN ESTA CAPTURA: 1"))

        // El mismo código otra vez: YA EXISTE y se puede abrir.
        activity.scan("7501055363056")
        assertEquals("YA EXISTE: NUEZ", popup().title())
        popup().click("ABRIR CATÁLOGO · NUEZ")
        assertTrue(activity.texts().contains("NUEZ"))
        assertEquals(1, CatalogStore(ctx).scanned.size)
    }

    @Test
    fun intake_needsNameOrPhoto() {
        val activity = start()
        activity.openIntake()
        activity.scan("7502252481000")
        activity.click("GUARDAR Y SIGUIENTE")
        assertEquals("FALTA NOMBRE O FOTO", popup().title())
        assertTrue(CatalogStore(ctx).scanned.isEmpty())

        // Con solo la foto sí se guarda: SIN NOMBRE y sin peso (guion, al principio de la lista).
        popup().dismiss()
        val id = MainActivity::class.java.getDeclaredField("intake").apply { isAccessible = true }.get(activity)
            .let { it.javaClass.getDeclaredField("id").apply { isAccessible = true }.get(it) as String }
        ProductPhotos.file(ctx, id).apply { parentFile?.mkdirs(); writeBytes(ByteArray(10) { 1 }) }
        activity.click("GUARDAR Y SIGUIENTE")
        assertEquals("", CatalogStore(ctx).scanned.single().name)
    }

    @Test
    fun scannerDigits_neverGoIntoTheNameField() {
        val activity = start()
        activity.openIntake()
        activity.scan("7502252481000")
        val name = activity.field("NOMBRE DEL PRODUCTO")
        name.requestFocus()
        name.setText("ABC")
        // Otra lectura con el cursor en el nombre: se guarda el anterior tal cual y sigue el nuevo.
        activity.scan("7501055363056")
        assertEquals("ABC", CatalogStore(ctx).scanned.single().name)
        assertTrue(activity.texts().contains("CÓDIGO NUEVO: 7501055363056"))
        assertEquals("", activity.field("NOMBRE DEL PRODUCTO").text.toString())
    }

    @Test
    fun catalogList_withoutWeightFirst_withADash_andSinNombre() {
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "DOLORES GDE", "7501045400860", "EAN13", "0.35"))
        store.saveScanned(CatalogStore.ScannedItem("s2", "", "7502252481000", "EAN13", ""))
        store.saveScanned(CatalogStore.ScannedItem("s3", "NUEZ", "7501055363056", "EAN13", ""))
        val activity = start()
        activity.invoke("showScannedCatalog")
        val products = activity.buttonTexts().filter { it.contains(" · ") }
        assertEquals(listOf("SIN NOMBRE · -", "NUEZ · -", "DOLORES GDE · 0.35 KG"), products)
    }

    // ------------------------------------------------------------ orden de botones

    @Test
    fun productPng_buttonsAreImprimirGuardarVerCancelar() {
        CatalogStore(ctx).saveT1(CatalogStore.T1Item("t1-x", "PRUEBA", "2509999", "001500", "00750"))
        val activity = start()
        activity.invoke("showT1Editor", CatalogStore.T1Item::class.java to CatalogStore(ctx).t1.single { it.id == "t1-x" })
        activity.click("GUARDAR Y GENERAR")
        activity.click("GENERAR IMAGEN")
        assertEquals(listOf("IMPRIMIR", "GUARDAR EN GALERÍA", "VER EN GALERÍA", "CANCELAR"), activity.buttonTexts())
    }

    @Test
    fun scanFromCalibracion_opensThePopupInTheMainScreen() {
        val activity = start()
        val intent = android.content.Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCAN, "7501055363056")
        activity.invoke("onNewIntent", android.content.Intent::class.java to intent)
        assertNotNull(ShadowDialog.getLatestDialog())
        assertTrue(popup().title().contains("7501055363056"))
    }

    private object KeyEventDevice { const val VIRTUAL = -1 }

    companion object { const val SCANNER = 77 }
}
