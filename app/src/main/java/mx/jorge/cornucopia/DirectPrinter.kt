package mx.jorge.cornucopia

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Impresión directa en la D110_M para las pantallas de MainActivity (Java).
 *
 * Usa exactamente el camino validado con el lector en Cornucopia 0.1.2:
 * LabelRenderer a 8 puntos/mm, bordes aserrados, sin reducción, número de 1 mm,
 * y PrintSession para hablar con la impresora. Solo se ofrecen las densidades 1 y 2.
 */
class DirectPrinter(context: Context) {

    companion object {
        /** Stop del CODE 128 = 2331112: 4 barras y 3 espacios. */
        const val CODE128_STOP_ELEMENTS = 7
        /** Carpeta de la galería donde se guarda la imagen exacta de cada impresión. */
        const val LOG_FOLDER = "Pictures/Cornucopia/Registro"
        private const val LOG_SCALE = 4
    }

    interface Callback {
        fun onStatus(message: String)
        fun onDone(printed: Int, total: Int)
        fun onError(message: String, printed: Int, total: Int)
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    val isBusy: Boolean get() = job?.isActive == true

    /** Lanza el error de LabelRenderer aquí mismo (en el hilo de la llamada) si la etiqueta no cabe. */
    fun check(spec: DirectLabels.Spec) {
        LabelRenderer.renderLandscape(params(spec, 1, 1)).recycle()
    }

    /**
     * Imagen de cómo saldrá la etiqueta con la impresora, el rollo y la receta actuales
     * (antes de conectar). Lleva un marco gris en la orilla de la etiqueta.
     */
    fun preview(spec: DirectLabels.Spec, density: Int): Bitmap {
        val p = params(spec, 1, density)
        val label = LabelRenderer.renderLandscape(p)
        val pad = 3
        val out = Bitmap.createBitmap(label.width + pad * 2, label.height + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(Neu.LABEL_EDGE)
        canvas.drawBitmap(label, pad.toFloat(), pad.toFloat(), null)
        label.recycle()
        return out
    }

    /** Texto de la receta que se usará: "D11_H · 50 MM · L47 R0 C0". */
    fun previewText(spec: DirectLabels.Spec): String {
        val p = params(spec, 1, 1)
        return "${p.printer.name} · ETIQUETA ${LabelParams.trim(p.labelMm)} MM · " +
            "L${LabelParams.trim(p.barsLengthMm)} R${LabelParams.trim(p.reductionMm)} C${LabelParams.trim(p.offsetMm)}"
    }

    @JvmOverloads
    fun print(spec: DirectLabels.Spec, densities: IntArray, callback: Callback, request: PrintLog.Request? = null) {
        if (isBusy) return
        val labels = densities.mapIndexed { index, density -> params(spec, index + 1, density) }
        job = scope.launch {
            var printed = 0
            try {
                PrintSession(appContext, scope).printAll(labels, object : PrintSession.Listener {
                    override fun onStatus(message: String) = callback.onStatus(message.uppercase())
                    override fun onPrinted(params: LabelParams) {
                        // La imagen ×4 para la galería es pesada: fuera del hilo de la pantalla.
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) { saveLog(params) }
                        PrintLog.recordPrinted(appContext, request, params)
                        printed++
                    }
                })
                if (request != null) PrintLog.setLastRequest(appContext, request)
                CornucopiaWidget.updateAll(appContext)
                // 1.29: el mosaico del reloj muestra la última etiqueta.
                WatchLink.lastChanged(appContext)
                callback.onDone(printed, labels.size)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = PrintSession.friendlyMessage(e)
                PrintLog.recordFailed(appContext, request, message)
                CornucopiaWidget.updateAll(appContext)
                callback.onError(message, printed, labels.size)
            }
        }
    }

    /**
     * Registro: guarda en la galería la imagen exacta que se manda a la impresora
     * (ampliada ×4 sin suavizar, para ver cada punto) con densidad, corrimiento y fecha
     * en el nombre. Si falla, no detiene la impresión.
     */
    private fun saveLog(params: LabelParams) {
        try {
            val landscape = LabelRenderer.renderLandscape(params)
            val big = Bitmap.createScaledBitmap(
                landscape, landscape.width * LOG_SCALE, landscape.height * LOG_SCALE, false
            )
            landscape.recycle()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val code = params.text.orEmpty().filter { it.isLetterOrDigit() }.take(24)
            val name = String.format(
                Locale.US, "IMP_%s_%s_%s_ET%s_L%s_D%d_R%s_C%s_v1.9.png",
                stamp, code, params.printer.name, LabelParams.trim(params.labelMm),
                LabelParams.trim(params.barsLengthMm), params.density,
                LabelParams.trim(params.reductionMm), LabelParams.trim(params.offsetMm)
            )
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, LOG_FOLDER)
            }
            val resolver = appContext.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            big.recycle()
        } catch (_: Exception) {
            // El registro es solo de diagnóstico.
        }
    }

    /** Conecta solo para leer batería y rollo. [done] recibe null si salió bien, o el error. */
    fun refreshStatus(done: StatusCallback) {
        if (isBusy) return
        job = scope.launch {
            try {
                PrintSession(appContext, scope).readStatus(object : PrintSession.Listener {
                    override fun onStatus(message: String) {}
                    override fun onPrinted(params: LabelParams) {}
                })
                CornucopiaWidget.updateAll(appContext)
                done.onFinished(null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                done.onFinished(PrintSession.friendlyMessage(e))
            }
        }
    }

    fun interface StatusCallback {
        fun onFinished(error: String?)
    }

    /**
     * La pantalla se cierra. Una impresión en curso NO se corta (dejaría la impresora a
     * media página): termina sola y después se libera todo.
     */
    fun release() {
        val running = job
        if (running != null && running.isActive) running.invokeOnCompletion { scope.cancel() }
        else scope.cancel()
    }

    /**
     * Etiqueta del botón IMPRIMIR. El largo, el engrosado y el corrimiento salen de la
     * receta (impresora × largo de etiqueta × código); al conectar se vuelven a calcular
     * con la impresora y el rollo detectados.
     */
    internal fun params(spec: DirectLabels.Spec, id: Int, density: Int): LabelParams {
        val base = LabelParams(
            id = id,
            payload = spec.text,
            density = density,
            barsLengthMm = spec.lengthMm,
            barsHeightMm = spec.heightMm,
            reductionMm = 0.0,
            dither = true,
            showNumber = true,
            numberHeightMm = 1.0,
            showParams = false,
            widths = spec.widths,
            text = spec.text,
            // EAN/UPC: igual que en la 1.3/1.4 (sin guarda nítida ni espacios protegidos).
            crispTailElements = if (spec.code128) CODE128_STOP_ELEMENTS else 0,
            protectSpaces = spec.code128,
            symbology = if (spec.code128) Symbology.CODE128 else Symbology.EAN,
            autoRecipe = true,
        )
        return Recipes.applyTo(
            appContext, base, PrintSettings.printer(appContext), PrintSettings.effectiveLabelMm(appContext)
        )
    }
}
