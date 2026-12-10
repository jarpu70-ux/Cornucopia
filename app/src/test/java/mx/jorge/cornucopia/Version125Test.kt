package mx.jorge.cornucopia

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Cornucopia 1.25: botones de metal liso, rectangulares, del tamaño de los de antes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version125Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clean() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_print_log"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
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

    private fun MainActivity.metal() = views(window.decorView).filterIsInstance<ImageButton>()
        .filter { it.isShown && it.contentDescription?.toString() in setOf("T1", "T2", "T3", "CATÁLOGO") }
    private fun MainActivity.tap(label: String) { metal().single { it.contentDescription == label }.performClick(); idle() }
    private fun MainActivity.title() = views(window.decorView).filterIsInstance<TextView>()
        .first { it.isShown && it !is Button && it.text.isNotBlank() }.text.toString()

    private fun start() = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { idle() }

    private fun dp(v: Int) = Math.round(v * ctx.resources.displayMetrics.density)

    @Test
    fun metalButtons_areRectanglesOfTheOldSize_inTwoColumns() {
        val activity = start()
        val metal = activity.metal()
        assertEquals(4, metal.size)
        // Mismo alto visible que los rectángulos de antes (70dp con 7dp de sombra arriba y abajo).
        assertTrue(metal.all { it.height == dp(MainActivity.METAL_HEIGHT_DP) })
        // Rectángulos anchos, los cuatro del mismo tamaño.
        assertTrue(metal.all { it.width > it.height * 2 })
        assertTrue(metal.maxOf { it.width } - metal.minOf { it.width } <= 1)
        // Dos columnas: T1 y T2 arriba, T3 y CATÁLOGO abajo.
        val loc = metal.map { IntArray(2).also { a -> it.getLocationOnScreen(a) } }
        assertEquals(loc[0][1], loc[1][1]); assertEquals(loc[2][1], loc[3][1])
        assertEquals(loc[0][0], loc[2][0]); assertEquals(loc[1][0], loc[3][0])
        assertTrue(loc[2][1] > loc[0][1] && loc[1][0] > loc[0][0])
        // Alineados con las orillas visibles del botón HISTORIAL.
        val history = views(activity.window.decorView).filterIsInstance<Button>().single { it.isShown && it.text.startsWith("HISTORIAL") }
        val h = IntArray(2).also { history.getLocationOnScreen(it) }
        val m = Neu.marginPx(activity)
        assertEquals(h[0] + m, loc[0][0])
        assertEquals(h[0] + history.width - m, loc[1][0] + metal[1].width)
    }

    @Test
    fun metalButtons_haveMetalBackgroundAndUndistortedEmblem() {
        val activity = start()
        for (b in activity.metal()) {
            assertTrue(b.background != null && b.drawable != null)
            assertEquals(android.widget.ImageView.ScaleType.FIT_CENTER, b.scaleType)
            assertTrue(b.clipToOutline)
        }
    }
}
