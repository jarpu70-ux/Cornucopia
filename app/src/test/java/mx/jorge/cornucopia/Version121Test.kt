package mx.jorge.cornucopia

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Cornucopia 1.21: lupa de búsqueda general y precio (~$) en el Catálogo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version121Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clean() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_product_history"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "ultimo-respaldo.json").delete()
        ShadowDialog.reset()
    }

    private fun seed(): CatalogStore {
        val store = CatalogStore(ctx)
        store.saveT3(CatalogStore.T3Item("t3-q", "QUESO AÑEJO", "20000123", "150.00", "0.500"))
        store.saveT13(CatalogStore.T1Item("t13-j", "JAMÓN", "2503999", "010000", "00500"))
        store.saveScanned(CatalogStore.ScannedItem("s1", "ITALPASTA CAB ANGEL", "7501055363056", "EAN13", "0.193", "23.50"))
        store.saveScanned(CatalogStore.ScannedItem("s2", "NUEZ PECANA", "96385074", "EAN8", "0.250"))
        return store
    }

    // ------------------------------------------------------------ lógica

    @Test
    fun search_byNameWithoutAccents_andShowsTheSection() {
        val store = seed()
        val ham = GlobalSearch.find(store, "jamon")
        assertEquals(listOf("JAMÓN / T1.3"), ham.map { it.label })
        val pymam = GlobalSearch.find(store, "pym").map { it.label }
        assertTrue(pymam.contains("PYMAM / T1"))
        assertTrue(pymam.contains("PYMAM / T1.2"))
        assertTrue(GlobalSearch.find(store, "   ").isEmpty())
    }

    @Test
    fun search_findsEditableAndCalculatedNumbers() {
        val store = seed()
        val t3 = FormulaEngine.calculateT3("20000123", "150.00", "0.500")
        assertEquals("007500", t3.amountDigits)
        // Campo editable, importe calculado y código completo.
        for (q in listOf("20000123", "007500", t3.finalCode)) {
            assertTrue("no encontró $q", GlobalSearch.find(store, q).any { it.id == "t3-q" && it.section == "T3" })
        }
        // Código completo calculado de un T1 de fábrica.
        val full = FormulaEngine.calculateT1("2503538", "003200", "01025")
        assertTrue(GlobalSearch.find(store, full).any { it.id == "t1-1" && it.section == "T1" })
        // Catálogo: código, peso y precio; la etiqueta lleva el precio.
        val pasta = GlobalSearch.find(store, "23.50").single { it.id == "s1" }
        assertEquals("ITALPASTA CAB ANGEL / CATÁLOGO · ~$23.50", pasta.label)
        assertTrue(GlobalSearch.find(store, "0.193").any { it.id == "s1" })
        assertEquals("NUEZ PECANA / CATÁLOGO", GlobalSearch.find(store, "96385074").single().label)
        // Nombre + número a la vez.
        assertEquals(listOf("t3-q"), GlobalSearch.find(store, "queso 0.500").map { it.id })
    }

    @Test
    fun search_nameMatchesComeFirst() {
        val store = seed()
        store.saveScanned(CatalogStore.ScannedItem("s3", "CAJA 2000", "ABC-1", "CODE128", ""))
        val hits = GlobalSearch.find(store, "2000")
        assertTrue(hits.first().byName)
        assertEquals("s3", hits.first().id)
        assertTrue(hits.any { it.id == "t3-q" && !it.byName })
    }

    @Test
    fun catalogPrice_isStoredTrashedRestoredAndBackedUp() {
        val store = seed()
        assertEquals("23.50", store.scanned.single { it.id == "s1" }.price)
        assertEquals("", store.scanned.single { it.id == "s2" }.price)
        val exported = CatalogBackup.export(ctx).getJSONObject("secciones").getJSONArray("catalogo")
        val prices = (0 until exported.length()).map { exported.getJSONObject(it) }.associate { it.getString("id") to it.optString("price") }
        assertEquals("23.50", prices["s1"])
        store.moveScannedToTrash("s1")
        val trashId = store.trash.single { it.productId == "s1" }.trashId
        store.restoreTrash(trashId)
        assertEquals("23.50", CatalogStore(ctx).scanned.single { it.id == "s1" }.price)
    }

    // ------------------------------------------------------------ interfaz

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
    private fun MainActivity.buttonTexts() = all().filterIsInstance<Button>().filter { it.isShown }.map { it.text.toString() }
    private fun MainActivity.click(text: String) {
        all().filterIsInstance<Button>().first { it.isShown && it.text.toString() == text }.performClick()
        idle()
    }

    private fun start(): MainActivity {
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        return activity
    }

    @Test
    fun magnifier_searchesLive_opensProduct_andBackReturnsToSearch() {
        seed()
        val activity = start()
        val lupa = activity.all().filterIsInstance<ImageButton>().single { it.contentDescription == "BUSCAR" }
        assertTrue(lupa.isShown)
        lupa.performClick(); idle()

        val field = activity.all().filterIsInstance<EditText>().single { it.isShown }
        field.setText("QUE"); idle()
        assertTrue(activity.buttonTexts().contains("QUESO AÑEJO / T3"))
        field.setText("ZZZZ"); idle()
        assertFalse(activity.buttonTexts().any { it.contains(" / ") })
        field.setText("italpasta"); idle()
        assertTrue(activity.buttonTexts().contains("ITALPASTA CAB ANGEL / CATÁLOGO · ~$23.50"))

        field.setText("007500"); idle()
        activity.click("QUESO AÑEJO / T3")
        assertTrue("abrió el editor de T3", activity.all().filterIsInstance<EditText>().any { it.text.toString() == "150.00" })
        activity.onBackPressed(); idle()
        val again = activity.all().filterIsInstance<EditText>().single { it.isShown }
        assertEquals("007500", again.text.toString())
        assertTrue(activity.buttonTexts().contains("QUESO AÑEJO / T3"))
    }

    @Test
    fun catalogProduct_hasPriceField_andCatalogSearchShowsPrice() {
        seed()
        val activity = start()
        val open = MainActivity::class.java.getDeclaredMethod("showScannedProduct", CatalogStore.ScannedItem::class.java)
            .apply { isAccessible = true }
        open.invoke(activity, CatalogStore(ctx).scanned.single { it.id == "s2" }); idle()
        val texts = activity.all().filter { it.isShown }.mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        assertTrue("falta ~$", texts.contains("~$"))
        val price = activity.all().filterIsInstance<EditText>().single { it.isShown && it.hint?.toString() == "PRECIO" }
        price.setText("41.90")
        activity.click("ACTUALIZAR")
        assertEquals("41.90", CatalogStore(ctx).scanned.single { it.id == "s2" }.price)

        val catalogMethod = MainActivity::class.java.getDeclaredMethod("showScannedCatalog").apply { isAccessible = true }
        catalogMethod.invoke(activity); idle()
        val search = activity.all().filterIsInstance<EditText>().first { it.isShown }
        search.setText("NUEZ"); idle()
        assertTrue(activity.buttonTexts().any { it.startsWith("NUEZ PECANA") && it.endsWith("· ~$41.90") })
        // Por peso también muestra el precio.
        search.setText("0.2"); idle()
        assertTrue(activity.buttonTexts().any { it.startsWith("ITALPASTA") && it.contains("~$23.50") })
    }
}
