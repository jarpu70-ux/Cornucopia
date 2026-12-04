package mx.jorge.cornucopia

import android.content.Context
import com.muse.niimbot.NiimbotException
import com.muse.niimbot.NiimbotPrinter
import com.muse.niimbot.NiimbotPrinterConnector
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
        var printer: NiimbotPrinter? = null
        try {
            listener.onStatus("Conectando con la impresora NIIMBOT…")
            val transport = NiimbotPrinterConnector(context.applicationContext).connect(scope)
            listener.onLog("Transporte: ${transport.name}")
            val active = NiimbotPrinter(transport, scope) { line ->
                if (!line.startsWith("TX  ") && !line.startsWith("RX  ")) listener.onLog(line)
            }
            printer = active
            val info = active.connect()
            val profile = PrinterProfile.fromModelId(info.modelId)
                ?: throw NiimbotException(
                    "La impresora conectada es ${info.modelName}; se requiere una NIIMBOT D110_M o D11_H."
                )
            PrintSettings.setPrinter(context, profile)
            val detected = PrinterStatusStore.refresh(context, active, profile, info.battery)
            val labelMm = PrintSettings.effectiveLabelMm(context)
            listener.onStatus(
                "Conectada: ${profile.displayName} · etiqueta $labelMm mm" +
                    (if (detected != null) " (detectada)" else "") +
                    " · batería ${info.battery} · firmware ${info.softVersion}"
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
        } finally {
            printer?.disconnect()
        }
    }

    /** Solo conecta, lee batería y rollo, y desconecta (botón ACTUALIZAR). */
    suspend fun readStatus(listener: Listener) {
        var printer: NiimbotPrinter? = null
        try {
            listener.onStatus("Conectando con la impresora NIIMBOT…")
            val transport = NiimbotPrinterConnector(context.applicationContext).connect(scope)
            val active = NiimbotPrinter(transport, scope) { line ->
                if (!line.startsWith("TX  ") && !line.startsWith("RX  ")) listener.onLog(line)
            }
            printer = active
            val info = active.connect()
            val profile = PrinterProfile.fromModelId(info.modelId)
                ?: throw NiimbotException(
                    "La impresora conectada es ${info.modelName}; se requiere una NIIMBOT D110_M o D11_H."
                )
            PrintSettings.setPrinter(context, profile)
            PrinterStatusStore.refresh(context, active, profile, info.battery)
        } finally {
            printer?.disconnect()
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
                message.contains("Print incomplete", ignoreCase = true) ->
                    "La impresora no confirmó la etiqueta. Revisa el rollo y la tapa, y vuelve a intentar."
                message.contains("timeout", ignoreCase = true) ->
                    "La impresora dejó de responder ($message)."
                message.isNotBlank() -> message
                else -> "No se pudo completar la impresión."
            }
        }
    }
}
