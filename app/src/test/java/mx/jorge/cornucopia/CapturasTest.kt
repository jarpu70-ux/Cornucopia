package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Capturas de las pantallas principales (app/build/qa/capturas) para revisarlas a ojo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CapturasTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val out = File("build/qa/capturas").apply { mkdirs() }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun MainActivity.capture(name: String) {
        idle(); Thread.sleep(300); idle()
        val root = window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun MainActivity.call(method: String, vararg args: Pair<Class<*>, Any?>) {
        MainActivity::class.java.getDeclaredMethod(method, *args.map { it.first }.toTypedArray())
            .apply { isAccessible = true }.invoke(this, *args.map { it.second }.toTypedArray())
        idle()
    }

    @Test
    fun capturas() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_product_history"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "DOLORES GDE", "7501045400860", "EAN13", "0.35", "40"))
        store.saveScanned(CatalogStore.ScannedItem("s2", "ITALPASTA CAB ANGEL", "7501079011001", "EAN13", "0.193", "23.50"))
        val photo = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2E86C1.toInt()) }
        ProductPhotos.file(ctx, "s1").outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        PrintLog.setLastRequest(ctx, PrintLog.Request("PYMAM", "2503538003200010251", "2503538003200010251",
            BarcodeKind.CODE128, false, intArrayOf(1)))

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.capture("1-inicio")
        val t1 = ArrayList<android.view.View>()
        activity.window.decorView.findViewsWithText(t1, "T1", android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        t1.first().performClick(); idle()
        val folder = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val root = folder.window!!.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(out, "1b-carpeta-t1.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        folder.dismiss(); idle()
        activity.call("showScannedCatalog")
        activity.capture("2-catalogo")
        activity.call("showScannedProduct", CatalogStore.ScannedItem::class.java to CatalogStore(ctx).findScanned("s1"))
        activity.capture("3-producto-catalogo")
        val originClass = Class.forName("mx.jorge.cornucopia.MainActivity\$Origin")
        val home = originClass.enumConstants!!.first { (it as Enum<*>).name == "HOME" }
        val code = FormulaEngine.calculateT1("2509999", "001500", "00750")
        activity.call("showBarcode", String::class.java to null, String::class.java to code, String::class.java to code,
            BarcodeKind::class.java to BarcodeKind.CODE128, originClass to home, Runnable::class.java to null)
        activity.capture("4-escaneado-t1")

        // 1.26: lector Steren e INGRESAR PRODUCTO.
        store.saveScanned(CatalogStore.ScannedItem("s3", "", "7502252481000", "EAN13", ""))
        activity.call("showScannedCatalog")
        activity.capture("5-catalogo-con-mas")
        activity.call("showIntake")
        activity.capture("6-ingresar-esperando")
        activity.call("onScannerRead", String::class.java to "7501055363056")
        activity.capture("7-ingresar-producto")
        activity.call("showHome")
        activity.call("onScannerRead", String::class.java to "201030083203")
        dialogCapture("8-lector-ventana-ean")
        activity.call("onScannerRead", String::class.java to code)
        dialogCapture("9-lector-ventana-t1")
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss(); idle()
        // PNG de un producto T1: IMPRIMIR, GUARDAR, VER, CANCELAR.
        activity.call("showT1Editor", CatalogStore.T1Item::class.java to CatalogStore(ctx).t1.first())
        activity.window.decorView.let { root ->
            val all = ArrayList<android.view.View>()
            root.findViewsWithText(all, "GUARDAR Y GENERAR", android.view.View.FIND_VIEWS_WITH_TEXT)
            all.first().performClick(); idle()
            all.clear()
            activity.window.decorView.findViewsWithText(all, "GENERAR IMAGEN", android.view.View.FIND_VIEWS_WITH_TEXT)
            all.first().performClick(); idle()
        }
        activity.capture("10-png-producto-t1")
    }

    private fun dialogCapture(name: String) {
        idle(); Thread.sleep(300); idle()
        val root = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
