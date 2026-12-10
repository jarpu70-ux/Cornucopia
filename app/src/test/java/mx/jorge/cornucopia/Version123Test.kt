package mx.jorge.cornucopia

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.os.Looper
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
import java.io.ByteArrayInputStream

/** Cornucopia 1.23: COMBINAR pregunta «¿SUSTITUIR?» (SÍ / NO / REVISAR) en vez de duplicar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version123Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clean() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_product_history"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        ShadowDialog.reset()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun backupUri(text: String): Uri {
        val uri = Uri.parse("content://prueba/v123-${System.nanoTime()}.json")
        shadowOf(ctx.contentResolver).registerInputStream(uri, ByteArrayInputStream(text.toByteArray()))
        return uri
    }

    /** Respaldo con PYMAM y CCHBCO editados y un producto nuevo; luego el catálogo vuelve a fábrica. */
    private fun backupWithTwoEdits(): CatalogBackup.Parsed {
        val store = CatalogStore(ctx)
        store.saveT1(CatalogStore.T1Item("t1-1", "PYMAM", "2503538", "003500", "01025"))
        store.saveT1(CatalogStore.T1Item("t1-2", "cchbco ", "2503659", "016300", "00300"))
        store.saveT1(CatalogStore.T1Item("t1-9", "NUEVO", "2509999", "001000", "00100"))
        val text = CatalogBackup.exportText(ctx)
        clean()
        CatalogStore(ctx)
        return CatalogBackup.read(ctx, backupUri(text))
    }

    private fun startImport(parsed: CatalogBackup.Parsed): MainActivity {
        ctx.getSharedPreferences("cornucopia_backup", Context.MODE_PRIVATE).edit().putLong("slot", Long.MAX_VALUE).commit()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        MainActivity::class.java.getDeclaredMethod("finishImport", CatalogBackup.Parsed::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(activity, parsed, false)
        idle()
        return activity
    }

    private fun latest() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun AlertDialog.title() = shadowOf(this).title.toString()
    private fun AlertDialog.message() = shadowOf(this).message.toString()
    private fun AlertDialog.press(which: Int) { getButton(which).performClick(); idle() }

    private fun price(id: String) = CatalogStore(ctx).t1.single { it.id == id }.price

    @Test
    fun combine_detectsSameNameWithOtherValues_withoutDuplicating() {
        val result = CatalogBackup.importWithConflicts(ctx, backupWithTwoEdits(), false)
        assertEquals(listOf("T1 · PYMAM", "T1 · CCHBCO"), result.conflicts.map { it.label })
        assertEquals("2503538 · 003200 · 01025", result.conflicts[0].mineText)
        assertEquals("2503538 · 003500 · 01025", result.conflicts[0].incomingText)
        assertEquals(1, result.changed) // solo NUEVO
        assertEquals(5, CatalogStore(ctx).t1.size)
    }

    @Test
    fun dialog_no_keepsYours() {
        startImport(backupWithTwoEdits())
        val ask = latest()
        assertEquals("¿SUSTITUIR?", ask.title())
        assertTrue(ask.message().contains("• T1 · PYMAM"))
        assertEquals("SÍ", ask.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        assertEquals("NO", ask.getButton(AlertDialog.BUTTON_NEGATIVE).text.toString())
        assertEquals("REVISAR", ask.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
        ask.press(AlertDialog.BUTTON_NEGATIVE)
        assertEquals("003200", price("t1-1"))
        assertEquals("00272", CatalogStore(ctx).t1.single { it.id == "t1-2" }.weight)
        assertEquals(5, CatalogStore(ctx).t1.size)
        assertTrue(latest().message().contains("SE AGREGÓ 1 PRODUCTO."))
    }

    @Test
    fun dialog_si_replacesAll() {
        startImport(backupWithTwoEdits())
        latest().press(AlertDialog.BUTTON_POSITIVE)
        assertEquals("003500", price("t1-1"))
        assertEquals("00300", CatalogStore(ctx).t1.single { it.id == "t1-2" }.weight)
        assertEquals(5, CatalogStore(ctx).t1.size)
        assertTrue(latest().message().contains("SE SUSTITUYERON 2."))
    }

    @Test
    fun dialog_revisar_asksOneByOne() {
        startImport(backupWithTwoEdits())
        latest().press(AlertDialog.BUTTON_NEUTRAL)
        val first = latest()
        assertEquals("¿SUSTITUIR? (1 DE 2)", first.title())
        assertTrue(first.message().contains("TUYO:\n2503538 · 003200 · 01025"))
        assertTrue(first.message().contains("DEL RESPALDO:\n2503538 · 003500 · 01025"))
        first.press(AlertDialog.BUTTON_POSITIVE)
        val second = latest()
        assertEquals("¿SUSTITUIR? (2 DE 2)", second.title())
        second.press(AlertDialog.BUTTON_NEGATIVE)
        assertEquals("003500", price("t1-1"))
        assertEquals("00272", CatalogStore(ctx).t1.single { it.id == "t1-2" }.weight)
        assertTrue(latest().message().contains("SE SUSTITUYÓ 1."))
    }
}
