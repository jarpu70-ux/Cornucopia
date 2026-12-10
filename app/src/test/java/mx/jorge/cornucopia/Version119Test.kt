package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Cornucopia 1.19: ubicación en el respaldo, COMBINAR sin perder productos, fotos y coincidencias. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version119Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clean() {
        for (name in listOf("cod_catalog_v1", "cornucopia_backup"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        ProductPhotos.delete(ctx, "s1")
        ProductPhotos.delete(ctx, "s9")
    }

    private fun backupUri(text: String): Uri {
        val uri = Uri.parse("content://prueba/v119-${text.hashCode()}-${System.nanoTime()}.json")
        shadowOf(ctx.contentResolver).registerInputStream(uri, ByteArrayInputStream(text.toByteArray()))
        return uri
    }

    @Test
    fun export_labelsEveryProductWithItsSection() {
        val store = CatalogStore(ctx)
        store.saveT3(CatalogStore.T3Item("t3-a", "QUESO", "20000123", "150.00", "0.500"))
        store.saveT13(CatalogStore.T1Item("t13-a", "JAMON", "2503999", "010000", "00500"))
        val sections = CatalogBackup.export(ctx).getJSONObject("secciones")
        assertEquals("T1", sections.getJSONArray("t1").getJSONObject(0).getString("ubicacion"))
        assertEquals("T3", sections.getJSONArray("t3").getJSONObject(0).getString("ubicacion"))
        assertEquals("T1.3", sections.getJSONArray("t13").getJSONObject(0).getString("ubicacion"))
        assertEquals("T1.2", sections.getJSONArray("t12").getJSONObject(0).getString("ubicacion"))
        assertEquals("T2", sections.getJSONArray("t2").getJSONObject(0).getString("ubicacion"))
    }

    @Test
    fun import_routesByLabel_evenFromTheWrongListOrALooseList() {
        CatalogStore(ctx)
        val file = JSONObject().put("formato", 1).put("app", "x").put("fecha", "x")
            .put("secciones", JSONObject()
                .put("catalogo", JSONArray()
                    .put(JSONObject().put("id", "x1").put("name", "QUESO").put("code", "20000123")
                        .put("price", "150").put("weight", "0.5").put("ubicacion", "T3"))))
            .put("productos", JSONArray()
                .put(JSONObject().put("id", "x2").put("name", "JAMON").put("code", "2503999")
                    .put("price", "010000").put("weight", "00500").put("ubicacion", "t1.3"))
                .put(JSONObject().put("id", "x3").put("name", "PAN").put("quantity", "10")
                    .put("unitPrice", "1.5").put("productCode", "0201999").put("ubicacion", "T2")))
        CatalogBackup.importBackup(ctx, CatalogBackup.read(ctx, backupUri(file.toString())), false)
        val store = CatalogStore(ctx)
        assertTrue(store.t3.any { it.name == "QUESO" && it.code == "20000123" })
        assertTrue(store.t13.any { it.name == "JAMON" })
        assertTrue(store.t2.any { it.name == "PAN" })
        assertTrue("no se fue al catálogo", store.scanned.none { it.name == "QUESO" })
    }

    @Test
    fun combine_keepsEditedProductsWhoseIdAlreadyExists() {
        // En el teléfono viejo editaste el PYMAM de fábrica (mismo id "t1-1") y creaste otros.
        val old = CatalogStore(ctx)
        old.saveT1(CatalogStore.T1Item("t1-1", "PYMAM", "2503538", "003500", "01025"))
        old.saveT3(CatalogStore.T3Item("t3-1", "QUESO", "20000123", "150", "0.5"))
        old.saveT12(CatalogStore.T12Item("t12-1", "PYMAM CHICO", "2503538", "00300", "0", "00400", "P"))
        val exported = CatalogBackup.exportText(ctx)

        // Teléfono nuevo: solo lo de fábrica, y un T3 distinto que casualmente tiene el mismo id.
        clean()
        val fresh = CatalogStore(ctx)
        fresh.saveT3(CatalogStore.T3Item("t3-1", "CREMA", "20000999", "40", "1"))
        val result = CatalogBackup.importWithConflicts(ctx, CatalogBackup.read(ctx, backupUri(exported)), false)

        // 1.23: el PYMAM editado (mismo nombre, otro precio) ya no se duplica: se pregunta.
        val store = CatalogStore(ctx)
        assertEquals(listOf("T1 · PYMAM"), result.conflicts.map { it.label })
        assertEquals("003200", result.conflicts.single().mine.optString("price"))
        assertEquals("003500", result.conflicts.single().incoming.optString("price"))
        assertEquals(4, store.t1.size)
        assertTrue(store.t3.any { it.name == "QUESO" })
        assertTrue(store.t3.any { it.name == "CREMA" })
        assertEquals("ids distintos", 2, store.t3.map { it.id }.toSet().size)
        assertTrue(store.t12.any { it.name == "PYMAM CHICO" })

        // SÍ: tu PYMAM toma los valores del respaldo, sin duplicarse.
        assertTrue(CatalogBackup.replaceWith(ctx, result.conflicts.single()))
        val replaced = CatalogStore(ctx)
        assertEquals(4, replaced.t1.size)
        assertEquals("003500", replaced.t1.single { it.id == "t1-1" }.price)

        // Importar otra vez no duplica nada ni pregunta.
        val again = CatalogBackup.importWithConflicts(ctx, CatalogBackup.read(ctx, backupUri(exported)), false)
        assertTrue(again.conflicts.isEmpty())
        val after = CatalogStore(ctx)
        assertEquals(4, after.t1.size)
        assertEquals(2, after.t3.size)
        assertEquals(store.t12.size, after.t12.size)
    }

    private fun jpegUri(): Uri {
        val bmp = Bitmap.createBitmap(40, 50, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(200, 120, 40))
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        val uri = Uri.parse("content://prueba/foto-${System.nanoTime()}.jpg")
        shadowOf(ctx.contentResolver).registerInputStream(uri, ByteArrayInputStream(out.toByteArray()))
        return uri
    }

    @Test
    fun photo_isSavedAndTravelsInTheBackup() {
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "NUEZ", "7501055363056", "EAN13", "500"))
        val bytes = ByteArrayOutputStream().also {
            Bitmap.createBitmap(40, 50, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }.toByteArray()
        ProductPhotos.file(ctx, "s1").writeBytes(bytes)
        assertTrue(ProductPhotos.has(ctx, "s1"))

        val exported = CatalogBackup.exportText(ctx)
        assertTrue(JSONObject(exported).getJSONObject("fotos").has("s1"))

        ProductPhotos.delete(ctx, "s1")
        assertFalse(ProductPhotos.has(ctx, "s1"))
        val parsed = CatalogBackup.read(ctx, backupUri(exported))
        assertTrue(parsed.summary(), parsed.summary().contains("FOTOS: 1"))
        CatalogBackup.importBackup(ctx, parsed, true)
        assertTrue("la foto vuelve", ProductPhotos.has(ctx, "s1"))
        assertTrue(ProductPhotos.load(ctx, "s1") != null)

        // Basura en "fotos" no truena ni crea archivos.
        val bad = JSONObject(exported)
        bad.put("fotos", JSONObject().put("s9", "esto no es una imagen"))
        CatalogBackup.importBackup(ctx, CatalogBackup.read(ctx, backupUri(bad.toString())), true)
        assertFalse(ProductPhotos.has(ctx, "s9"))
    }

    @Test
    fun photo_fromCameraOrGallery_isStored() {
        ProductPhotos.saveFrom(ctx, "s1", jpegUri())
        val loaded = ProductPhotos.load(ctx, "s1")
        assertTrue(loaded != null && loaded.width == 40 && loaded.height == 50)
    }

    @Test
    fun matchSummary_saysWhereTheProductIs() {
        val store = CatalogStore(ctx)
        val pymam = FormulaEngine.calculateT1("2503538", "003200", "01025")
        val text = CodeDetails.matchSummary(BarcodeKind.CODE128, pymam, store)
        assertTrue(text, text.contains("T1 · PYMAM"))

        store.saveScanned(CatalogStore.ScannedItem("s1", "NUEZ", "7501055363056", "EAN13", "500"))
        val scanned = CodeDetails.matchSummary(BarcodeKind.EAN13, "7501055363056", store)
        assertTrue(scanned, scanned.contains("CATÁLOGO · NUEZ"))

        val none = CodeDetails.matchSummary(BarcodeKind.EAN13, "7501086801046", store)
        assertTrue(none, none.startsWith("NO COINCIDE"))
    }
}
