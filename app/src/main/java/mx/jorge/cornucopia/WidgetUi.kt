package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Piezas compartidas por el widget del Catálogo y sus ventanitas flotantes. */
object WidgetUi {

    fun dp(context: Context, value: Float): Int = Math.round(value * context.resources.displayMetrics.density)

    /** Miniatura cuadrada con esquinas redondeadas (la foto del producto o el recuadro vacío). */
    @JvmStatic
    fun thumbnail(context: Context, id: String, sizePx: Int): Bitmap {
        val photo = ProductPhotos.thumbnail(context, id, sizePx * 2)
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val radius = sizePx * 0.18f
        if (photo != null) {
            val side = minOf(photo.width, photo.height).toFloat()
            val scale = sizePx / side
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(-(photo.width * scale - sizePx) / 2f, -(photo.height * scale - sizePx) / 2f)
            }
            val shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
            canvas.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), radius, radius, paint)
        } else {
            val placeholder = ProductPhotos.placeholder(context)
            placeholder.setBounds(0, 0, sizePx, sizePx)
            placeholder.draw(canvas)
        }
        return out
    }

    /** PNG del código (el mismo que genera la app al escanear), reducido para el widget. */
    @JvmStatic
    fun label(read: ScanCode.Read, maxWidthPx: Int): Bitmap {
        val full = if (read.kind == BarcodeKind.EAN13) {
            Ean13Codec.validate(read.payload)
            Ean13Renderer.render(read.payload)
        } else {
            ZxingBarcodeRenderer.render(read.kind, read.payload)
        }
        val scaled = if (full.width > maxWidthPx) {
            Bitmap.createScaledBitmap(full, maxWidthPx, Math.max(1, full.height * maxWidthPx / full.width), true)
        } else full
        // Blanco y negro: RGB_565 ocupa la mitad (el widget tiene un límite de memoria).
        return scaled.copy(Bitmap.Config.RGB_565, false)
    }

    /** Fila de producto (miniatura, nombre, peso) para las ventanitas flotantes. */
    @JvmStatic
    fun productRow(context: Context, item: CatalogStore.ScannedItem, onClick: View.OnClickListener): View {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(context, 6f), 0, dp(context, 6f))
        row.isClickable = true
        row.setOnClickListener(onClick)
        row.contentDescription = CatalogList.name(item)
        val size = dp(context, 52f)
        val thumb = ImageView(context)
        thumb.setImageBitmap(thumbnail(context, item.id, size))
        row.addView(thumb, LinearLayout.LayoutParams(size, size))

        val texts = LinearLayout(context)
        texts.orientation = LinearLayout.VERTICAL
        val name = TextView(context)
        name.text = CatalogList.name(item).uppercase()
        name.setTextColor(Neu.TEXT)
        name.textSize = 15f
        name.typeface = Typeface.DEFAULT_BOLD
        name.maxLines = 2
        texts.addView(name)
        val details = TextView(context)
        details.text = CatalogList.details(item)
        details.setTextColor(Neu.MUTED)
        details.textSize = 13f
        texts.addView(details)
        val textParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        textParams.marginStart = dp(context, 14f)
        row.addView(texts, textParams)

        val chevron = ImageView(context)
        chevron.setImageResource(R.drawable.ic_chevron)
        chevron.setColorFilter(Neu.MUTED)
        row.addView(chevron, LinearLayout.LayoutParams(dp(context, 18f), dp(context, 18f)))
        return row
    }
}
