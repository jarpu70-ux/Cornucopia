package mx.jorge.cornucopia.reloj

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import java.util.EnumMap

/** El PNG del producto (igual que en el teléfono) y el código grande para pasarlo por un lector. */
object Codigo {

    fun kind(name: String): BarcodeKind = runCatching { BarcodeKind.valueOf(name) }.getOrDefault(BarcodeKind.CODE128)

    /** Mismo dibujo que el PNG de Cornucopia, reducido a [maxWidthPx]. */
    fun label(kind: BarcodeKind, payload: String, maxWidthPx: Int, text: String? = null): Bitmap {
        val full = if (kind == BarcodeKind.EAN13) {
            Ean13Codec.validate(payload)
            Ean13Renderer.render(payload)
        } else {
            ZxingBarcodeRenderer.render(kind, payload, if (text == payload) null else text)
        }
        if (maxWidthPx <= 0 || full.width <= maxWidthPx) return full
        val scaled = Bitmap.createScaledBitmap(full, maxWidthPx, maxOf(1, full.height * maxWidthPx / full.width), true)
        full.recycle()
        return scaled
    }

    /** Módulos del código (true = barra), sin márgenes. */
    fun modules(kind: BarcodeKind, payload: String): BooleanArray {
        if (kind == BarcodeKind.EAN13) {
            Ean13Codec.validate(payload)
            val bits = Ean13Codec.encode(payload)
            return BooleanArray(bits.length) { bits[it] == '1' }
        }
        val format = when (kind) {
            BarcodeKind.EAN8 -> BarcodeFormat.EAN_8
            BarcodeKind.UPCA -> BarcodeFormat.UPC_A
            BarcodeKind.UPCE -> BarcodeFormat.UPC_E
            else -> BarcodeFormat.CODE_128
        }
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
        hints[EncodeHintType.MARGIN] = 0
        // Ancho 1: ZXing devuelve exactamente un punto por módulo.
        val matrix = MultiFormatWriter().encode(payload, format, 1, 1, hints)
        return BooleanArray(matrix.width) { matrix.get(it, 0) }
    }

    /**
     * Código para un lector: cada módulo mide un número entero de puntos (barras nítidas),
     * con margen blanco a los lados y los números abajo.
     */
    fun scan(kind: BarcodeKind, payload: String, maxWidthPx: Int, barHeightPx: Int, textPx: Float,
             text: String? = null): Bitmap {
        val bars = modules(kind, payload)
        val quiet = 10
        val module = maxOf(1, maxWidthPx / (bars.size + quiet * 2))
        val width = (bars.size + quiet * 2) * module
        val textGap = (textPx * 0.35f).toInt()
        val height = barHeightPx + textGap + (textPx * 1.2f).toInt()
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val ink = Paint().apply { color = Color.BLACK; isAntiAlias = false }
        for (i in bars.indices) if (bars[i]) {
            val x = (quiet + i) * module
            canvas.drawRect(x.toFloat(), 0f, (x + module).toFloat(), barHeightPx.toFloat(), ink)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = textPx
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.12f
        }
        canvas.drawText(text ?: display(kind, payload), width / 2f, barHeightPx + textGap + textPx, paint)
        return out
    }

    fun display(kind: BarcodeKind, value: String): String = when {
        kind == BarcodeKind.EAN13 && value.length == 13 -> value.substring(0, 1) + " " + value.substring(1, 7) + " " + value.substring(7)
        kind == BarcodeKind.EAN8 && value.length == 8 -> value.substring(0, 4) + " " + value.substring(4)
        else -> value
    }
}
