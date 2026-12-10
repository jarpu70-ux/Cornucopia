package mx.jorge.cornucopia

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.util.Calendar

/** Cornucopia 1.20: DESHACER (anteriores / originales), guardar al salir y respaldos 4 PM / 00:00. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version120Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clean() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_product_history"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "ultimo-respaldo.json").delete()
        ShadowDialog.reset()
    }

    // ------------------------------------------------------------ horarios

    private fun at(day: Int, hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, day, hour, minute, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun schedule_onlyAt4pmAndMidnight() {
        val morning = BackupScheduler.next(at(8, 9, 30))
        assertEquals(at(8, 16, 0), morning.time); assertEquals("1600", morning.label)
        val evening = BackupScheduler.next(at(8, 16, 0))
        assertEquals(at(9, 0, 0), evening.time); assertEquals("0000", evening.label)
        val late = BackupScheduler.next(at(8, 23, 59))
        assertEquals(at(9, 0, 0), late.time)
        assertEquals(at(8, 0, 0), BackupScheduler.previous(at(8, 15, 59)).time)
        assertEquals(at(8, 16, 0), BackupScheduler.previous(at(8, 16, 0)).time)
        assertEquals(at(8, 16, 0), BackupScheduler.previous(at(8, 23, 0)).time)
    }

    @Test
    fun scheduledBackup_marksTheSlotEvenWithoutChanges() {
        CatalogStore(ctx)
        CatalogBackup.scheduledBackup(ctx, at(8, 16, 0), "1600")
        assertEquals(at(8, 16, 0), CatalogBackup.lastScheduledSlot(ctx))
        // Un horario viejo no retrocede la marca.
        CatalogBackup.scheduledBackup(ctx, at(8, 0, 0), "0000")
        assertEquals(at(8, 16, 0), CatalogBackup.lastScheduledSlot(ctx))
    }

    // ------------------------------------------------------------ editores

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

    private fun MainActivity.field(value: String): EditText =
        views(window.decorView).filterIsInstance<EditText>().first { it.isEnabled && it.text.toString() == value }

    private fun MainActivity.click(text: String) {
        views(window.decorView).filterIsInstance<Button>()
            .first { it.isShown && it.text.toString().equals(text, ignoreCase = true) }.performClick()
        idle()
    }

    /** Abre la app sin que el respaldo de "ponerse al día" cambie el último respaldo. */
    private fun start(): MainActivity {
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        return activity
    }

    private fun MainActivity.open(method: String, type: Class<*>, product: Any) {
        MainActivity::class.java.getDeclaredMethod(method, type).apply { isAccessible = true }.invoke(this, product)
        idle()
    }

    /** Abre DESHACER y elige 0 = valores anteriores, 1 = valores originales. */
    private fun MainActivity.undo(which: Int): String {
        click("DESHACER")
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        val item = shadowOf(dialog).items[which].toString()
        shadowOf(dialog).clickOnItem(which)
        idle()
        return item
    }

    @Test
    fun t1_keepsFieldsOnLeaving_andUndoOffersPreviousAndFactory() {
        val store = CatalogStore(ctx)
        val factory = store.t1.first()
        assertNotNull(store.getOriginalT1(factory.id))
        val activity = start()

        // 1) Cambiar el precio y GUARDAR Y GENERAR → esos son los "anteriores".
        activity.open("showT1Editor", CatalogStore.T1Item::class.java, factory)
        activity.field(factory.price).setText("000111")
        activity.click("GUARDAR Y GENERAR")
        assertEquals("000111", CatalogStore(ctx).t1.first { it.id == factory.id }.price)

        // 2) Cambiar otra vez y salir con VOLVER, sin generar: se conserva.
        activity.open("showT1Editor", CatalogStore.T1Item::class.java, CatalogStore(ctx).t1.first { it.id == factory.id })
        activity.field("000111").setText("000222")
        activity.onBackPressed(); idle()
        val kept = CatalogStore(ctx).t1.first { it.id == factory.id }
        assertEquals("000222", kept.price)

        // 3) Al volver a entrar están los últimos valores; DESHACER los regresa.
        activity.open("showT1Editor", CatalogStore.T1Item::class.java, kept)
        val price = activity.field("000222")
        assertTrue(activity.undo(0).contains("000111"))
        assertEquals("000111", price.text.toString())
        assertTrue(activity.undo(1).contains("DE FÁBRICA"))
        assertEquals(factory.price, price.text.toString())

        // 4) Lo restablecido se queda al salir.
        activity.onBackPressed(); idle()
        assertEquals(factory.price, CatalogStore(ctx).t1.first { it.id == factory.id }.price)
    }

    @Test
    fun t3_originalsComeFromTheLastBackup_orEqualPreviousWithoutOne() {
        val store = CatalogStore(ctx)
        store.saveT3(CatalogStore.T3Item("t3-a", "QUESO", "20000123", "150.00", "0.500"))
        CatalogBackup.remember(ctx, CatalogBackup.exportText(ctx))   // último respaldo: 150.00
        store.saveT3(CatalogStore.T3Item("t3-b", "JAMON", "20000456", "80.00", "1.000"))  // no está en el respaldo

        val activity = start()

        activity.open("showT3Editor", CatalogStore.T3Item::class.java, CatalogStore(ctx).t3.first { it.id == "t3-a" })
        activity.field("150.00").setText("175.50")
        activity.click("GUARDAR Y GENERAR")
        activity.open("showT3Editor", CatalogStore.T3Item::class.java, CatalogStore(ctx).t3.first { it.id == "t3-a" })
        val price = activity.field("175.50")
        price.setText("199.99")
        assertTrue(activity.undo(1).contains("DEL ÚLTIMO RESPALDO"))
        assertEquals("150.00", price.text.toString())
        activity.undo(0)
        assertEquals("175.50", price.text.toString())

        // Sin respaldo: originales = anteriores.
        activity.open("showT3Editor", CatalogStore.T3Item::class.java, CatalogStore(ctx).t3.first { it.id == "t3-b" })
        val other = activity.field("80.00")
        other.setText("90.00")
        assertTrue(activity.undo(1).contains("SIN RESPALDO"))
        assertEquals("80.00", other.text.toString())
    }

    @Test
    fun leavingWithEmptyName_keepsTheOldName() {
        val store = CatalogStore(ctx)
        store.saveT13(CatalogStore.T1Item("t13-a", "JAMON", "2503999", "010000", "00500"))
        val activity = start()
        activity.open("showT13Editor", CatalogStore.T1Item::class.java, CatalogStore(ctx).t13.first())
        activity.field("JAMON").setText("")
        activity.field("010000").setText("020000")
        activity.onBackPressed()
        idle()
        val saved = CatalogStore(ctx).t13.first()
        assertEquals("JAMON", saved.name)
        assertEquals("020000", saved.price)
    }
}
