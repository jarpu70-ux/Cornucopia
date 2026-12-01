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

    companion object {
        const val CODE128_D1_REDUCTION_MM = -0.05
        /** Stop del CODE 128 = 2331112: 4 barras y 3 espacios. */
        const val CODE128_STOP_ELEMENTS = 7
        /** Guarda final de EAN-13 / EAN-8 / UPC = 101: barra, espacio y barra de 1 módulo. */
        const val EAN_END_GUARD_ELEMENTS = 3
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

    /**
     * Receta validada en Calibración con 2503524009690011701 (todas leyeron):
     * CODE 128 con D1 → barras engrosadas 0.05 mm (R-0.05); con D2 → sin cambio (R0).
     * EAN/UPC no cambian.
     */
    private fun reductionFor(spec: DirectLabels.Spec, density: Int): Double =
        if (spec.code128 && density == 1) CODE128_D1_REDUCTION_MM else 0.0

    fun release() {
        scope.cancel()
    }

    private fun params(spec: DirectLabels.Spec, id: Int, density: Int) = LabelParams(
        id = id,
        payload = spec.text,
        density = density,
        barsLengthMm = spec.lengthMm,
        barsHeightMm = spec.heightMm,
        reductionMm = reductionFor(spec, density),
        dither = true,
        showNumber = true,
        numberHeightMm = 1.0,
        showParams = false,
        widths = spec.widths,
        text = spec.text,
        offsetMm = PrintSettings.offsetMm(appContext),
        crispTailElements = if (spec.code128) CODE128_STOP_ELEMENTS else EAN_END_GUARD_ELEMENTS,
    )
}
