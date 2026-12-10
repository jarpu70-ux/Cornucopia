package mx.jorge.cornucopia

import android.app.AlertDialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog

/**
 * Recorre todas las pantallas: desde INICIO toca cada botón (y cada opción de cada
 * ventana) hasta 4 niveles, reiniciando la app en cada camino. Cualquier excepción es
 * una falla. Se omiten solo los botones que abren otra app (cámara, galería, NIIMBOT).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiCrawlTest {

    private val skip = setOf(
        "CON LA CÁMARA", "IMPRIMIR EN NIIMBOT", "TOMAR FOTO", "ELEGIR IMAGEN",
        "DESDE UNA IMAGEN DE LA GALERÍA", "GUARDAR RESPALDO EN…", "IMPORTAR RESPALDO",
    )
    private val noRecurse = setOf("INICIO", "VOLVER", "CANCELAR", "ACEPTAR")

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun buttons(root: View): List<Button> {
        val out = ArrayList<Button>()
        fun walk(v: View) {
            if (v is Button && v.isShown && v.isEnabled) out.add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun screenText(root: View): String {
        val sb = StringBuilder()
        fun walk(v: View) {
            if (v is TextView && v.isShown) sb.append(v.text).append('|')
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return sb.toString()
    }

    /** Opciones tocables en lo que esté al frente: ventana abierta o pantalla. */
    private fun options(activity: MainActivity): List<String> {
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing) {
            val out = ArrayList<String>()
            if (dialog is AlertDialog) {
                val items = runCatching { shadowOf(dialog).items }.getOrNull()
                items?.forEachIndexed { i, it -> out.add("ITEM:$i:$it") }
                for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE)) {
                    val b = dialog.getButton(which)
                    if (b != null && b.isShown) out.add("DLG:$which:${b.text}")
                }
            }
            dialog.window?.decorView?.let { root -> buttons(root).filter { b -> out.none { it.endsWith(":${b.text}") } }.forEach { out.add("VIEW:${it.text}") } }
            return out
        }
        return buttons(activity.window.decorView).map { "BTN:${it.text}" } +
            iconButtons(activity.window.decorView).map { "NAV:${it.contentDescription}" }
    }

    /** Íconos tocables: la banda inferior, la lupa y los botones de metal del inicio (CALIBRACIÓN abre otra actividad). */
    private val navLabels = setOf("INICIO", "RESPALDO", "ESCANEAR", "PAPELERA", "BUSCAR", "T1", "T2", "T3", "CATÁLOGO")

    private fun iconButtons(root: View): List<android.widget.ImageButton> {
        val out = ArrayList<android.widget.ImageButton>()
        fun walk(v: View) {
            if (v is android.widget.ImageButton && v.isShown && v.contentDescription?.toString() in navLabels) out.add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun press(activity: MainActivity, option: String) {
        val dialog = ShadowDialog.getLatestDialog()
        val dialogStep = option.startsWith("ITEM:") || option.startsWith("DLG:") || option.startsWith("VIEW:")
        // Ventanas que dependen de tareas en segundo plano pueden no repetirse igual.
        if (dialogStep && (dialog == null || !dialog.isShowing || (option.startsWith("ITEM:") || option.startsWith("DLG:")) && dialog !is AlertDialog))
            throw NotReproducible()
        when {
            option.startsWith("ITEM:") -> {
                val i = option.split(":")[1].toInt()
                shadowOf(dialog as AlertDialog).clickOnItem(i)
            }
            option.startsWith("DLG:") -> (dialog as AlertDialog).getButton(option.split(":")[1].toInt()).performClick()
            option.startsWith("VIEW:") -> buttons(dialog!!.window!!.decorView).first { "VIEW:${it.text}" == option }.performClick()
            option.startsWith("NAV:") -> {
                if (dialog != null && dialog.isShowing) dialog.dismiss()
                iconButtons(activity.window.decorView).first { "NAV:${it.contentDescription}" == option }.performClick()
            }
            else -> {
                if (dialog != null && dialog.isShowing) dialog.dismiss()
                // Las horas del historial cambian entre corridas: se comparan sin dígitos.
                val want = option.replace(Regex("[0-9]"), "#")
                buttons(activity.window.decorView).first { "BTN:${it.text}".replace(Regex("[0-9]"), "#") == want }.performClick()
            }
        }
        idle(); Thread.sleep(40); idle()
    }

    private fun label(option: String) = option.substringAfterLast(':').replace('\n', ' ').trim()

    /** Datos para que ninguna pantalla quede vacía: catálogo, historial, rollo casi terminado. */
    private class NotReproducible : RuntimeException()

    private fun seed() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        // Cada camino empieza desde el mismo estado.
        for (name in listOf("cod_catalog_v1", "cornucopia_backup", "cornucopia_form", "cornucopia_history",
                "cornucopia_print", "cornucopia_print_log", "cornucopia_printer_status", "cornucopia_recipes",
                "cornucopia_rolls", "niimbot_automation", "cornucopia_product_history"))
            ctx.getSharedPreferences(name, android.content.Context.MODE_PRIVATE).edit().clear().commit()
        java.io.File(ctx.filesDir, "ultimo-respaldo.json").delete()
        val store = CatalogStore(ctx)
        store.saveScanned(CatalogStore.ScannedItem("s1", "NUEZ PECANA", "7501055363056", "EAN13", "500"))
        store.saveScanned(CatalogStore.ScannedItem("s2", "ALMENDRA", "96385074", "EAN8", "250"))
        store.saveScanned(CatalogStore.ScannedItem("s3", "CAJA", "ABC-1234", "CODE128", ""))
        store.saveScanned(CatalogStore.ScannedItem("s4", "RARO", "XYZ", "QR", "1"))
        val req = PrintLog.Request("PYMAM", "2503538003200010259", "2503538003200010259", BarcodeKind.CODE128, false, intArrayOf(1))
        PrintLog.setLastRequest(ctx, req)
        PrintLog.recordFailed(ctx, req, "PRUEBA DE ERROR")
        PrintLog.recordFailed(ctx, null, "SIN SOLICITUD")
        ctx.getSharedPreferences("cornucopia_printer_status", android.content.Context.MODE_PRIVATE).edit()
            .putString("printer", "NIIMBOT D11_H").putInt("battery", 3).putLong("time", 1_700_000_000_000)
            .putInt("total", 150).putInt("used", 140).putString("barcode", "ZZZ").putString("chip", "ZZZ · 150 · tipo 1")
            .commit()
        store.moveT2ToTrash("t2-6")
    }

    @Test
    fun everyButtonOnEveryScreen() {
        val visited = HashSet<String>()
        val problems = ArrayList<String>()
        val log = ArrayList<String>()
        var paths = 0
        val queue = ArrayDeque<List<String>>()
        queue.add(emptyList())
        while (queue.isNotEmpty() && paths < 900) {
            val path = queue.removeFirst()
            paths++
            ShadowDialog.reset()
            seed()
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val activity = controller.get()
            idle()
            try {
                for (step in path) press(activity, step)
            } catch (_: NotReproducible) {
                controller.pause().stop().destroy()
                continue
            } catch (t: Throwable) {
                val where = (t.stackTrace.firstOrNull { it.className.startsWith("mx.jorge") } ?: t.stackTrace.firstOrNull())
                problems.add("- ${path.joinToString(" → ") { label(it) }}: **${t.javaClass.simpleName}: ${t.message}** en $where")
                controller.pause().stop().destroy()
                continue
            }
            val dialog = ShadowDialog.getLatestDialog()
            val signature = if (dialog != null && dialog.isShowing)
                "DLG:" + ((dialog as? AlertDialog)?.let { shadowOf(it).title } ?: "") + screenText(dialog.window!!.decorView)
            else screenText(activity.window.decorView)
            if (visited.add(signature.take(400)) && path.size < 6) {
                val title = signature.substringBefore('|').take(40)
                log.add("- ${if (path.isEmpty()) "INICIO" else path.joinToString(" → ") { label(it) }} ⇒ $title")
                for (opt in options(activity)) {
                    val name = label(opt)
                    if (name in skip) continue
                    val next = path + opt
                    if (path.isNotEmpty() && label(path.last()) in noRecurse) continue
                    queue.add(next)
                }
            }
            controller.pause().stop().destroy()
        }
        QaReport.section("Recorrido de botones (${paths} caminos, ${visited.size} pantallas/ventanas distintas)",
            log.take(400) + listOf("", "### Fallas") + (if (problems.isEmpty()) listOf("- Ninguna.") else problems))
        assertTrue("Fallas en la interfaz:\n" + problems.joinToString("\n"), problems.isEmpty())
    }
}
