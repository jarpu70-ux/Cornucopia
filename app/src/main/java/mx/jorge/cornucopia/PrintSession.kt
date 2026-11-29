package mx.jorge.cornucopia

import android.content.Context
import com.muse.niimbot.NiimbotException
import com.muse.niimbot.NiimbotPrinter
import com.muse.niimbot.NiimbotPrinterConnector
import kotlinx.coroutines.CoroutineScope

/** Conecta con la D110_M e imprime una serie de etiquetas de prueba, una por una. */
class PrintSession(private val context: Context, private val scope: CoroutineScope) {

    interface Listener {
        fun onStatus(message: String)
        fun onPrinted(params: LabelParams)
        fun onLog(line: String) {}
    }

    suspend fun printAll(jobs: List<LabelParams>, listener: Listener) {
        var printer: NiimbotPrinter? = null
        try {
            listener.onStatus("Conectando con NIIMBOT D110_M…")
            val transport = NiimbotPrinterConnector(context.applicationContext).connect(scope)
            listener.onLog("Transporte: ${transport.name}")
            val active = NiimbotPrinter(transport, scope) { line ->
                if (!line.startsWith("TX  ") && !line.startsWith("RX  ")) listener.onLog(line)
            }
            printer = active
            val info = active.connect()
            if (!info.isD110M) {
                throw NiimbotException("La impresora conectada es ${info.modelName}; se requiere una NIIMBOT D110_M.")
            }
            listener.onStatus("Conectada · batería ${info.battery} · firmware ${info.softVersion}")

            jobs.forEachIndexed { index, job ->
                listener.onStatus("Imprimiendo ${index + 1} de ${jobs.size}: ${job.summary()}")
                val bitmap = LabelRenderer.renderForPrinter(job)
                try {
                    active.printBitmap(bitmap, density = job.density, labelType = 1, copies = 1)
                } finally {
                    bitmap.recycle()
                }
                listener.onPrinted(job)
            }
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
                message.contains("No NIIMBOT D110_M", ignoreCase = true) ->
                    "No se encontró la D110_M. Enciéndela, activa Bluetooth y Ubicación, y desconéctala de la app NIIMBOT antes de reintentar."
                message.contains("BLE scan", ignoreCase = true) ->
                    "No se pudo buscar la D110_M por Bluetooth. Activa Bluetooth y Ubicación, y revisa el permiso de Dispositivos cercanos."
                message.contains("BLE connect", ignoreCase = true) ->
                    "Se encontró la D110_M, pero no aceptó la conexión. Desconéctala de la app NIIMBOT y vuelve a intentar."
                message.contains("Bluetooth is turned off", ignoreCase = true) ->
                    "Bluetooth está apagado. Actívalo y vuelve a intentar."
                message.contains("Bluetooth is not available", ignoreCase = true) ->
                    "Este teléfono no tiene Bluetooth disponible."
                message.contains("could be reached", ignoreCase = true) ->
                    "No se pudo conectar con la D110_M. Revisa que esté encendida, cerca y desconectada de la app NIIMBOT."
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
