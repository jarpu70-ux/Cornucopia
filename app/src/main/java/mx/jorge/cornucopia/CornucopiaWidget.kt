package mx.jorge.cornucopia

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/**
 * Widget de la pantalla de inicio: estado de la impresora (batería, rollo, etiqueta),
 * imagen de la última etiqueta impresa con sus parámetros, y botón REPETIR ÚLTIMA.
 *
 * El botón abre Cornucopia con el diálogo de impresión ya listo (con vista previa), no
 * imprime a ciegas: un toque accidental en la pantalla de inicio no gasta etiquetas.
 */
class CornucopiaWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, build(context))
    }

    companion object {
        const val ACTION_REPEAT_LAST = "mx.jorge.cornucopia.REPEAT_LAST"

        /** Refresca todos los widgets puestos. Seguro de llamar aunque no haya ninguno. */
        @JvmStatic
        fun updateAll(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(context, CornucopiaWidget::class.java))
                if (ids.isEmpty()) return
                val views = build(context)
                for (id in ids) manager.updateAppWidget(id, views)
            }
        }

        private fun build(context: Context): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_cornucopia)
            v.setTextViewText(R.id.widget_status, PrinterStatusStore.compactLine(context))

            val remaining = PrinterStatusStore.remaining(context)
            if (PrinterStatusStore.rollIsLow(context)) {
                v.setViewVisibility(R.id.widget_warning, View.VISIBLE)
                v.setTextViewText(R.id.widget_warning,
                    if (remaining == 0) "⚠ ROLLO TERMINADO" else "⚠ QUEDAN $remaining ETIQUETAS")
            } else {
                v.setViewVisibility(R.id.widget_warning, View.GONE)
            }

            val image = PrintLog.lastImage(context)
            if (image != null) {
                v.setViewVisibility(R.id.widget_label, View.VISIBLE)
                v.setImageViewBitmap(R.id.widget_label, image)
            } else {
                v.setViewVisibility(R.id.widget_label, View.GONE)
            }
            v.setTextViewText(R.id.widget_params,
                PrintLog.lastDetails(context) ?: "AÚN NO HAY IMPRESIONES.")

            val last = PrintLog.lastRequest(context)
            v.setViewVisibility(R.id.widget_repeat, if (last != null) View.VISIBLE else View.GONE)

            val open = Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            v.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(
                context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

            val repeat = Intent(context, MainActivity::class.java)
                .setAction(ACTION_REPEAT_LAST)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            v.setOnClickPendingIntent(R.id.widget_repeat, PendingIntent.getActivity(
                context, 1, repeat, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }
    }
}
