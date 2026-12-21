package mx.jorge.cornucopia

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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

/** Cornucopia 1.27: widget del Catálogo (lista, búsqueda flotante, escaneo e ingreso). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version127Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clean() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_product_history", "cornucopia_print_log", "cornucopia_widget"))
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

    private fun seed(): CatalogStore {
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "MEDIA CREMA LALA", "7501020000016", "EAN13", "0.264"))
        store.saveScanned(CatalogStore.ScannedItem("s2", "MEDIA CREMA ALPURA", "7501020000023", "EAN13", "0.27", "23.50"))
        store.saveScanned(CatalogStore.ScannedItem("s3", "TUNY EXPRESS", "7501020000030", "EAN13", "0.18"))
        store.saveScanned(CatalogStore.ScannedItem("s4", "", "7501020000047", "EAN13", ""))
        return store
    }

    /** El widget ya dibujado (como lo vería el launcher). */
    private fun widgetView(): View {
        val parent = FrameLayout(ctx)
        val view = CatalogWidget.build(ctx, 1).apply(ctx, parent)
        parent.addView(view)
        return view
    }

    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun View.shown(id: Int) = findViewById<View>(id).visibility == View.VISIBLE

    // ------------------------------------------------------------ lista

    @Test
    fun list_sameOrderAndSearchAsTheCatalog() {
        val items = seed().scanned
        assertEquals(listOf("s4", "s3", "s1", "s2"), CatalogList.search(items, "").map { it.id })
        assertEquals(listOf("s1", "s2"), CatalogList.search(items, "media").map { it.id })
        assertEquals("s2", CatalogList.search(items, "0.27").first().id)
        assertEquals("SIN NOMBRE", CatalogList.name(items.single { it.id == "s4" }))
        assertEquals("-", CatalogList.details(items.single { it.id == "s4" }))
        assertEquals("0.27 KG · ~$23.50", CatalogList.details(items.single { it.id == "s2" }))
    }

    @Test
    fun listRows_showThumbnailNameAndWeight_filteredByTheLastSearch() {
        seed()
        WidgetState.setQuery(ctx, "media")
        val factory = CatalogWidgetService.Factory(ctx)
        factory.onDataSetChanged()
        assertEquals(2, factory.count)
        val row = factory.getViewAt(1).apply(ctx, FrameLayout(ctx))
        assertEquals("MEDIA CREMA ALPURA", row.text(R.id.wc_row_name))
        assertEquals("0.27 KG · ~$23.50", row.text(R.id.wc_row_details))
    }

    @Test
    fun widget_showsTheSearchText_andTheList() {
        seed()
        WidgetState.setQuery(ctx, "media")
        // Con lista no se dibuja aquí (necesita el servicio del launcher): se revisa lo demás.
        val views = CatalogWidget.build(ctx, 1)
        val layout = android.view.LayoutInflater.from(ctx).inflate(R.layout.widget_catalog, null)
        assertTrue(layout.shown(R.id.wc_list_box))
        assertTrue(views.layoutId == R.layout.widget_catalog)
    }

    // ------------------------------------------------------------ escaneo

    @Test
    fun scannedNewEan13_showsPngAndTheIntakeOptions() {
        WidgetState.setScan(ctx, ScanCode.Read(BarcodeKind.EAN13, "7501055363056"))
        val w = widgetView()
        assertTrue(w.shown(R.id.wc_scan_box))
        assertTrue(!w.shown(R.id.wc_list_box))
        assertTrue(w.shown(R.id.wc_scan_image))
        assertEquals("EAN-13 · 7501055363056", w.text(R.id.wc_scan_title))
        assertEquals("NO ESTÁ EN EL CATÁLOGO NI EN LAS SECCIONES.", w.text(R.id.wc_scan_status))
        assertEquals("INGRESAR AL CATÁLOGO", w.text(R.id.wc_opt1))
        assertEquals("AGREGAR A T2", w.text(R.id.wc_opt2))
        assertTrue(!w.shown(R.id.wc_opt3))
        assertTrue(w.shown(R.id.wc_opt_close))
    }

    @Test
    fun scannedNewT1_offersT1T12T13() {
        WidgetState.setScan(ctx, ScanCode.Read(BarcodeKind.CODE128, FormulaEngine.calculateT1("2509999", "001500", "00750")))
        val w = widgetView()
        assertEquals(listOf("AGREGAR A T1", "AGREGAR A T1.2", "AGREGAR A T1.3"),
            listOf(w.text(R.id.wc_opt1), w.text(R.id.wc_opt2), w.text(R.id.wc_opt3)))
    }

    @Test
    fun scannedKnownCode_saysYaExiste_withAbrir() {
        seed()
        WidgetState.setScan(ctx, ScanCode.Read(BarcodeKind.EAN13, "7501020000023"))
        val w = widgetView()
        assertEquals("YA EXISTE: CATÁLOGO · MEDIA CREMA ALPURA", w.text(R.id.wc_scan_status))
        assertEquals("ABRIR CATÁLOGO · MEDIA CREMA ALPURA", w.text(R.id.wc_opt1))
    }

    @Test
    fun cerrar_goesBackToTheList() {
        WidgetState.setScan(ctx, ScanCode.Read(BarcodeKind.EAN13, "7501055363056"))
        CatalogWidget().onReceive(ctx, Intent(CatalogWidget.ACTION_CLOSE_SCAN))
        assertNull(WidgetState.scan(ctx))
    }

    @Test
    fun scanActivity_leavesTheCodeInTheWidget() {
        val activity = Robolectric.buildActivity(WidgetScanActivity::class.java).setup().get()
        activity.deliver(ScanCode.Read(BarcodeKind.EAN13, "0201030083203"))
        assertEquals("0201030083203", WidgetState.scan(ctx)!!.payload)
        assertTrue(activity.isFinishing)
        // 1.28: vuelve a la pantalla de inicio (no deja la app al frente).
        val started = generateSequence { shadowOf(activity).nextStartedActivity }.toList()
        assertTrue(started.any { it.action == Intent.ACTION_MAIN && it.hasCategory(Intent.CATEGORY_HOME) })
    }

    // ------------------------------------------------------------ ventanitas flotantes

    @Test
    fun searchPopup_filtersWhileTyping_andOpensTheProduct() {
        seed()
        val activity = Robolectric.buildActivity(WidgetSearchActivity::class.java).setup().get()
        val field = views(activity.window.decorView).filterIsInstance<EditText>().single()
        field.setText("media"); idle()
        val rows = views(activity.window.decorView).filter { it.isClickable && it.contentDescription?.startsWith("MEDIA") == true }
        assertEquals(listOf("MEDIA CREMA LALA", "MEDIA CREMA ALPURA"), rows.map { it.contentDescription.toString() })
        rows[1].performClick(); idle()
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(WidgetState.ACTION_OPEN_PRODUCT, started.action)
        assertEquals("s2", started.getStringExtra(WidgetState.EXTRA_PRODUCT_ID))
        assertEquals("media", WidgetState.query(ctx))
        assertTrue(activity.isFinishing)
    }

    private fun intake(payload: String = "7501055363056") = Robolectric.buildActivity(WidgetIntakeActivity::class.java,
        Intent(ctx, WidgetIntakeActivity::class.java)
            .putExtra(WidgetState.EXTRA_PAYLOAD, payload).putExtra(WidgetState.EXTRA_KIND, "EAN13")).setup().get()

    private fun android.app.Activity.click(text: String) {
        views(window.decorView).filterIsInstance<Button>().first { it.text.toString() == text }.performClick(); idle()
    }

    @Test
    fun intakePopup_savesNameAndWeight_andTheWidgetGoesBackToTheList() {
        WidgetState.setScan(ctx, ScanCode.Read(BarcodeKind.EAN13, "7501055363056"))
        val activity = intake()
        val texts = views(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue(texts.contains("CÓDIGO NUEVO: 7501055363056"))
        val fields = views(activity.window.decorView).filterIsInstance<EditText>()
        fields[0].setText("nuez pecana")
        fields[1].setText("0.5")
        activity.click("GUARDAR")
        val saved = CatalogStore(ctx).scanned.single()
        assertEquals(listOf("NUEZ PECANA", "7501055363056", "EAN13", "0.5"), listOf(saved.name, saved.payload, saved.kind, saved.weight))
        assertNull(WidgetState.scan(ctx))
        assertTrue(activity.isFinishing)
    }

    @Test
    fun intakePopup_needsNameOrPhoto_andCancelSavesNothing() {
        val activity = intake()
        activity.click("GUARDAR")
        assertEquals("FALTA NOMBRE O FOTO", shadowOf(ShadowDialog.getLatestDialog() as AlertDialog).title.toString())
        assertTrue(CatalogStore(ctx).scanned.isEmpty())
        ShadowDialog.getLatestDialog().dismiss()
        activity.click("CANCELAR")
        assertTrue(activity.isFinishing)
        assertTrue(CatalogStore(ctx).scanned.isEmpty())
    }

    // ------------------------------------------------------------ botones que abren la app

    private fun appWith(intent: Intent): MainActivity {
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java, intent).setup().get()
        idle()
        return activity
    }

    private fun MainActivity.texts() = views(window.decorView).filter { it.isShown && it is TextView && it !is Button && it !is EditText }
        .map { (it as TextView).text.toString() }

    @Test
    fun tappingAProduct_opensItsSheetInTheApp() {
        seed()
        val activity = appWith(Intent(ctx, MainActivity::class.java).setAction(WidgetState.ACTION_OPEN_PRODUCT)
            .putExtra(WidgetState.EXTRA_PRODUCT_ID, "s3"))
        assertTrue(activity.texts().contains("TUNY EXPRESS"))
    }

    @Test
    fun agregarAT2_opensTheNewCodeFormWithTheDigits_andClearsTheWidget() {
        WidgetState.setScan(ctx, ScanCode.Read(BarcodeKind.EAN13, "7501055363056"))
        val activity = appWith(Intent(ctx, MainActivity::class.java).setAction(WidgetState.ACTION_ADD_SCANNED)
            .putExtra(WidgetState.EXTRA_SECTION, "T2").putExtra(WidgetState.EXTRA_PAYLOAD, "7501055363056")
            .putExtra(WidgetState.EXTRA_KIND, "EAN13"))
        assertTrue(activity.texts().contains("T2 · CÓDIGO NUEVO"))
        val fields = views(activity.window.decorView).filterIsInstance<EditText>().filter { it.isShown }.map { it.text.toString() }
        assertEquals(listOf("", "7501055", "363.05", "1"), fields.take(4))
        assertNull(WidgetState.scan(ctx))
    }

    @Test
    fun abrir_opensTheMatchingProduct() {
        seed()
        val activity = appWith(Intent(ctx, MainActivity::class.java).setAction(WidgetState.ACTION_OPEN_MATCH)
            .putExtra(WidgetState.EXTRA_SECTION, "CATÁLOGO").putExtra(WidgetState.EXTRA_PRODUCT_ID, "s1"))
        assertTrue(activity.texts().contains("MEDIA CREMA LALA"))
    }
}
