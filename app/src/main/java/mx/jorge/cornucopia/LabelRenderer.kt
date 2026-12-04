package mx.jorge.cornucopia

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import java.util.Locale

/** Parámetros de una etiqueta de prueba. */
data class LabelParams(
    val id: Int,
    val payload: String,
    val density: Int,
    val barsLengthMm: Double,
    val barsHeightMm: Double,
    /** Grosor que se quita a cada barra (positivo) o se agrega (negativo), en mm. */
    val reductionMm: Double,
    val dither: Boolean,
    val showNumber: Boolean,
    val numberHeightMm: Double,
    val showParams: Boolean,
    /** Anchos en módulos (barra, espacio, …). null = CODE 128 numérico de [payload]. */
    val widths: List<Int>? = null,
    /** Texto bajo las barras. null = [payload]. */
    val text: String? = null,
    /** Corrimiento a lo largo de la etiqueta, en mm. Positivo = hacia la derecha al leerla. */
    val offsetMm: Double = 0.0,
    /**
     * Cuántos elementos finales (barras y espacios) se dibujan nítidos: orillas en puntos
     * enteros, sin aserrado ni engrosado. 7 = el símbolo Stop del CODE 128.
     */
    val crispTailElements: Int = 0,
    /**
     * Espacios protegidos: cada espacio entre barras conserva al menos 2 columnas (puntos)
     * completamente blancas, sin puntos sueltos del aserrado. Evita que los espacios de
     * 1 módulo (~2.4 puntos) queden con una sola columna blanca y se cierren al imprimir.
     */
    val protectSpaces: Boolean = false,
    /** Impresora para la que se dibuja (resolución y ancho de cabezal). */
    val printer: PrinterProfile = PrinterProfile.D110_M,
    /** Largo de la etiqueta en mm (rollo 14×50 = 50, 12×40 = 40). */
    val labelMm: Double = 50.0,
    /** Familia del código, para elegir la receta. */
    val symbology: Symbology = Symbology.CODE128,
    /** true = botón IMPRIMIR: largo, engrosado y corrimiento salen de la receta al conectar. */
    val autoRecipe: Boolean = false,
    /** true = el largo de etiqueta se toma del rollo detectado al conectar. */
    val autoLabel: Boolean = false,
) {
    fun summary(): String = String.format(
        Locale.US, "#%d %sD%d L%s R%s %s", id, if (symbology == Symbology.EAN) "EAN " else "",
        density, trim(barsLengthMm), trim(reductionMm), if (dither) "ASE" else "LISO"
    ) + (if (offsetMm == 0.0) "" else " C" + (if (offsetMm > 0) "+" else "") + trim(offsetMm)) +
        (if (labelMm == 50.0) "" else " ET" + trim(labelMm))

    companion object {
        fun trim(value: Double): String {
            val s = String.format(Locale.US, "%.2f", value)
            return s.trimEnd('0').trimEnd('.')
        }
    }
}

/**
 * Dibuja el CODE 128 directamente a la resolución de la D110_M (203 dpi = 8 puntos/mm),
 * sin pasar por un PNG intermedio. Las orillas de cada barra caen en posiciones
 * fraccionarias; con "aserrado" activado esa fracción se reparte con Floyd–Steinberg
 * (el borde dentado que los lectores reconocen mejor). Sin aserrado se redondea al
 * punto más cercano y las barras salen lisas.
 */
object LabelRenderer {
    /** Tamaños pensados a 8 puntos/mm; se escalan con [PrinterProfile.scalePx]. */
    private const val PARAMS_TEXT_PX_203 = 9
    private const val GAP_PX_203 = 3
    /** Mínimo de puntos de impresora por módulo (barra o espacio más delgado). */
    const val MIN_MODULE_DOTS = 1.9

    /** Etiqueta lista para imprimir: 96 de ancho × 400 de largo. */
    fun renderForPrinter(p: LabelParams): Bitmap {
        val landscape = renderLandscape(p)
        val rotation = Matrix().apply { postRotate(90f) }
        val portrait = Bitmap.createBitmap(
            landscape, 0, 0, landscape.width, landscape.height, rotation, false
        )
        if (portrait !== landscape) landscape.recycle()
        return portrait
    }

    /** La misma etiqueta acostada (400 × 96), como se lee: para la vista previa. */
    fun renderLandscape(p: LabelParams): Bitmap {
        // Resolución de la impresora: D110_M 400×96 puntos, D11_H 591×144.
        val DOTS_PER_MM = p.printer.dotsPerMm
        val HEAD_PX = p.printer.headPx
        val LABEL_PX = p.printer.labelPx(p.labelMm)
        val PARAMS_TEXT_PX = p.printer.scalePx(PARAMS_TEXT_PX_203)
        val GAP_PX = p.printer.scalePx(GAP_PX_203)

        val widths = p.widths ?: Code128.moduleWidths(p.payload)
        val totalModules = widths.sum()
        val lengthDots = p.barsLengthMm * DOTS_PER_MM
        require(lengthDots in 5.0 * DOTS_PER_MM..(LABEL_PX - DOTS_PER_MM)) {
            "El largo de barras debe estar entre 5 y ${LabelParams.trim(p.labelMm - 1)} mm (etiqueta de ${LabelParams.trim(p.labelMm)} mm)."
        }
        val moduleDots = lengthDots / totalModules
        // Con menos de ~1.9 puntos por módulo (simulación QA: 1.82 falla si la tinta se corre) los espacios de 1 módulo no se pueden dibujar
        // (los "espacios protegidos" se comen las barras) y ningún lector lo lee.
        require(moduleDots >= MIN_MODULE_DOTS) {
            "El código es demasiado largo para esta etiqueta: cada barra delgada mediría " +
                "${LabelParams.trim(moduleDots / DOTS_PER_MM)} mm (mínimo " +
                "${LabelParams.trim(MIN_MODULE_DOTS / DOTS_PER_MM)} mm con ${p.printer.displayName}). " +
                "Usa un código más corto o una etiqueta más larga."
        }
        val reductionDots = p.reductionMm * DOTS_PER_MM
        require(reductionDots < moduleDots) {
            "La reducción (${LabelParams.trim(p.reductionMm)} mm) es mayor que una barra delgada " +
                "(${LabelParams.trim(moduleDots / DOTS_PER_MM)} mm)."
        }

        // Distribución vertical dentro de los 12 mm del cabezal.
        val barsPx = Math.round(p.barsHeightMm * DOTS_PER_MM).toInt()
        val numberPx = if (p.showNumber) Math.round(p.numberHeightMm * DOTS_PER_MM).toInt().coerceAtLeast(5) else 0
        val paramsPx = if (p.showParams) PARAMS_TEXT_PX else 0
        val total = paramsPx + (if (p.showParams) GAP_PX else 0) + barsPx +
            (if (p.showNumber) GAP_PX else 0) + numberPx
        require(barsPx >= DOTS_PER_MM) { "El alto de barras debe ser de al menos 1 mm." }
        require(total <= HEAD_PX) {
            "No cabe en los 12 mm del cabezal: reduce el alto de barras o del número."
        }
        var y = (HEAD_PX - total) / 2
        val paramsTop = y
        if (p.showParams) y += paramsPx + GAP_PX
        val barsTop = y
        y += barsPx
        if (p.showNumber) y += GAP_PX
        val numberTop = y

        // Cobertura de negro de cada columna (0..1) con orillas fraccionarias.
        val coverage = DoubleArray(LABEL_PX)
        val offsetDots = p.offsetMm * DOTS_PER_MM
        var x = (LABEL_PX - lengthDots) / 2.0 + offsetDots
        require(x >= 0.0 && x + lengthDots <= LABEL_PX) {
            "Con ese corrimiento (${LabelParams.trim(p.offsetMm)} mm) el código se sale de la etiqueta."
        }
        val startX = x
        var isBar = true
        for (w in widths) {
            val segment = w * moduleDots
            if (isBar) {
                val a = x + reductionDots / 2.0
                val b = x + segment - reductionDots / 2.0
                addCoverage(coverage, a, b)
            }
            x += segment
            isBar = !isBar
        }

        val w = LABEL_PX
        val h = HEAD_PX
        val lum = DoubleArray(w * h) { 255.0 }
        for (row in barsTop until barsTop + barsPx) {
            for (col in 0 until w) lum[row * w + col] = 255.0 * (1.0 - coverage[col].coerceIn(0.0, 1.0))
        }
        val pixels = IntArray(w * h)
        if (p.dither) floydSteinberg(lum, pixels, w, h) else threshold(lum, pixels)

        // Espacios protegidos (antes del Stop nítido, que se dibuja encima).
        if (p.protectSpaces) {
            var edge = startX
            var bar = true
            for (wd in widths) {
                val next = edge + wd * moduleDots
                if (!bar) {
                    // El espacio real va de la orilla de una barra a la de la siguiente,
                    // contando el engrosado/reducción que se haya aplicado a las barras.
                    // Barra = [x + r/2, x + ancho - r/2], así que el espacio = [orilla - r/2, siguiente + r/2].
                    val spaceA = edge - reductionDots / 2.0
                    val spaceB = next + reductionDots / 2.0
                    val center = (spaceA + spaceB) / 2.0
                    var c0 = Math.round(center - 1.0).toInt()
                    var c1 = c0 + 2
                    // Más todas las columnas que caen completas dentro del espacio.
                    c0 = minOf(c0, Math.ceil(spaceA).toInt())
                    c1 = maxOf(c1, Math.floor(spaceB).toInt())
                    c0 = c0.coerceIn(0, w)
                    c1 = c1.coerceIn(0, w)
                    for (row in barsTop until barsTop + barsPx) {
                        for (col in c0 until c1) pixels[row * w + col] = Color.WHITE
                    }
                }
                edge = next
                bar = !bar
            }
        }

        // Final nítido (Stop): cada orilla cae en un punto entero, cada barra es negra sólida y
        // cada espacio blanco limpio. Se aplica después del aserrado para que el error que reparte
        // Floyd–Steinberg no deje puntos sueltos dentro de los espacios de 1 módulo.
        val tail = p.crispTailElements.coerceIn(0, widths.size)
        if (tail > 0) {
            val tailStartIndex = widths.size - tail
            var edge = startX
            for (i in 0 until tailStartIndex) edge += widths[i] * moduleDots
            var bar = tailStartIndex % 2 == 0
            for (i in tailStartIndex until widths.size) {
                val next = edge + widths[i] * moduleDots
                val c0 = Math.round(edge).toInt().coerceIn(0, w)
                val c1 = Math.round(next).toInt().coerceIn(0, w)
                for (row in barsTop until barsTop + barsPx) {
                    for (col in c0 until c1) pixels[row * w + col] = if (bar) Color.BLACK else Color.WHITE
                }
                edge = next
                bar = !bar
            }
            // Blanco limpio después del Stop (zona de silencio derecha), por si el aserrado
            // de la última barra dejó puntos sueltos.
            val quietEnd = Math.round(edge).toInt().coerceIn(0, w)
            val quietTo = (quietEnd + 2).coerceAtMost(w)
            for (row in barsTop until barsTop + barsPx) for (col in quietEnd until quietTo) pixels[row * w + col] = Color.WHITE
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)

        if (p.showNumber) {
            drawText(out, p.text ?: p.payload, numberTop, numberPx, (w / 2.0 + offsetDots).toFloat(), Paint.Align.CENTER, lengthDots.toFloat())
        }
        if (p.showParams) {
            drawText(out, p.summary(), paramsTop, paramsPx, startX.toFloat(), Paint.Align.LEFT, lengthDots.toFloat())
        }
        return out
    }

    private fun addCoverage(coverage: DoubleArray, a: Double, b: Double) {
        if (b <= a) return
        var col = Math.floor(a).toInt().coerceAtLeast(0)
        val last = Math.ceil(b).toInt().coerceAtMost(coverage.size)
        while (col < last) {
            val overlap = minOf(b, col + 1.0) - maxOf(a, col.toDouble())
            if (overlap > 0) coverage[col] += overlap
            col++
        }
    }

    private fun threshold(lum: DoubleArray, pixels: IntArray) {
        for (i in lum.indices) pixels[i] = if (lum[i] < 128.0) Color.BLACK else Color.WHITE
    }

    private fun floydSteinberg(lum: DoubleArray, pixels: IntArray, w: Int, h: Int) {
        fun add(x: Int, y: Int, v: Double) {
            if (x !in 0 until w || y !in 0 until h) return
            val i = y * w + x
            lum[i] = (lum[i] + v).coerceIn(0.0, 255.0)
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val old = lum[i]
                val new = if (old < 128.0) 0.0 else 255.0
                pixels[i] = if (new == 0.0) Color.BLACK else Color.WHITE
                val err = old - new
                add(x + 1, y, err * 7 / 16)
                add(x - 1, y + 1, err * 3 / 16)
                add(x, y + 1, err * 5 / 16)
                add(x + 1, y + 1, err / 16)
            }
        }
    }

    /**
     * Texto con alto de dígito [heightPx], dibujado aparte y umbralizado para que
     * quede nítido (sin aserrado) y no afecte las barras.
     */
    private fun drawText(
        target: Bitmap, text: String, top: Int, heightPx: Int,
        anchorX: Float, align: Paint.Align, maxWidth: Float,
    ) {
        val w = target.width
        val h = target.height
        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        layer.eraseColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = align
            textSize = 100f
        }
        val bounds = Rect()
        paint.getTextBounds("0", 0, 1, bounds)
        paint.textSize = 100f * heightPx / bounds.height().coerceAtLeast(1)
        val width = paint.measureText(text)
        if (width > maxWidth) paint.textScaleX = maxWidth / width
        paint.getTextBounds("0", 0, 1, bounds)
        val baseline = top - bounds.top.toFloat()
        Canvas(layer).drawText(text, anchorX, baseline, paint)

        val src = IntArray(w * h)
        layer.getPixels(src, 0, w, 0, 0, w, h)
        layer.recycle()
        val dst = IntArray(w * h)
        target.getPixels(dst, 0, w, 0, 0, w, h)
        for (i in src.indices) {
            val px = src[i]
            val l = ((px shr 16 and 0xFF) * 299 + (px shr 8 and 0xFF) * 587 + (px and 0xFF) * 114) / 1000
            if (l < 128) dst[i] = Color.BLACK
        }
        target.setPixels(dst, 0, w, 0, 0, w, h)
    }
}
