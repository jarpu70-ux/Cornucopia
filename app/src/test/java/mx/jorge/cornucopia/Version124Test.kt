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

/** Cornucopia 1.24: cuatro botones de metal en el inicio y la carpeta T1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version124Test {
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

    @Test
    fun home_hasFourNamelessMetalButtons_andCenteredHistory() {
        val activity = start()
        val metal = activity.metal()
        assertEquals(listOf("T1", "T2", "T3", "CATÁLOGO"), metal.map { it.contentDescription.toString() })
        assertTrue(metal.all { it.width == it.height && it.width > 0 })
        val buttons = views(activity.window.decorView).filterIsInstance<Button>().filter { it.isShown }
        assertFalse(buttons.any { it.text.contains("CODE 128") || it.text.toString() == "CATÁLOGO" })
        val history = buttons.single { it.text.startsWith("HISTORIAL") }
        assertEquals(Gravity.CENTER, history.gravity and Gravity.CENTER)
    }

    @Test
    fun t1_isAFolderWithT1_T12_T13() {
        val activity = start()
        activity.tap("T1")
        val folder = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals("T1", shadowOf(folder).title.toString())
        val inside = views(folder.window!!.decorView).filterIsInstance<Button>().filter { it.isShown }.map { it.text.toString() }
        assertTrue(inside.containsAll(listOf("T1\nCODE 128", "T1.2\nCODE 128", "T1.3\nCODE 128")))
        views(folder.window!!.decorView).filterIsInstance<Button>().first { it.text.toString() == "T1.2\nCODE 128" }.performClick()
        idle()
        assertFalse(folder.isShowing)
        assertEquals("T1.2 · CODE 128", activity.title())
    }

    @Test
    fun otherMetalButtons_openTheirSections() {
        val activity = start()
        activity.tap("T2"); assertTrue(activity.title().startsWith("T2"))
        activity.onBackPressed(); idle()
        activity.tap("T3"); assertTrue(activity.title().startsWith("T3"))
        activity.onBackPressed(); idle()
        activity.tap("CATÁLOGO"); assertEquals("CATÁLOGO", activity.title())
    }
}
