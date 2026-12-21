package mx.jorge.cornucopia

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Cornucopia 1.22: banda inferior, HISTORIAL en el inicio, AGREGAR A T…, botones del Catálogo y fotos en la lista. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version122Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var controller: ActivityController<MainActivity>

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
    private fun MainActivity.nav(label: String) {
        all().filterIsInstance<ImageButton>().single { it.isShown && it.contentDescription == label }.performClick()
        idle()
    }

    private fun start(): MainActivity {
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        return controller.get()
    }

    private fun MainActivity.invoke(method: String, vararg args: Pair<Class<*>, Any?>) {
        MainActivity::class.java.getDeclaredMethod(method, *args.map { it.first }.toTypedArray())
            .apply { isAccessible = true }.invoke(this, *args.map { it.second }.toTypedArray())
        idle()
    }

    /** Pantalla de un código escaneado (la que sale tras GENERAR IMAGEN). */
    private fun MainActivity.showScanned(payload: String, kind: BarcodeKind) {
        val originClass = Class.forName("mx.jorge.cornucopia.MainActivity\$Origin")
        val home = originClass.enumConstants!!.first { (it as Enum<*>).name == "HOME" }
        invoke("showBarcode", String::class.java to null, String::class.java to payload, String::class.java to payload,
            BarcodeKind::class.java to kind, originClass to home, Runnable::class.java to null)
    }

    // ------------------------------------------------------------ inicio y banda

    @Test
    fun home_hasHistoryAndTheBand_withoutTheMovedButtons() {
        val activity = start()
        val buttons = activity.buttonTexts()
        assertTrue(buttons.any { it.startsWith("HISTORIAL") })
        for (gone in listOf("RESTAURAR ORIGINAL", "ESCANEAR CÓDIGO", "RESPALDO", "PAPELERA", "CALIBRACIÓN", "INICIO"))
            assertFalse("sobra $gone", buttons.contains(gone))
        assertFalse(buttons.any { it.startsWith("REPETIR") })
        val icons = activity.all().filterIsInstance<ImageButton>().filter { it.isShown }.map { it.contentDescription.toString() }
        assertTrue(icons.containsAll(listOf("INICIO", "RESPALDO", "ESCANEAR", "CALIBRACIÓN", "PAPELERA")))

        activity.nav("RESPALDO")
        assertTrue(activity.texts().contains("RESPALDO"))
        activity.nav("PAPELERA")
        assertTrue(activity.texts().contains("PAPELERA"))
        activity.nav("INICIO")
        assertTrue(activity.buttonTexts().any { it.startsWith("HISTORIAL") })
        activity.nav("ESCANEAR")
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals("CON LA CÁMARA", shadowOf(dialog).items[0].toString())
        dialog.dismiss()
        activity.nav("CALIBRACIÓN")
        assertEquals(CalibracionActivity::class.java.name, shadowOf(activity).nextStartedActivity.component!!.className)

        // Desde CALIBRACIÓN la banda abre la sección pedida en la pantalla principal.
        controller.newIntent(Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_NAV, "TRASH"))
        idle()
        assertTrue(activity.texts().contains("PAPELERA"))
    }

    @Test
    fun productScreens_haveNoInicioNorVolver_butTProductsKeepCancelar() {
        val activity = start()
        val factory = CatalogStore(ctx).t1.first()
        activity.invoke("showT1Products", List::class.java to CatalogStore(ctx).t1)
        assertFalse(activity.buttonTexts().contains("VOLVER"))
        activity.invoke("showT1Editor", CatalogStore.T1Item::class.java to factory)
        assertFalse(activity.buttonTexts().contains("VOLVER"))
        activity.click("GUARDAR Y GENERAR")
        activity.click("GENERAR IMAGEN")
        val buttons = activity.buttonTexts()
        assertTrue(buttons.contains("CANCELAR"))
        assertFalse(buttons.contains("INICIO"))
    }

    // ------------------------------------------------------------ código escaneado

    @Test
    fun scannedT1Code_offersAgregarAT1_withoutFields_andSplitsTheDigits() {
        val activity = start()
        val payload = FormulaEngine.calculateT1("2509999", "001500", "00750")
        val before = CatalogStore(ctx).t1.size
        activity.showScanned(payload, BarcodeKind.CODE128)
        assertTrue(activity.texts().any { it.contains("TIENE LA ESTRUCTURA Y FÓRMULA DE T1") })
        assertFalse("no debe haber campos", activity.all().any { it is EditText && it.isShown && it.isEnabled })
        val buttons = activity.buttonTexts()
        assertFalse(buttons.contains("AGREGAR AL CATÁLOGO"))
        val add = buttons.indexOf("AGREGAR A T1")
        assertTrue(add >= 0)
        assertTrue(add < buttons.indexOf("DETALLES"))
        assertTrue(buttons.indexOf("DETALLES") < buttons.indexOf("IMPRIMIR"))
        assertTrue(buttons.indexOf("IMPRIMIR") < buttons.indexOf("GUARDAR EN GALERÍA"))
        assertTrue(buttons.indexOf("GUARDAR EN GALERÍA") < buttons.indexOf("VER EN GALERÍA"))

        activity.click("AGREGAR A T1")
        val t1 = CatalogStore(ctx).t1
        assertEquals(before + 1, t1.size)
        val added = t1.last()
        assertEquals(listOf("2509999", "001500", "00750"), listOf(added.code, added.price, added.weight))
        // Se abre su pantalla para ponerle nombre.
        assertTrue(activity.all().any { it is EditText && it.isShown && it.text.toString() == "001500" })
    }

    @Test
    fun scannedT3Code_becomesPriceTimesOne() {
        val activity = start()
        val payload = FormulaEngine.calculateT3("20000123", "23.45", "1").finalCode
        activity.showScanned(payload, BarcodeKind.CODE128)
        activity.click("AGREGAR A T3")
        val added = CatalogStore(ctx).t3.single()
        assertEquals(listOf("20000123", "23.45", "1"), listOf(added.code, added.price, added.weight))
        assertEquals(payload, FormulaEngine.calculateT3(added.code, added.price, added.weight).finalCode)
    }

    @Test
    fun otherScannedCodes_keepTheFields_andAgregarAlCatalogoFirst() {
        val activity = start()
        activity.showScanned("7501055363056", BarcodeKind.EAN13)
        val buttons = activity.buttonTexts()
        assertEquals(listOf("AGREGAR AL CATÁLOGO", "DETALLES", "IMPRIMIR", "GUARDAR EN GALERÍA", "VER EN GALERÍA"), buttons)
        assertTrue(activity.all().any { it is EditText && it.isShown && it.hint?.toString() == "NOMBRE DEL PRODUCTO" })
    }

    // ------------------------------------------------------------ Catálogo

    @Test
    fun catalogProduct_buttonOrder_andDeshacer() {
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "DOLORES GDE", "7501045400860", "EAN13", "0.35", "40"))
        val activity = start()
        activity.invoke("showScannedProduct", CatalogStore.ScannedItem::class.java to CatalogStore(ctx).findScanned("s1"))
        // 1.28: Imprimir, Detalles, Actualizar, Guardar en galería, Deshacer (la foto, tocando su recuadro).
        assertEquals(listOf("IMPRIMIR", "DETALLES", "ACTUALIZAR", "GUARDAR EN GALERÍA", "DESHACER"), activity.buttonTexts())

        // ACTUALIZAR con 42 → anteriores; luego 45 y salir: se guarda.
        fun price() = activity.all().filterIsInstance<EditText>().first { it.isShown && it.text.toString() in setOf("40", "42", "45") }
        price().setText("42")
        activity.click("ACTUALIZAR")
        price().setText("45")
        activity.onBackPressed(); idle()
        assertEquals("45", CatalogStore(ctx).findScanned("s1")!!.price)

        activity.invoke("showScannedProduct", CatalogStore.ScannedItem::class.java to CatalogStore(ctx).findScanned("s1"))
        activity.click("DESHACER")
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(shadowOf(dialog).items[1].toString().contains("SIN RESPALDO"))
        shadowOf(dialog).clickOnItem(0)
        idle()
        assertEquals("42", price().text.toString())
    }

    @Test
    fun catalogList_showsAPhotoPreviewNextToEachProduct() {
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "DOLORES GDE", "7501045400860", "EAN13", "0.35", "40"))
        store.saveScanned(CatalogStore.ScannedItem("s2", "NUEZ", "96385074", "EAN8", "0.25"))
        val photo = android.graphics.Bitmap.createBitmap(300, 400, android.graphics.Bitmap.Config.ARGB_8888)
        ProductPhotos.file(ctx, "s1").outputStream().use { photo.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
        val activity = start()
        activity.invoke("showScannedCatalog")
        Thread.sleep(300); idle()
        val thumbs = activity.all().filterIsInstance<ImageView>().filter { it !is ImageButton && it.contentDescription?.startsWith("FOTO DE ") == true }
        assertEquals(setOf("FOTO DE DOLORES GDE", "FOTO DE NUEZ"), thumbs.map { it.contentDescription.toString() }.toSet())
        assertTrue(ProductPhotos.thumbnail(ctx, "s1", 120) != null)
        assertTrue(ProductPhotos.thumbnail(ctx, "s2", 120) == null)
    }
}
