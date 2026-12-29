package mx.jorge.cornucopia

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 1.31: el reloj imprime directo (ajustes del motor al reloj y registro de lo que imprimió). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version131Test {
    private lateinit var ctx: Context
    private val sender = Version129Test.FakeSender()

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        for (name in WatchLink.SETTINGS_PREFS + listOf("cod_catalog_v1", "cornucopia_reloj", "cornucopia_print_log",
                "cornucopia_product_history"))
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        WatchLink.sender = sender
        CatalogStore(ctx).saveScanned(CatalogStore.ScannedItem("s1", "MEDIA CREMA LALA", "7501020000023", "EAN13", "0.264", "24"))
    }

    @After
    fun tearDown() {
        WatchLink.sender = WatchLink.PlayServicesSender
    }

    private fun waitUntil(timeoutMs: Long = 20_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3))
            if (System.currentTimeMillis() > deadline) throw AssertionError("no pasó a tiempo")
            Thread.sleep(2)
        }
    }

    @Test
    fun ajustesDelMotorParaElReloj() {
        PrintSettings.setPrinter(ctx, PrinterProfile.D11_H)
        Recipes.save(ctx, PrinterProfile.D11_H, 50, Symbology.CODE128, Recipe(39.6, -0.03, 0.2, 1))
        val json = WatchLink.settingsJson(ctx)
        assertEquals(WatchLink.SETTINGS_PREFS.toSet(), json.keys().asSequence().toSet())
        val printer = json.getJSONObject("cornucopia_print").getJSONObject("printer")
        assertEquals("s", printer.getString("t"))
        assertEquals("D11_H", printer.getString("v"))
        val recipes = json.getJSONObject("cornucopia_recipes")
        val length = recipes.keys().asSequence().first { it.endsWith(".length") }
        assertEquals("f", recipes.getJSONObject(length).getString("t"))
        assertEquals(39.6, recipes.getJSONObject(length).getDouble("v"), 0.001)

        WatchLink.pushSettings(ctx, false)
        WatchLink.pushSettings(ctx, false)
        assertEquals(1, sender.data.count { it.first == WatchLink.PATH_SETTINGS })
        Recipes.save(ctx, PrinterProfile.D11_H, 50, Symbology.CODE128, Recipe(40.0, -0.03, 0.2, 1))
        WatchLink.pushSettings(ctx, false)
        assertEquals(2, sender.data.count { it.first == WatchLink.PATH_SETTINGS })
        val sent = JSONObject(sender.data.last { it.first == WatchLink.PATH_SETTINGS }.second["ajustes"] as String)
        assertTrue(sent.has("cornucopia_recipes"))
    }

    @Test
    fun laUltimaLlevaLoNecesarioParaRepetirDirecto() {
        PrintLog.setLastRequest(ctx, PrintLog.Request("PYMAM", "2503538003200010251", "2503538003200010251",
            BarcodeKind.CODE128, false, intArrayOf(1, 2), false, true))
        WatchLink.pushLast(ctx)
        val last = sender.data.last { it.first == WatchLink.PATH_LAST }.second
        assertEquals("2503538003200010251", last["payload"])
        assertEquals("CODE128", last["tipo"])
        assertEquals("startB,", last["banderas"])
        assertEquals("1,2", last["densidades"])
    }

    @Test
    fun elRelojImprimioDirectoYElTelefonoLoAnota() {
        WatchLink.markWatchSeen(ctx)
        val before = PrintLog.entries(ctx).size
        val order = WatchPrinter.Order.fromMessage("nodo", WatchLink.PATH_PRINTED,
            """{"pedido":"d1","id":"s1","copias":1,"densidades":[1,2],"impresas":2}""".toByteArray())!!
        WatchPrinter.recordFromWatch(ctx, order, 2)
        assertEquals(before + 2, PrintLog.entries(ctx).size)
        assertEquals("MEDIA CREMA LALA", PrintLog.lastRequest(ctx)?.name)
        assertEquals(listOf(1, 2), PrintLog.lastRequest(ctx)?.densities?.toList())
        waitUntil { sender.data.any { it.first == WatchLink.PATH_LAST } }

        // Producto T: los campos que traía el reloj quedan guardados.
        val t1 = WatchPrinter.Order.fromMessage("nodo", WatchLink.PATH_PRINTED,
            """{"pedido":"d2","seccion":"T1","id":"t1-1","copias":1,"campos":{"weight":"00850"}}""".toByteArray())!!
        WatchPrinter.recordFromWatch(ctx, t1, 1)
        assertEquals("00850", CatalogStore(ctx).t1.first { it.id == "t1-1" }.weight)
        assertEquals("2503538003200008502", PrintLog.lastRequest(ctx)?.payload)
    }
}
