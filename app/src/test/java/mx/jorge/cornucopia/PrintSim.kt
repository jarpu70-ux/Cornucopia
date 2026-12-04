package mx.jorge.cornucopia

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.util.EnumMap
import kotlin.math.exp
import kotlin.math.abs

/**
 * Simulación física de la impresión térmica y de la lectura.
 *
 * 1. Cada punto del cabezal se calienta como una mancha gaussiana (σ en puntos).
 * 2. El papel se ennegrece donde la energía supera un umbral: umbral bajo = tinta que se
 *    corre (barras más gruesas, D2 / rollo sensible); umbral alto = impresión débil
 *    (barras delgadas, D1 / rollo poco sensible).
 * 3. El lector ve la etiqueta con algo de desenfoque y la decodifica con ZXing.
 */
object PrintSim {
    const val SCALE = 4

    data class Condition(val name: String, val sigmaDots: Double, val threshold: Double, val scanBlurDots: Double)

    val NOMINAL = Condition("NOMINAL", 0.35, 0.50, 0.5)
    val BLEED = Condition("SE CORRE", 0.45, 0.32, 0.6)
    val FADED = Condition("DÉBIL", 0.35, 0.66, 0.6)
    val ALL = listOf(NOMINAL, BLEED, FADED)

    /** Página como la recibe la impresora ([fila a lo largo][columna del cabezal]) → acostada [y][x]. */
    fun landscape(page: Array<BooleanArray>): Array<BooleanArray> {
        val rows = page.size; val cols = page[0].size
        return Array(cols) { y -> BooleanArray(rows) { x -> page[x][cols - 1 - y] } }
    }

    /** Papel impreso a SCALE subpuntos por punto: true = negro. */
    fun printPaper(land: Array<BooleanArray>, c: Condition): Array<BooleanArray> {
        val h = land.size * SCALE; val w = land[0].size * SCALE
        val energy = Array(h) { y -> DoubleArray(w) { x -> if (land[y / SCALE][x / SCALE]) 1.0 else 0.0 } }
        val blurred = blur(energy, c.sigmaDots * SCALE)
        return Array(h) { y -> BooleanArray(w) { x -> blurred[y][x] >= c.threshold } }
    }

    /** Imagen que ve el lector (gris), con margen blanco alrededor. */
    fun scannerView(paper: Array<BooleanArray>, c: Condition): Pair<IntArray, IntArray> {
        val m = 12 * SCALE
        val h = paper.size + 2 * m; val w = paper[0].size + 2 * m
        val ink = Array(h) { y -> DoubleArray(w) { x ->
            val py = y - m; val px = x - m
            if (py in paper.indices && px in paper[0].indices && paper[py][px]) 1.0 else 0.0
        } }
        val seen = blur(ink, c.scanBlurDots * SCALE)
        val pixels = IntArray(w * h) { i ->
            val v = (255 * (1.0 - seen[i / w][i % w]) * 0.92 + 10).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Pair(pixels, intArrayOf(w, h))
    }

    fun decode(pixels: IntArray, w: Int, h: Int): String? {
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
        hints[DecodeHintType.TRY_HARDER] = true
        hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(
            BarcodeFormat.CODE_128, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8,
            BarcodeFormat.UPC_A, BarcodeFormat.UPC_E,
        )
        val source = RGBLuminanceSource(w, h, pixels)
        for (bin in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source))) {
            val r = runCatching { MultiFormatReader().decode(BinaryBitmap(bin), hints) }.getOrNull()
            if (r != null) return r.text
        }
        return null
    }

    /**
     * Mide barras y espacios en la fila central de las barras del papel impreso y los
     * compara con los anchos ideales. Devuelve (elementos medidos, peor desviación en
     * módulos, espacio más angosto en puntos).
     */
    fun measure(paper: Array<BooleanArray>, ideal: List<Int>, moduleDots: Double): Triple<Int, Double, Double> {
        // Fila con más transiciones = dentro de las barras.
        var bestRow = 0; var bestT = -1
        for (y in paper.indices step SCALE) {
            var t = 0
            for (x in 1 until paper[y].size) if (paper[y][x] != paper[y][x - 1]) t++
            if (t > bestT) { bestT = t; bestRow = y }
        }
        val row = paper[bestRow]
        val first = row.indexOfFirst { it }; val last = row.indexOfLast { it }
        if (first < 0) return Triple(0, 99.0, 0.0)
        val runs = ArrayList<Int>()
        var cur = row[first]; var len = 0
        for (x in first..last) {
            if (row[x] == cur) len++ else { runs.add(len); cur = row[x]; len = 1 }
        }
        runs.add(len)
        var worst = 0.0
        var minSpace = Double.MAX_VALUE
        val sub = moduleDots * SCALE
        for (i in runs.indices) {
            val dots = runs[i] / SCALE.toDouble()
            if (i % 2 == 1) minSpace = minOf(minSpace, dots)
            if (i < ideal.size) worst = maxOf(worst, abs(runs[i] / sub - ideal[i]))
        }
        if (runs.size != ideal.size) worst = maxOf(worst, 99.0)
        return Triple(runs.size, worst, if (minSpace == Double.MAX_VALUE) 0.0 else minSpace)
    }

    private fun blur(src: Array<DoubleArray>, sigma: Double): Array<DoubleArray> {
        if (sigma <= 0.01) return src
        val r = (sigma * 3).toInt().coerceAtLeast(1)
        val k = DoubleArray(2 * r + 1) { i -> exp(-((i - r) * (i - r)) / (2 * sigma * sigma)) }
        val sum = k.sum(); for (i in k.indices) k[i] /= sum
        val h = src.size; val w = src[0].size
        val tmp = Array(h) { DoubleArray(w) }
        for (y in 0 until h) for (x in 0 until w) {
            var acc = 0.0
            for (i in -r..r) { val xx = (x + i).coerceIn(0, w - 1); acc += src[y][xx] * k[i + r] }
            tmp[y][x] = acc
        }
        val out = Array(h) { DoubleArray(w) }
        for (y in 0 until h) for (x in 0 until w) {
            var acc = 0.0
            for (i in -r..r) { val yy = (y + i).coerceIn(0, h - 1); acc += tmp[yy][x] * k[i + r] }
            out[y][x] = acc
        }
        return out
    }
}
