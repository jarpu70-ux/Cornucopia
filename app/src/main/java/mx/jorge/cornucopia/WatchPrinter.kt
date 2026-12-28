package mx.jorge.cornucopia

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Impresiones que pide el reloj (1.29). El teléfono imprime con su impresora (D11_H o
 * D110_M) sin abrir ninguna pantalla y le va contando al reloj cómo va.
 *
 * En el reloj ya se confirmó cuántas etiquetas: aquí no se vuelve a preguntar. Se usa la
 * densidad sugerida de la receta, igual que el botón SUGERIDA de la app.
 */
object WatchPrinter {
    const val MAX_COPIES = 10
    private const val EXTRA_ORDER = "orden"

    /** Orden del reloj: un producto del Catálogo ([id]) o REPETIR la última. */
    class Order(
        @JvmField val nodeId: String,
        @JvmField val repeat: Boolean,
        @JvmField val id: String,
        @JvmField val copies: Int,
        @JvmField val pedido: String,
    ) {
        fun toJson(): String = JSONObject().put("nodo", nodeId).put("repetir", repeat).put("id", id)
            .put("copias", copies).put("pedido", pedido).toString()

        companion object {
            @JvmStatic
            fun fromMessage(nodeId: String, path: String, data: ByteArray?): Order? = runCatching {
                val o = JSONObject(String(data ?: ByteArray(0), Charsets.UTF_8).ifBlank { "{}" })
                Order(nodeId, path == WatchLink.PATH_REPEAT, o.optString("id", ""),
                    o.optInt("copias", 1).coerceIn(1, MAX_COPIES), o.optString("pedido", ""))
            }.getOrNull()

            @JvmStatic
            fun fromJson(text: String): Order? = runCatching {
                val o = JSONObject(text)
                Order(o.getString("nodo"), o.optBoolean("repetir"), o.optString("id"),
                    o.optInt("copias", 1).coerceIn(1, MAX_COPIES), o.optString("pedido"))
            }.getOrNull()
        }
    }

    class Resolved(
        @JvmField val name: String,
        @JvmField val spec: DirectLabels.Spec,
        @JvmField val densities: IntArray,
        @JvmField val request: PrintLog.Request,
    )

    /** Qué imprimir. Lanza un error con el mensaje para el reloj si no se puede. */
    @JvmStatic
    fun resolve(context: Context, order: Order): Resolved {
        if (order.repeat) {
            val last = PrintLog.lastRequest(context)
                ?: throw IllegalStateException("AÚN NO HAY IMPRESIONES PARA REPETIR.")
            val spec = DirectLabels.forBarcode(last.payload, last.displayCode, last.kind, last.t12,
                last.original, last.startB)
            val source = if (last.densities.isEmpty()) intArrayOf(1) else last.densities
            val densities = IntArray(order.copies) { source[it % source.size] }
            return Resolved(last.name, spec, densities, PrintLog.Request(last.name, last.payload,
                last.displayCode, last.kind, last.t12, densities, last.original, last.startB))
        }
        val item = CatalogStore(context).findScanned(order.id)
            ?: throw IllegalStateException("ESE PRODUCTO YA NO ESTÁ EN EL CATÁLOGO DEL TELÉFONO.")
        val kind = runCatching { BarcodeKind.valueOf(item.kind) }.getOrElse {
            throw IllegalStateException("TIPO DE CÓDIGO DESCONOCIDO: ${item.kind}.")
        }
        val spec = DirectLabels.forBarcode(item.payload, item.payload, kind, false, false, false)
        val density = Recipes.suggestedDensity(context, kind == BarcodeKind.CODE128)
        val densities = IntArray(order.copies) { density }
        return Resolved(item.name, spec, densities,
            PrintLog.Request(item.name, item.payload, item.payload, kind, false, densities))
    }

    @JvmStatic
    fun hasBluetoothPermission(context: Context): Boolean {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        return needed.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    /**
     * Llega del servicio del reloj (hilo de fondo). Intenta imprimir desde un servicio en
     * primer plano; si Android no lo deja (Cornucopia cerrada y con ahorro de batería),
     * imprime aquí mismo mientras el reloj sigue conectado.
     */
    @JvmStatic
    fun handle(context: Context, order: Order) {
        WatchLink.markWatchSeen(context)
        if (!hasBluetoothPermission(context)) {
            reply(context, order, "error",
                "CORNUCOPIA NO TIENE PERMISO DE BLUETOOTH EN EL TELÉFONO. ÁBRELA, IMPRIME UNA VEZ Y DA EL PERMISO.")
            return
        }
        try {
            resolve(context, order)
        } catch (e: Exception) {
            reply(context, order, "error", errorText(e))
            return
        }
        val started = runCatching {
            context.startForegroundService(Intent(context, WatchPrintService::class.java)
                .putExtra(EXTRA_ORDER, order.toJson()))
        }.isSuccess
        if (!started) runBlocking { execute(context, order) }
    }

    @JvmStatic
    fun orderFrom(intent: Intent?): Order? = intent?.getStringExtra(EXTRA_ORDER)?.let { Order.fromJson(it) }

    /** Imprime y avisa al reloj: "imprimiendo" (varias veces), luego "listo" o "error". */
    suspend fun execute(context: Context, order: Order) {
        val resolved = try {
            resolve(context, order)
        } catch (e: Exception) {
            reply(context, order, "error", errorText(e))
            return
        }
        reply(context, order, "imprimiendo", "CONECTANDO CON LA IMPRESORA…", 0, resolved.densities.size)
        val printer = DirectPrinter(context)
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                printer.print(resolved.spec, resolved.densities, object : DirectPrinter.Callback {
                    override fun onStatus(message: String) {
                        reply(context, order, "imprimiendo", shortStatus(message), 0, resolved.densities.size)
                    }

                    override fun onDone(printed: Int, total: Int) {
                        reply(context, order, "listo", resolved.name, printed, total)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(message: String, printed: Int, total: Int) {
                        reply(context, order, "error", message.uppercase(), printed, total)
                        if (cont.isActive) cont.resume(Unit)
                    }
                }, resolved.request)
            }
        } finally {
            printer.release()
        }
    }

    /** "IMPRIMIENDO 1 DE 2: CODE 128 …" -> "IMPRIMIENDO 1 DE 2" (la pantalla del reloj es chica). */
    @JvmStatic
    fun shortStatus(message: String): String {
        val upper = message.uppercase()
        return when {
            upper.startsWith("IMPRIMIENDO") -> upper.substringBefore(":").trim()
            upper.startsWith("CONECTADA") || upper.startsWith("CONEXIÓN ABIERTA") -> "IMPRESORA CONECTADA"
            else -> upper
        }
    }

    private fun errorText(e: Exception): String =
        (e.message?.takeIf { it.isNotBlank() } ?: "NO SE PUEDE IMPRIMIR ESE PRODUCTO.").uppercase()

    @JvmStatic
    fun reply(context: Context, order: Order, phase: String, message: String, printed: Int = 0, total: Int = 0) {
        val o = JSONObject().put("pedido", order.pedido).put("fase", phase).put("mensaje", message)
            .put("impresas", printed).put("total", total)
            .put("impresora", PrintSettings.printer(context).name)
            .put("quedan", PrinterStatusStore.remaining(context))
        WatchLink.send(context, order.nodeId, WatchLink.PATH_STATUS, o.toString().toByteArray(Charsets.UTF_8))
    }
}
