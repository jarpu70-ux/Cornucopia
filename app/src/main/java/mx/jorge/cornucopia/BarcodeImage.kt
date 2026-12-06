package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lee códigos de barras desde una imagen (galería o foto) y verifica su calidad.
 *
 * - [load] abre la imagen ya girada según su EXIF y reducida a un tamaño manejable.
 * - [decode] busca CODE 128, EAN-13, EAN-8, UPC-A y UPC-E con ZXing (también girada 90°).
 * - [verify] mide las barras a lo largo de la línea donde se leyó el código, como un
 *   verificador sencillo: patrón, grosor de barras y espacios, margen blanco y tamaño.
 */
object BarcodeImage {

    class Decoded(
        @JvmField val kind: BarcodeKind,
        @JvmField val text: String,
        @JvmField val bitmap: Bitmap,
        val x0: Float, val y0: Float, val x1: Float, val y1: Float,
    )

    enum class Level { OK, WARN, BAD, INFO }

    class Line(@JvmField val level: Level, @JvmField val text: String)

    class Report(
        @JvmField val verdictLevel: Level,
        @JvmField val verdict: String,
        @JvmField val lines: List<Line>,
        @JvmField val preview: Bitmap,
        /** Símbolos CODE 128 medidos en la imagen (null si no se pudieron medir). */
        @JvmField val symbols: List<Int>? = null,
    )

    private const val MAX_SIDE = 2400

    // ------------------------------------------------------------------ cargar y leer

    @JvmStatic
    fun load(context: Context, uri: Uri): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = min(1.0, MAX_SIDE.toDouble() / max(w, h))
            if (scale < 1.0) decoder.setTargetSize((w * scale).roundToInt(), (h * scale).roundToInt())
        }.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** null si no se encontró ningún código compatible. */
    @JvmStatic
    fun decode(bitmap: Bitmap): Decoded? {
        for (angle in intArrayOf(0, 90)) {
            val img = if (angle == 0) bitmap else rotate(bitmap, angle)
            val result = read(img) ?: continue
            val kind = kindOf(result.barcodeFormat) ?: continue
            val pts = result.resultPoints
            if (pts == null || pts.size < 2) continue
            val a = pts.first()
            val b = pts.last()
            return Decoded(kind, result.text, img, a.x, a.y, b.x, b.y)
        }
        return null
    }

    private fun read(bitmap: Bitmap): Result? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
            put(DecodeHintType.TRY_HARDER, true)
            put(
                DecodeHintType.POSSIBLE_FORMATS,
                listOf(BarcodeFormat.CODE_128, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8,
                    BarcodeFormat.UPC_A, BarcodeFormat.UPC_E)
            )
        }
        for (binary in listOf(BinaryBitmap(HybridBinarizer(source)), BinaryBitmap(GlobalHistogramBinarizer(source)))) {
            val reader = MultiFormatReader()
            val r = runCatching { reader.decode(binary, hints) }.getOrNull()
            if (r != null) return r
        }
        return null
    }

    private fun kindOf(format: BarcodeFormat): BarcodeKind? = when (format) {
        BarcodeFormat.CODE_128 -> BarcodeKind.CODE128
        BarcodeFormat.EAN_13 -> BarcodeKind.EAN13
        BarcodeFormat.EAN_8 -> BarcodeKind.EAN8
        BarcodeFormat.UPC_A -> BarcodeKind.UPCA
        BarcodeFormat.UPC_E -> BarcodeKind.UPCE
        else -> null
    }

    private fun rotate(src: Bitmap, angle: Int): Bitmap =
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(angle.toFloat()) }, true)

    // ------------------------------------------------------------------ verificar

    @JvmStatic
    fun verify(context: Context, d: Decoded): Report {
        val lines = ArrayList<Line>()
        lines.add(Line(Level.INFO, "CONTENIDO: ${d.text} (${d.kind.label})"))

        // 1. Línea de lectura, extendida para alcanzar el margen blanco y la orilla.
        val dx = d.x1 - d.x0
        val dy = d.y1 - d.y0
        val len = hypot(dx, dy)
        val ux = dx / len
        val uy = dy / len
        val ext = len * 0.35f
        val sx = d.x0 - ux * ext
        val sy = d.y0 - uy * ext
        val n = (len + 2 * ext).roundToInt()
        val half = max(2, (len * 0.025f).roundToInt())
        val profile = DoubleArray(n)
        for (i in 0 until n) {
            var sum = 0.0
            var count = 0
            for (o in -half..half) {
                val x = (sx + ux * i - uy * o).roundToInt()
                val y = (sy + uy * i + ux * o).roundToInt()
                if (x in 0 until d.bitmap.width && y in 0 until d.bitmap.height) {
                    val c = d.bitmap.getPixel(x, y)
                    sum += 0.299 * ((c shr 16) and 255) + 0.587 * ((c shr 8) and 255) + 0.114 * (c and 255)
                    count++
                }
            }
            profile[i] = if (count > 0) sum / count else 0.0
        }
        val i0 = ext.roundToInt()
        val i1 = (ext + len).roundToInt().coerceAtMost(n - 1)
        val inside = profile.copyOfRange(i0, i1 + 1).sorted()
        val dark = inside[(inside.size * 0.03).toInt()]
        val light = inside[(inside.size * 0.97).toInt().coerceAtMost(inside.size - 1)]
        val threshold = (dark + light) / 2
        val isDark = BooleanArray(n) { profile[it] < threshold }

        // 2. Zona de barras: desde i0/i1 hacia afuera hasta un blanco largo (margen).
        val gap = max(4, (len * 0.05f).roundToInt())
        fun whiteRun(from: Int, step: Int): Int {
            var k = from
            var run = 0
            while (k in 0 until n && !isDark[k]) { run++; k += step }
            return run
        }
        var start = i0
        while (start > 0) {
            if (!isDark[start - 1] && whiteRun(start - 1, -1) >= gap) break
            start--
        }
        while (start < i1 && !isDark[start]) start++
        var end = i1
        while (end < n - 1) {
            if (!isDark[end + 1] && whiteRun(end + 1, 1) >= gap) break
            end++
        }
        while (end > start && !isDark[end]) end--
        val runs = ArrayList<Int>()
        var cur = true
        var count = 0
        for (k in start..end) {
            if (isDark[k] == cur) count++ else { runs.add(count); cur = isDark[k]; count = 1 }
        }
        runs.add(count)
        val barsPx = (end - start + 1).toDouble()

        // 3. Patrón esperado y medido.
        val expected: List<Int>
        var issues = 0
        var bad = 0
        var measured: List<Int>? = null
        when (d.kind) {
            BarcodeKind.CODE128 -> {
                val measuredSymbols = decodeSymbols(runs)
                measured = measuredSymbols
                val printed = runCatching { Code128Codec.encode(d.text).symbols }.getOrNull()
                val t12 = runCatching { Code128Codec.encodeT12Digits(d.text).symbols }.getOrNull()
                val symbols = measuredSymbols ?: printed ?: emptyList()
                if (measuredSymbols != null) {
                    lines.add(Line(Level.INFO, "PATRÓN: " + describeCode128(measuredSymbols)))
                    when (measuredSymbols) {
                        printed -> lines.add(Line(Level.OK, "IGUAL AL QUE IMPRIME CORNUCOPIA CON EL BOTÓN IMPRIMIR."))
                        t12 -> lines.add(Line(Level.INFO, "FORMATO T1.2 (COMO LAS ETIQUETAS ORIGINALES): MÁS BARRAS FINAS, MÁS DELICADO AL IMPRIMIR."))
                        else -> { lines.add(Line(Level.WARN, "PATRÓN DISTINTO AL DE CORNUCOPIA: HECHO CON OTRA APP O SISTEMA.")); issues++ }
                    }
                }
                expected = symbols.flatMap { s -> Code128Codec.PATTERNS[s].map { it - '0' } }
            }
            else -> {
                val bits = runCatching { eanBits(d.kind, d.text) }.getOrNull() ?: ""
                expected = bitRuns(bits)
            }
        }
        val modules = expected.sum().takeIf { it > 0 } ?: 1
        val modulePx = barsPx / modules

        // 4. Calidad de barras y espacios.
        if (expected.isEmpty() || runs.size != expected.size) {
            lines.add(Line(Level.BAD,
                "BARRAS PEGADAS O PARTIDAS: SE MIDIERON ${runs.size} ELEMENTOS Y DEBERÍAN SER ${expected.size}."))
            bad++
        } else {
            val m = runs.map { it * modules / barsPx }
            val barRatios = expected.indices.filter { it % 2 == 0 }.map { m[it] / expected[it] }
            val spaceRatios = expected.indices.filter { it % 2 == 1 }.map { m[it] / expected[it] }
            val thinBars = expected.indices.filter { it % 2 == 0 && expected[it] == 1 }.map { m[it] }
            val thinSpaces = expected.indices.filter { it % 2 == 1 && expected[it] == 1 }.map { m[it] }
            val barAvg = barRatios.average()
            val spaceAvg = spaceRatios.average()
            val pct = { v: Double -> "${(v * 100).roundToInt()} %" }
            val barLevel = when {
                barAvg < 0.62 || barAvg > 1.35 -> Level.BAD
                barAvg < 0.70 || barAvg > 1.22 -> Level.WARN
                else -> Level.OK
            }
            lines.add(Line(barLevel, "GROSOR DE BARRAS: ${pct(barAvg)} DEL IDEAL · ESPACIOS: ${pct(spaceAvg)}" +
                when { barAvg < 0.70 -> " (BARRAS DELGADAS)"; barAvg > 1.22 -> " (BARRAS GRUESAS)"; else -> "" }))
            if (barLevel == Level.WARN) issues++
            if (barLevel == Level.BAD) bad++
            thinSpaces.minOrNull()?.let { s ->
                val lvl = when { s < 0.35 -> Level.BAD; s < 0.55 -> Level.WARN; else -> Level.OK }
                lines.add(Line(lvl, "ESPACIO FINO MÁS CERRADO: ${pct(s)} DE SU ANCHO" +
                    if (lvl != Level.OK) " (CASI CERRADO)" else ""))
                if (lvl == Level.WARN) issues++
                if (lvl == Level.BAD) bad++
            }
            thinBars.minOrNull()?.let { b ->
                val lvl = when { b < 0.35 -> Level.BAD; b < 0.5 -> Level.WARN; else -> Level.OK }
                lines.add(Line(lvl, "BARRA FINA MÁS DELGADA: ${pct(b)} DE SU ANCHO" +
                    if (lvl != Level.OK) " (CASI PERDIDA)" else ""))
                if (lvl == Level.WARN) issues++
                if (lvl == Level.BAD) bad++
            }
        }

        // 5. Margen blanco y tamaño (si se ven las orillas de la etiqueta sobre fondo oscuro).
        val leftQuiet = whiteRun(start - 1, -1)
        val rightQuiet = whiteRun(end + 1, 1)
        val leftEdge = start - 1 - leftQuiet >= 0
        val rightEdge = end + 1 + rightQuiet < n
        val needLeft = if (d.kind == BarcodeKind.CODE128) 10 else 11
        val needRight = if (d.kind == BarcodeKind.CODE128) 10 else 7
        fun quiet(px: Int, edge: Boolean, need: Int, side: String) {
            val mods = px / modulePx
            val txt = if (edge) "${LabelParams.trim(Math.round(mods * 10) / 10.0)} MÓDULOS" else "AL MENOS ${mods.roundToInt()} MÓDULOS"
            val lvl = when { !edge -> Level.OK; mods < 2 -> Level.BAD; mods < need / 2.0 -> Level.WARN; else -> Level.OK }
            lines.add(Line(lvl, "MARGEN BLANCO $side: $txt" + if (lvl != Level.OK) " (POCO MARGEN; EL ESTÁNDAR PIDE $need)" else ""))
            if (lvl == Level.WARN) issues++
            if (lvl == Level.BAD) bad++
        }
        quiet(leftQuiet, leftEdge, needLeft, "IZQUIERDO")
        quiet(rightQuiet, rightEdge, needRight, "DERECHO")

        if (leftEdge && rightEdge) {
            val labelPx = (rightQuiet + leftQuiet + barsPx)
            val labelMm = PrintSettings.effectiveLabelMm(context)
            val barsMm = barsPx / labelPx * labelMm
            val moduleMm = barsMm / modules
            lines.add(Line(Level.INFO,
                "TAMAÑO (SI LA ETIQUETA MIDE $labelMm MM): CÓDIGO DE ${LabelParams.trim(Math.round(barsMm * 10) / 10.0)} MM, " +
                    "MÓDULO DE ${LabelParams.trim(Math.round(moduleMm * 100) / 100.0)} MM"))
            val sym = if (d.kind == BarcodeKind.CODE128) Symbology.CODE128 else Symbology.EAN
            val recipe = Recipes.get(context, PrintSettings.printer(context), labelMm, sym)
            val target = if (sym == Symbology.EAN) recipe.lengthMm * modules / 95.0 else recipe.lengthMm
            if (abs(barsMm - target) > 2.0) {
                lines.add(Line(Level.WARN, "LARGO DISTINTO A TU RECETA (L${LabelParams.trim(Math.round(target * 10) / 10.0)})."))
                issues++
            } else {
                lines.add(Line(Level.OK, "LARGO IGUAL A TU RECETA (L${LabelParams.trim(Math.round(target * 10) / 10.0)})."))
            }
        } else {
            lines.add(Line(Level.INFO, "TAMAÑO: NO SE VEN LAS ORILLAS DE LA ETIQUETA. PARA MEDIRLO, TOMA LA FOTO SOBRE UN FONDO OSCURO."))
        }
        lines.add(Line(Level.INFO, "LAS MEDIDAS SALEN DE LA FOTO: SON APROXIMADAS. USA UNA FOTO CERCANA, DERECHA Y BIEN ENFOCADA."))

        val (level, verdict) = when {
            bad > 0 -> Level.BAD to "PROBABLEMENTE NO LO LEA UN LECTOR EXIGENTE."
            issues > 0 -> Level.WARN to "SE LEE, PERO PUEDE COSTAR CON ALGUNOS LECTORES."
            else -> Level.OK to "DEBERÍA LEERSE BIEN."
        }
        return Report(level, verdict, lines, preview(d, sx + ux * start, sy + uy * start, sx + ux * end, sy + uy * end), measured)
    }

    /** Recorte de la foto alrededor del código con la línea medida en naranja. */
    private fun preview(d: Decoded, ax: Float, ay: Float, bx: Float, by: Float): Bitmap {
        val pad = hypot(bx - ax, by - ay) * 0.3f
        val left = (min(ax, bx) - pad).toInt().coerceIn(0, d.bitmap.width - 1)
        val top = (min(ay, by) - pad).toInt().coerceIn(0, d.bitmap.height - 1)
        val right = (max(ax, bx) + pad).toInt().coerceIn(left + 1, d.bitmap.width)
        val bottom = (max(ay, by) + pad).toInt().coerceIn(top + 1, d.bitmap.height)
        val crop = Bitmap.createBitmap(d.bitmap, left, top, right - left, bottom - top).copy(Bitmap.Config.ARGB_8888, true)
        val paint = Paint().apply {
            color = 0xFFE8711F.toInt()
            strokeWidth = max(3f, crop.width / 150f)
            isAntiAlias = true
        }
        Canvas(crop).drawLine(ax - left, ay - top, bx - left, by - top, paint)
        val scale = min(1.0, 1200.0 / crop.width)
        return if (scale < 1.0) Bitmap.createScaledBitmap(crop, (crop.width * scale).toInt(), (crop.height * scale).toInt(), true) else crop
    }

    // ------------------------------------------------------------------ ayudantes

    /** Símbolos CODE 128 leídos de los anchos medidos, o null si no cuadran. */
    private fun decodeSymbols(runs: List<Int>): List<Int>? {
        if (runs.size < 13 || (runs.size - 7) % 6 != 0) return null
        val symbols = ArrayList<Int>()
        var i = 0
        while (i < runs.size) {
            val size = if (i + 7 == runs.size) 7 else 6
            val modules = if (size == 7) 13 else 11
            val chunk = runs.subList(i, i + size)
            val total = chunk.sum().toDouble()
            val widths = chunk.map { max(1, (it * modules / total).roundToInt()) }.toMutableList()
            // Ajusta redondeos para que sumen los módulos correctos.
            var diff = modules - widths.sum()
            while (diff != 0) {
                val errs = chunk.indices.map { (chunk[it] * modules / total) - widths[it] }
                val k = if (diff > 0) errs.indices.maxByOrNull { errs[it] }!! else errs.indices.minByOrNull { errs[it] }!!
                widths[k] += if (diff > 0) 1 else -1
                diff = modules - widths.sum()
                if (widths[k] < 1) return null
            }
            val pattern = widths.joinToString("")
            val idx = Code128Codec.PATTERNS.indexOf(pattern)
            if (idx < 0) return null
            symbols.add(idx)
            i += size
        }
        return symbols
    }

    private fun describeCode128(symbols: List<Int>): String {
        val start = when (symbols.first()) { 103 -> "INICIO A"; 104 -> "INICIO B"; 105 -> "INICIO C"; else -> "INICIO ?" }
        val changes = symbols.drop(1).dropLast(2).mapIndexedNotNull { i, s ->
            when (s) { 99 -> "CAMBIO A C (SÍMBOLO ${i + 2})"; 100 -> "CAMBIO A B (SÍMBOLO ${i + 2})"; 101 -> "CAMBIO A A (SÍMBOLO ${i + 2})"; else -> null }
        }
        val modules = symbols.size * 11 + 2
        return (listOf(start) + changes).joinToString(" · ") + " · ${symbols.size} SÍMBOLOS · $modules MÓDULOS"
    }

    private fun eanBits(kind: BarcodeKind, text: String): String = when (kind) {
        BarcodeKind.EAN13 -> Ean13Codec.encode(text)
        else -> {
            val format = when (kind) {
                BarcodeKind.EAN8 -> BarcodeFormat.EAN_8
                BarcodeKind.UPCA -> BarcodeFormat.UPC_A
                else -> BarcodeFormat.UPC_E
            }
            val hints = EnumMap<com.google.zxing.EncodeHintType, Any>(com.google.zxing.EncodeHintType::class.java)
                .apply { put(com.google.zxing.EncodeHintType.MARGIN, 0) }
            val matrix = com.google.zxing.MultiFormatWriter().encode(text, format, 1, 1, hints)
            (0 until matrix.width).joinToString("") { if (matrix.get(it, 0)) "1" else "0" }
        }
    }

    private fun bitRuns(bits: String): List<Int> {
        val s = bits.indexOf('1')
        val e = bits.lastIndexOf('1')
        if (s < 0) return emptyList()
        val out = ArrayList<Int>()
        var cur = '1'
        var c = 0
        for (k in s..e) {
            if (bits[k] == cur) c++ else { out.add(c); cur = bits[k]; c = 1 }
        }
        out.add(c)
        return out
    }
}
