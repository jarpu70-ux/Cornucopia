package mx.jorge.cornucopia

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/** Filas de la lista del widget: miniatura, nombre y peso de cada producto del Catálogo. */
class CatalogWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    class Factory(private val context: Context) : RemoteViewsFactory {
        private var items: List<CatalogStore.ScannedItem> = emptyList()

        override fun onCreate() {}
        override fun onDestroy() {}

        override fun onDataSetChanged() {
            items = CatalogList.search(CatalogStore(context).scanned, WidgetState.query(context)).take(LIMIT)
        }

        override fun getCount(): Int = items.size

        override fun getViewAt(position: Int): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_catalog_row)
            val item = items.getOrNull(position) ?: return v
            v.setTextViewText(R.id.wc_row_name, CatalogList.name(item).uppercase())
            v.setTextViewText(R.id.wc_row_details, CatalogList.details(item))
            v.setImageViewBitmap(R.id.wc_row_thumb, WidgetUi.thumbnail(context, item.id, WidgetUi.dp(context, 48f)))
            v.setContentDescription(R.id.wc_row, CatalogList.name(item))
            v.setOnClickFillInIntent(R.id.wc_row, Intent().putExtra(WidgetState.EXTRA_PRODUCT_ID, item.id))
            return v
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = items.getOrNull(position)?.id?.hashCode()?.toLong() ?: position.toLong()
        override fun hasStableIds(): Boolean = true
    }

    companion object {
        const val LIMIT = 200
    }
}
