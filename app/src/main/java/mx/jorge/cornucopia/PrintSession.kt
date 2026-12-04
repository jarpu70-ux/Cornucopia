package mx.jorge.cornucopia

import android.content.Context
import com.muse.niimbot.NiimbotException
import kotlinx.coroutines.CoroutineScope

/**
 * Conecta con la impresora (D110_M o D11_H) e imprime las etiquetas una por una.
 * Detecta el modelo al conectar, lo guarda en [PrintSettings] y vuelve a dibujar cada
 * etiqueta con la resolución de esa impresora.
 */
class PrintSession(private val context: Context, private val scope: CoroutineScope) {

    interface Listener {
        fun onStatus(message: String)
        fun onPrinted(params: LabelParams)
        fun onLog(line: String) {}
    }

    suspend fun printAll(jobs: List<LabelParams>, listener: Listener) {
        listener.onStatus("Conectando con la impresora NIIMBOT…")
        PrinterLink.use(context, { line ->
            if (!line.startsWith("TX  ") && !line.startsWith("RX  ")) listener.onLog(line)
        }) { active, info, reconnected ->
            val profile = PrinterProfile.fromModelId(info.modelId)
                ?: throw NiimbotException(
                    "La impresora conectada es ${info.modelName}; se requiere una NIIMBOT D110_M o D11_H."
                )
            PrintSettings.setPrinter(context, profile)
            val detected = PrinterStatusStore.refresh(context, active, profile, info.battery)
            val labelMm = PrintSettings.effectiveLabelMm(context)
            listener.onStatus(
                (if (reconnected) "Conectada: " else "Conexión abierta: ") +
                    "${profile.displayName} · etiqueta $labelMm mm" +
                    (if (detected != null) " (detectada)" else "") +
                    " · batería ${info.battery}"
            )

            jobs.forEachIndexed { index, original ->
                val job = when {
                    original.autoRecipe -> Recipes.applyTo(context, original, profile, labelMm)
                    original.autoLabel -> original.copy(printer = profile, labelMm = labelMm.toDouble())
                    else -> original.copy(printer = profile)
                }
                listener.onStatus("Imprimiendo ${index + 1} de ${jobs.size}: ${job.summary()}")
                val bitmap = LabelRenderer.renderForPrinter(job)
                try {
                    active.printBitmap(bitmap, density = job.density, labelType = 1, copies = 1)
                } finally {
                    bitmap.recycle()
                }
                listener.onPrinted(job)
            }
            // Etiquetas restantes después de imprimir.
            PrinterStatusStore.refresh(context, active, profile, info.battery)
        }
    }

    /** Lee batería y rollo (botón ACTUALIZAR). Reutiliza la conexión si está abierta. */
    suspend fun readStatus(listener: Listener) {
        listener.onStatus("Conectando con la impresora NIIMBOT…")
        PrinterLink.use(context, { line ->
            if (!line.startsWith("TX  ") && !line.startsWith("RX  ")) listener.onLog(line)
        }) { active, info, _ ->
            val profile = PrinterProfile.fromModelId(info.modelId)
                ?: throw NiimbotException(
                    "La impresora conectada es ${info.modelName}; se requiere una NIIMBOT D110_M o D11_H."
                )
            PrintSettings.setPrinter(context, profile)
            PrinterStatusStore.refresh(context, active, profile, info.battery)
        }
    }

    companion object {
        /** Mensaje técnico completo (con causas) para diagnosticar. */
        fun technicalDetail(error: Throwable): String {
            val parts = ArrayList<String>()
            var e: Throwable? = error
            while (e != null && parts.size < 5) {
                parts.add("${e.javaClass.simpleName}: ${e.message}")
                e = e.cause
            }
            return parts.joinToString("\n  causa: ")
        }

        fun friendlyMessage(error: Throwable): String {
            val message = error.message.orEmpty()
            return when {
                message.contains("No NIIMBOT printer", ignoreCase = true) ->
                    "No se encontró la impresora. Enciéndela, activa Bluetooth y Ubicación, y desconéctala de la app NIIMBOT antes de reintentar."
                message.contains("BLE scan", ignoreCase = true) ->
                    "No se pudo buscar la impresora por Bluetooth. Activa Bluetooth y Ubicación, y revisa el permiso de Dispositivos cercanos."
                message.contains("BLE connect", ignoreCase = true) ->
                    "Se encontró la impresora, pero no aceptó la conexión. Desconéctala de la app NIIMBOT y vuelve a intentar."
                message.contains("Bluetooth is turned off", ignoreCase = true) ->
                    "Bluetooth está apagado. Actívalo y vuelve a intentar."
                message.contains("Bluetooth is not available", ignoreCase = true) ->
                    "Este teléfono no tiene Bluetooth disponible."
                message.contains("could be reached", ignoreCase = true) ->
                    "No se pudo conectar con la impresora. Revisa que esté encendida, cerca y desconectada de la app NIIMBOT."
                message.contains("printer returned error", ignoreCase = true) ->
                    "La impresora reportó un error. Revisa que la tapa esté cerrada, que el rollo esté bien puesto y que no se haya terminado."
                message.contains("density must be", ignoreCase = true) ->
                    "Densidad no válida para la impresora."
                message.contains("Print incomplete", ignoreCase = true) ->
                    "La impresora no confirmó la etiqueta. Revisa el rollo y la tapa, y vuelve a intentar."
                message.contains("timeout", ignoreCase = true) ->
                    "La impresora dejó de responder. Revisa que siga encendida, cerca y con la tapa cerrada."
                message.isNotBlank() -> message
                else -> "No se pudo completar la impresión."
            }
        }
    }
}
