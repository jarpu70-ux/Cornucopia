package mx.jorge.cornucopia

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews

/**
 * Widget del Catálogo: buscador (abre una ventanita flotante para escribir, porque Android no
 * permite escribir dentro de un widget), botón de escaneo (cámara directa) y la lista de
 * productos con miniatura. Después de escanear muestra el PNG y las opciones del código.
 */
class CatalogWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, build(context, id))
        runCatching { manager.notifyAppWidgetViewDataChanged(ids, R.id.wc_list) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_CLOSE_SCAN) {
            WidgetState.clearScan(context)
            refresh(context)
        }
    }

    companion object {
        const val ACTION_CLOSE_SCAN = "mx.jorge.cornucopia.WIDGET_CLOSE_SCAN"
        private const val MAX_OPTIONS = 3

        /** Vuelve a dibujar los widgets del Catálogo (seguro aunque no haya ninguno). */
        @JvmStatic
        fun refresh(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(context, CatalogWidget::class.java))
                if (ids.isEmpty()) return
                for (id in ids) manager.updateAppWidget(id, build(context, id))
                manager.notifyAppWidgetViewDataChanged(ids, R.id.wc_list)
            }
        }

        private fun flags(mutable: Boolean = false) = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)

        private fun popup(context: Context, cls: Class<*>): Intent = Intent(context, cls)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        private fun app(context: Context, action: String, key: String): Intent = Intent(context, MainActivity::class.java)
            .setAction(action)
            // La dirección distingue cada botón (Android junta los que solo cambian en extras).
            .setData(Uri.parse("cornucopia://widget/" + Uri.encode(key)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        @JvmStatic
        fun build(context: Context, widgetId: Int): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_catalog)
            val query = WidgetState.query(context)
            if (query.isEmpty()) {
                v.setTextViewText(R.id.wc_query, "BUSCAR NOMBRE O PESO")
                v.setTextColor(R.id.wc_query, Neu.HINT)
            } else {
                v.setTextViewText(R.id.wc_query, query.uppercase())
                v.setTextColor(R.id.wc_query, Neu.TEXT)
            }
            v.setOnClickPendingIntent(R.id.wc_search, PendingIntent.getActivity(
                context, 1, popup(context, WidgetSearchActivity::class.java), flags()))
            v.setOnClickPendingIntent(R.id.wc_scan, PendingIntent.getActivity(
                context, 2, popup(context, WidgetScanActivity::class.java), flags()))

            val read = WidgetState.scan(context)
            if (read == null) showList(context, v, widgetId, query) else showScan(context, v, read)
            return v
        }

        private fun showList(context: Context, v: RemoteViews, widgetId: Int, query: String) {
            v.setViewVisibility(R.id.wc_list_box, View.VISIBLE)
            v.setViewVisibility(R.id.wc_scan_box, View.GONE)
            val service = Intent(context, CatalogWidgetService::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            service.data = Uri.parse(service.toUri(Intent.URI_INTENT_SCHEME))
            @Suppress("DEPRECATION")
            v.setRemoteAdapter(R.id.wc_list, service)
            v.setEmptyView(R.id.wc_list, R.id.wc_empty)
            v.setTextViewText(R.id.wc_empty,
                if (query.isEmpty()) "TODAVÍA NO HAY PRODUCTOS EN EL CATÁLOGO."
                else "SIN RESULTADOS PARA «${query.uppercase()}».")
            val open = Intent(context, MainActivity::class.java)
                .setAction(WidgetState.ACTION_OPEN_PRODUCT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            v.setPendingIntentTemplate(R.id.wc_list, PendingIntent.getActivity(context, 3, open, flags(mutable = true)))
        }

        private fun showScan(context: Context, v: RemoteViews, read: ScanCode.Read) {
            v.setViewVisibility(R.id.wc_list_box, View.GONE)
            v.setViewVisibility(R.id.wc_scan_box, View.VISIBLE)
            v.setTextViewText(R.id.wc_scan_title, read.kind.label + " · " + read.payload)
            val maxWidth = WidgetUi.dp(context, 300f)
            runCatching { WidgetUi.label(read, maxWidth) }
                .onSuccess { v.setImageViewBitmap(R.id.wc_scan_image, it); v.setViewVisibility(R.id.wc_scan_image, View.VISIBLE) }
                .onFailure { v.setViewVisibility(R.id.wc_scan_image, View.GONE) }

            val close = PendingIntent.getBroadcast(context, 4,
                Intent(context, CatalogWidget::class.java).setAction(ACTION_CLOSE_SCAN), flags())
            v.setOnClickPendingIntent(R.id.wc_scan_close, close)
            v.setOnClickPendingIntent(R.id.wc_opt_close, close)

            val options = ArrayList<Pair<String, PendingIntent>>()
            val matches = ScanCode.matches(read.kind, read.payload, CatalogStore(context))
            if (matches.isNotEmpty()) {
                v.setTextViewText(R.id.wc_scan_status,
                    if (matches.size == 1) "YA EXISTE: " + matches[0].label
                    else "YA ESTÁ EN: " + matches.joinToString("; ") { it.label })
                v.setTextColor(R.id.wc_scan_status, Neu.OK)
                for ((i, match) in matches.withIndex()) {
                    val intent = app(context, WidgetState.ACTION_OPEN_MATCH, "abrir/${match.section}/${match.id}")
                        .putExtra(WidgetState.EXTRA_SECTION, match.section)
                        .putExtra(WidgetState.EXTRA_PRODUCT_ID, match.id)
                    options.add("ABRIR " + match.label to PendingIntent.getActivity(context, 20 + i, intent, flags()))
                }
            } else {
                v.setTextViewText(R.id.wc_scan_status, "NO ESTÁ EN EL CATÁLOGO NI EN LAS SECCIONES.")
                v.setTextColor(R.id.wc_scan_status, Neu.WARN)
                for ((i, section) in ScanCode.addOptions(read).withIndex()) {
                    if (section == "CATÁLOGO") {
                        val intent = popup(context, WidgetIntakeActivity::class.java)
                            .setData(Uri.parse("cornucopia://widget/ingresar/" + read.payload))
                            .putExtra(WidgetState.EXTRA_PAYLOAD, read.payload)
                            .putExtra(WidgetState.EXTRA_KIND, read.kind.name)
                        options.add("INGRESAR AL CATÁLOGO" to PendingIntent.getActivity(context, 30 + i, intent, flags()))
                    } else {
                        val intent = app(context, WidgetState.ACTION_ADD_SCANNED, "agregar/$section/${read.payload}")
                            .putExtra(WidgetState.EXTRA_SECTION, section)
                            .putExtra(WidgetState.EXTRA_PAYLOAD, read.payload)
                            .putExtra(WidgetState.EXTRA_KIND, read.kind.name)
                        options.add("AGREGAR A $section" to PendingIntent.getActivity(context, 30 + i, intent, flags()))
                    }
                }
            }
            val slots = intArrayOf(R.id.wc_opt1, R.id.wc_opt2, R.id.wc_opt3)
            for (i in 0 until MAX_OPTIONS) {
                if (i < options.size) {
                    v.setViewVisibility(slots[i], View.VISIBLE)
                    v.setTextViewText(slots[i], options[i].first)
                    v.setOnClickPendingIntent(slots[i], options[i].second)
                } else {
                    v.setViewVisibility(slots[i], View.GONE)
                }
            }
        }
    }
}
