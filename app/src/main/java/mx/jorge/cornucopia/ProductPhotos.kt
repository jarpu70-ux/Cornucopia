package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Base64
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fotos de los productos del Catálogo: un JPEG por producto en la memoria privada de la
 * app (files/fotos/<id>.jpg), reducido a 900 px por lado. También viajan en el respaldo
 * (en base64), así que no se pierden al cambiar de versión o de teléfono.
 */
object ProductPhotos {
    private const val MAX_SIDE = 900
    private const val QUALITY = 82

    private fun dir(context: Context): File = File(context.filesDir, "fotos").apply { mkdirs() }

    private fun safe(id: String): String = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    @JvmStatic
    fun file(context: Context, id: String): File = File(dir(context), safe(id) + ".jpg")

    @JvmStatic
    fun has(context: Context, id: String): Boolean = file(context, id).length() > 0

    /** null si el producto no tiene foto (o el archivo está dañado). */
    @JvmStatic
    fun load(context: Context, id: String): Bitmap? {
        val f = file(context, id)
        if (!f.exists()) return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }

    private val thumbs = android.util.LruCache<String, Bitmap>(80)

    /** Vista previa pequeña para las listas (lado mayor ≈ [maxPx]); null si no tiene foto. */
    @JvmStatic
    fun thumbnail(context: Context, id: String, maxPx: Int): Bitmap? {
        val f = file(context, id)
        if (!f.exists() || f.length() == 0L) return null
        val key = "$id:${f.lastModified()}:$maxPx"
        thumbs.get(key)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        val bitmap = runCatching {
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull() ?: return null
        thumbs.put(key, bitmap)
        return bitmap
    }

    /** Copia la imagen (cámara o galería) como foto del producto, reducida. */
    @JvmStatic
    fun saveFrom(context: Context, id: String, uri: Uri) {
        // ImageDecoder respeta la orientación de la foto; si no puede, se lee de forma simple.
        val bitmap = runCatching { BarcodeImage.load(context, uri) }.getOrNull()
            ?: context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalArgumentException("No se pudo leer la imagen.")
        val w = bitmap.width
        val h = bitmap.height
        val scale = min(1.0, MAX_SIDE.toDouble() / max(w, h))
        val small = if (scale < 1.0)
            Bitmap.createScaledBitmap(bitmap, (w * scale).roundToInt(), (h * scale).roundToInt(), true)
        else bitmap
        val target = file(context, id)
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    @JvmStatic
    fun delete(context: Context, id: String) {
        file(context, id).delete()
    }

    /** Para el respaldo: la foto en base64, o null si no tiene. */
    @JvmStatic
    fun toBase64(context: Context, id: String): String? {
        val f = file(context, id)
        if (!f.exists() || f.length() == 0L) return null
        return runCatching { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) }.getOrNull()
    }

    /** Desde el respaldo. Si el texto no es una imagen válida, no hace nada. */
    @JvmStatic
    fun fromBase64(context: Context, id: String, data: String) {
        runCatching {
            val bytes = Base64.decode(data, Base64.DEFAULT)
            if (BitmapFactory.decodeByteArray(bytes, 0, bytes.size) == null) return
            file(context, id).writeBytes(bytes)
        }
    }

    /** Recuadro de «falta foto»: marco punteado con montañas y sol, como en las páginas web. */
    @JvmStatic
    fun placeholder(context: Context): Drawable = Placeholder(context.resources.displayMetrics.density)

    private class Placeholder(private val density: Float) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neu.TRACK }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Neu.HINT
            strokeWidth = 1.6f * density
            pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
        }
        private val shape = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neu.HINT }
        private val rect = RectF()
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val r = 14f * density
            rect.set(b.left + 2f * density, b.top + 2f * density, b.right - 2f * density, b.bottom - 2f * density)
            canvas.drawRoundRect(rect, r, r, fill)
            canvas.drawRoundRect(rect, r, r, stroke)

            // Ícono centrado: un cuadro con dos montañas y un sol.
            val size = min(rect.width(), rect.height()) * 0.42f
            val cx = rect.centerX()
            val cy = rect.centerY()
            val left = cx - size / 2f
            val top = cy - size * 0.4f
            val right = cx + size / 2f
            val bottom = cy + size * 0.4f
            val frame = Paint(stroke).apply { pathEffect = null; strokeWidth = 2f * density }
            canvas.drawRoundRect(RectF(left, top, right, bottom), 4f * density, 4f * density, frame)
            canvas.drawCircle(left + size * 0.72f, top + size * 0.24f, size * 0.09f, shape)
            path.reset()
            path.moveTo(left + size * 0.08f, bottom - size * 0.06f)
            path.lineTo(left + size * 0.36f, top + size * 0.34f)
            path.lineTo(left + size * 0.56f, bottom - size * 0.26f)
            path.lineTo(left + size * 0.70f, top + size * 0.50f)
            path.lineTo(right - size * 0.08f, bottom - size * 0.06f)
            path.close()
            canvas.drawPath(path, shape)
        }

        override fun setAlpha(alpha: Int) {
            fill.alpha = alpha; stroke.alpha = alpha; shape.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fill.colorFilter = colorFilter; stroke.colorFilter = colorFilter; shape.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
