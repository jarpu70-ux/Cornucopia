package mx.jorge.cornucopia

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StorageTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private fun prefs() = ctx.getSharedPreferences("cod_catalog_v1", Context.MODE_PRIVATE)

    @Test
    fun damagedT1Item_doesNotWipeOtherLists() {
        val store = CatalogStore(ctx)
        store.saveT2(CatalogStore.T2Item("mio", "MI T2", "10", "1.5", "0201999"))
        val t1 = JSONArray(prefs().getString("t1_items", "[]"))
        t1.put(JSONObject().put("id", "roto").put("name", "SIN PRECIO"))   // le faltan campos
        t1.put("esto no es un objeto")
        t1.put(JSONObject().put("id", 5).put("name", 7).put("code", 2503538).put("price", "003200").put("weight", "01025"))
        prefs().edit().putString("t1_items", t1.toString()).commit()

        val list = store.t1
        assertEquals("4 de fábrica + 2 legibles", 6, list.size)
        assertEquals("2503538", list.last().code)
        assertTrue("T2 propio sigue ahí", store.t2.any { it.id == "mio" })
    }

    @Test
    fun garbageList_keepsCopyAndOthersSurvive() {
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "NUEZ", "7501055363057", "EAN13", "500"))
        prefs().edit().putString("t2_items", "{{{ basura").commit()
        assertEquals(0, store.t2.size)
        assertEquals("{{{ basura", prefs().getString("t2_items_danado", null))
        assertEquals(4, store.t1.size)
        assertEquals(1, store.scanned.size)
    }

    @Test
    fun scannedWithoutPayload_isSkipped_kindDefaults() {
        val arr = JSONArray()
            .put(JSONObject().put("id", "a").put("name", "SIN CÓDIGO"))
            .put(JSONObject().put("id", "b").put("name", "SIN TIPO").put("payload", "ABC"))
        CatalogStore(ctx)
        prefs().edit().putString("scanned_items", arr.toString()).commit()
        val list = CatalogStore(ctx).scanned
        assertEquals(1, list.size)
        assertEquals("CODE128", list[0].kind)
    }

    @Test
    fun trashWithBrokenEntries() {
        CatalogStore(ctx)
        prefs().edit().putString("trash_items", JSONArray()
            .put(JSONObject().put("trashId", "t").put("section", "T1").put("productId", "p").put("name", "N"))
            .put(JSONObject().put("name", "SIN ID"))
            .toString()).commit()
        assertEquals(1, CatalogStore(ctx).trash.size)
    }

    private fun backupUri(text: String): Uri {
        val uri = Uri.parse("content://prueba/respaldo-${text.hashCode()}.json")
        shadowOf(ctx.contentResolver).registerInputStream(uri, ByteArrayInputStream(text.toByteArray()))
        return uri
    }

    @Test
    fun backup_roundTrip_andHostileInput() {
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "NUEZ", "7501055363056", "EAN13", "500"))
        val exported = CatalogBackup.exportText(ctx)

        // Reemplazar con un respaldo hostil: tipos raros, nulos, campos que faltan, formato futuro.
        val hostile = JSONObject()
            .put("formato", 99).put("app", "Cornucopia 9").put("fecha", "2030-01-01T00:00:00")
            .put("secciones", JSONObject()
                .put("t1", JSONArray().put(JSONObject().put("name", JSONObject.NULL).put("code", 2503538)).put(42))
                .put("t2", "no es lista")
                .put("catalogo", JSONArray()
                    .put(JSONObject().put("name", "SIN CÓDIGO"))
                    .put(JSONObject().put("name", "OK").put("payload", "96385074").put("kind", "EAN8").put("peso", 3))
                    .put(JSONObject().put("name", "TIPO RARO").put("payload", "XYZ").put("kind", "QR")))
                .put("papelera", JSONArray().put(JSONObject().put("name", "SIN DATA"))))
        val parsed = CatalogBackup.read(ctx, backupUri(hostile.toString()))
        assertTrue(parsed.summary(), parsed.summary().contains("AVISO") || parsed.summary().contains("nueva"))
        CatalogBackup.importBackup(ctx, parsed, true)

        val after = CatalogStore(ctx)
        assertEquals(1, after.t1.size)
        assertEquals("2503538", after.t1[0].code)
        assertEquals(0, after.t2.size)
        assertEquals(2, after.scanned.size)          // el que no tiene código se descarta
        assertEquals("QR", after.scanned[1].kind)    // la pantalla lo rechaza con aviso, no truena

        // Restaurar el respaldo original devuelve todo.
        CatalogBackup.importBackup(ctx, CatalogBackup.read(ctx, backupUri(exported)), true)
        val restored = CatalogStore(ctx)
        assertEquals(4, restored.t1.size)
        assertEquals("NUEZ", restored.scanned.single().name)

        // COMBINAR no duplica.
        CatalogBackup.importBackup(ctx, CatalogBackup.read(ctx, backupUri(exported)), false)
        assertEquals(1, CatalogStore(ctx).scanned.size)
        assertEquals(4, CatalogStore(ctx).t1.size)
    }

    @Test
    fun t3_storeTrashRestoreAndOldBackupKeepsIt() {
        val store = CatalogStore(ctx)
        assertEquals(0, store.t3.size)
        store.saveT3(CatalogStore.T3Item("t3-a", "PRUEBA", "02309000", "18.54", "2"))
        assertEquals(1, store.t3.size)
        store.moveT3ToTrash("t3-a")
        assertEquals(0, store.t3.size)
        store.restoreTrash(store.trash.single { it.section == "T3" }.trashId)
        assertEquals("18.54", store.t3.single().price)
        assertEquals("02309000", store.t3.single().code)
        store.resetDefaults()                                   // RESTAURAR no toca T3
        assertEquals(1, CatalogStore(ctx).t3.size)

        // Un T3 guardado con la 1.14 (campos first/second) conserva su código.
        ctx.getSharedPreferences("cod_catalog_v1", Context.MODE_PRIVATE).edit().putString("t3_items",
            JSONArray().put(JSONObject().put("id", "v114").put("name", "VIEJO").put("first", "02512100").put("second", "001745")).toString()).commit()
        assertEquals("02512100", CatalogStore(ctx).t3.single().code)
        CatalogStore(ctx).saveT3(CatalogStore.T3Item("t3-a", "PRUEBA", "02309000", "18.54", "2"))

        // Un respaldo de antes de T3 (sin la sección) no borra los T3 al REEMPLAZAR.
        val old = JSONObject().put("formato", 1).put("app", "Cornucopia 1.12").put("fecha", "2026-12-01")
            .put("secciones", JSONObject().put("t1", JSONArray()).put("t12", JSONArray()).put("t2", JSONArray())
                .put("catalogo", JSONArray()).put("papelera", JSONArray()))
        CatalogBackup.importBackup(ctx, CatalogBackup.read(ctx, backupUri(old.toString())), true)
        assertEquals(2, CatalogStore(ctx).t3.size)
        assertTrue(CatalogBackup.exportText(ctx).contains("\"t3\""))
    }

    @Test
    fun backup_rejectsNonBackups() {
        for (text in listOf("", "hola", "[]", "{\"a\":1}", "{\"secciones\": 5}")) {
            try {
                CatalogBackup.read(ctx, backupUri(text))
                fail("debió rechazar: $text")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!, e.message!!.contains("respaldo") || e.message!!.contains("leer"))
            }
        }
    }

    @Test
    fun printLog_capsAndSurvivesCorruption() {
        val req = PrintLog.Request("X", "1", "1", BarcodeKind.CODE128, false, intArrayOf(1))
        repeat(PrintLog.MAX + 30) { PrintLog.recordFailed(ctx, req, "e$it") }
        val entries = PrintLog.entries(ctx)
        assertEquals(PrintLog.MAX, entries.size)
        assertEquals("e${PrintLog.MAX + 29}", entries.first().details)

        val p = ctx.getSharedPreferences("cornucopia_print_log", Context.MODE_PRIVATE)
        p.edit().putString("entries", "[[[").putString("last_request", "{malo").commit()
        assertEquals(0, PrintLog.entries(ctx).size)
        assertNull(PrintLog.lastRequest(ctx))
        PrintLog.recordFailed(ctx, null, "después de dañado")
        assertEquals(1, PrintLog.entries(ctx).size)

        // Densidades fuera de rango se acotan; tipo desconocido = sin solicitud.
        val bad = JSONObject().put("payload", "1").put("kind", "CODE128").put("densities", JSONArray().put(9).put(0))
        assertEquals(listOf(5, 1), PrintLog.Request.fromJson(bad)!!.densities.toList())
        assertNull(PrintLog.Request.fromJson(JSONObject().put("payload", "1").put("kind", "QR")))
        assertNotNull(PrintLog.Request.fromJson(JSONObject().put("payload", "1")))
    }
}
