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

/** Cornucopia 1.28: ficha del Catálogo con 5 botones; la foto se toma tocando su recuadro. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version128Test {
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

    @Test
    fun catalogProduct_fiveButtons_andThePhotoBoxTakesThePhoto() {
        CatalogStore(ctx).saveScanned(CatalogStore.ScannedItem("s1", "ITALPASTA CAB ANGEL", "7501079011001", "EAN13", "0.193"))
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java, Intent(ctx, MainActivity::class.java)
            .setAction(WidgetState.ACTION_OPEN_PRODUCT).putExtra(WidgetState.EXTRA_PRODUCT_ID, "s1")).setup().get()
        idle()
        val buttons = views(activity.window.decorView).filterIsInstance<Button>().filter { it.isShown }.map { it.text.toString() }
        assertEquals(listOf("IMPRIMIR", "DETALLES", "ACTUALIZAR", "GUARDAR EN GALERÍA", "DESHACER"), buttons)

        val box = views(activity.window.decorView).first { it.isShown && it.contentDescription?.toString() in setOf("SIN FOTO", "FALTA FOTO", "FOTO DEL PRODUCTO") }
        box.performClick(); idle()
        assertEquals("FOTO DEL PRODUCTO", shadowOf(ShadowDialog.getLatestDialog() as AlertDialog).title.toString())
    }
}
