package mx.jorge.cornucopia

import android.content.Context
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

    fun print(spec: DirectLabels.Spec, densities: IntArray, callback: Callback) {
        if (isBusy) return
        val labels = densities.mapIndexed { index, density -> params(spec, index + 1, density) }
        job = scope.launch {
            var printed = 0
            try {
                PrintSession(appContext, scope).printAll(labels, object : PrintSession.Listener {
                    override fun onStatus(message: String) = callback.onStatus(message.uppercase())
                    override fun onPrinted(params: LabelParams) {
                        printed++
                    }
                })
                callback.onDone(printed, labels.size)
            } catch (e: Exception) {
                callback.onError(PrintSession.friendlyMessage(e), printed, labels.size)
            }
        }
    }

    fun release() {
        scope.cancel()
    }

    private fun params(spec: DirectLabels.Spec, id: Int, density: Int) = LabelParams(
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
        offsetMm = PrintSettings.offsetMm(appContext),
    )
}
