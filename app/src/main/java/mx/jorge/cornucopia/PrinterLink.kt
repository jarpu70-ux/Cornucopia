package mx.jorge.cornucopia

import android.content.Context
import com.muse.niimbot.DeviceInfo
import com.muse.niimbot.NiimbotPrinter
import com.muse.niimbot.NiimbotPrinterConnector
import com.muse.niimbot.NiimbotTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Conexión compartida con la impresora.
 *
 * Después de imprimir, la conexión se queda abierta [keepAliveMs] (3 min) para que la
 * siguiente impresión salga al instante. Mientras tanto la app NIIMBOT no podrá
 * conectarse; [release] la suelta de inmediato.
 *
 * Antes de reutilizar una conexión abierta se comprueba con una lectura corta de batería;
 * si falla (impresora apagada, fuera de alcance) se reconecta desde cero. Nunca se
 * reintenta una impresión a medias, para no duplicar etiquetas.
 *
 * Todo el acceso pasa por un candado: dos impresiones nunca se mezclan.
 */
object PrinterLink {
    /** Fábrica del transporte Bluetooth. Las pruebas la cambian por una impresora simulada. */
    @JvmStatic
    var transportFactory: suspend (Context, CoroutineScope) -> NiimbotTransport =
        { context, scope -> NiimbotPrinterConnector(context.applicationContext).connect(scope) }

    @JvmStatic
    var keepAliveMs: Long = 3 * 60_000L

    private val mutex = Mutex()
    /**
     * Un solo hilo: BleTransport entrega cada notificación con scope.launch, y en un
     * despachador de varios hilos los fragmentos podrían llegar desordenados.
     */
    private val linkScope = CoroutineScope(
        SupervisorJob() + java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "cornucopia-printer").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    )
    private var transport: NiimbotTransport? = null
    private var printer: NiimbotPrinter? = null
    private var info: DeviceInfo? = null
    private var idleJob: Job? = null
    @Volatile private var logSink: (String) -> Unit = {}

    /** Veces que se abrió una conexión nueva (para pruebas y diagnóstico). */
    @JvmStatic
    @Volatile
    var connectCount = 0
        private set

    @JvmStatic
    val isOpen: Boolean get() = printer != null && transport?.isConnected == true

    /**
     * Ejecuta [block] con la impresora conectada. [reconnected] indica si hubo que abrir
     * una conexión nueva.
     */
    suspend fun <T> use(
        context: Context,
        log: (String) -> Unit = {},
        block: suspend (printer: NiimbotPrinter, info: DeviceInfo, reconnected: Boolean) -> T,
    ): T = mutex.withLock {
        idleJob?.cancel()
        logSink = log
        try {
            var reconnected = false
            val current = printer
            val healthy = current != null && transport?.isConnected == true && runCatching {
                withTimeout(2_500) { current.readDeviceInfo() }
            }.onSuccess { info = it }.isSuccess
            if (!healthy) {
                closeLocked()
                val t = transportFactory(context, linkScope)
                val p = NiimbotPrinter(t, linkScope) { line -> logSink(line) }
                transport = t
                printer = p
                connectCount++
                try {
                    info = p.connect()
                } catch (e: Exception) {
                    closeLocked()
                    throw e
                }
                reconnected = true
            }
            try {
                block(printer!!, info!!, reconnected)
            } catch (e: Exception) {
                // Estado desconocido después de un error: mejor empezar de cero la próxima vez.
                closeLocked()
                throw e
            }
        } finally {
            logSink = {}
            scheduleIdle()
        }
    }

    /** Cierra ya y espera a que quede cerrada (pruebas). */
    suspend fun closeNow() = mutex.withLock { closeLocked() }

    /** Suelta la conexión ahora (por ejemplo, para usar la app NIIMBOT). */
    @JvmStatic
    fun release() {
        linkScope.launch { mutex.withLock { closeLocked() } }
    }

    private fun scheduleIdle() {
        if (printer == null) return
        idleJob = linkScope.launch {
            delay(keepAliveMs)
            mutex.withLock { closeLocked() }
        }
    }

    private fun closeLocked() {
        idleJob?.cancel()
        idleJob = null
        runCatching { printer?.disconnect() }
        runCatching { transport?.close() }
        printer = null
        transport = null
        info = null
    }
}
