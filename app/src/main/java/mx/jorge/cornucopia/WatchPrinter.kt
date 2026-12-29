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
 * En el reloj ya se confirmó cuántas etiquetas y con qué densidad (1.30): aquí no se
 * vuelve a preguntar. Sin densidad (reloj 1.0) se usa la sugerida de la receta.
 *
 * 1.30: también productos de T1, T1.2, T1.3, T2 y T3 con los campos que se cambiaron en
 * el reloj. Esos campos se guardan en el producto del teléfono (los dos quedan iguales).
 */
object WatchPrinter {
    const val MAX_COPIES = 10
    private const val EXTRA_ORDER = "orden"
    val SECTIONS = listOf("T1", "T1.2", "T1.3", "T2", "T3")

    /** Orden del reloj: Catálogo ([id]), una sección T ([section] + [fields]) o REPETIR. */
    class Order @JvmOverloads constructor(
        @JvmField val nodeId: String,
        @JvmField val repeat: Boolean,
        @JvmField val id: String,
        @JvmField val copies: Int,
        @JvmField val pedido: String,
        /** "" = Catálogo; si no, "T1", "T1.2", "T1.3", "T2" o "T3". */
        @JvmField val section: String = "",
        /** Campos que mandó el reloj (pueden ser solo algunos). */
        @JvmField val fields: JSONObject? = null,
        /** Patrón de densidades elegido en el reloj: [1], [2] o [1, 2]. null = sugerida. */
        @JvmField val densities: IntArray? = null,
    ) {
        fun toJson(): String = JSONObject().put("nodo", nodeId).put("repetir", repeat).put("id", id)
            .put("copias", copies).put("pedido", pedido).put("seccion", section).put("campos", fields)
            .put("densidades", densities?.let { d -> org.json.JSONArray().apply { d.forEach { put(it) } } })
            .toString()

        companion object {
            private fun parse(nodeId: String, repeat: Boolean, o: JSONObject): Order {
                val arr = o.optJSONArray("densidades")
                val densities = if (arr == null || arr.length() == 0) null
                    else IntArray(minOf(arr.length(), 4)) { arr.optInt(it, 1).coerceIn(1, 2) }
                return Order(nodeId, repeat, o.optString("id", ""), o.optInt("copias", 1).coerceIn(1, MAX_COPIES),
                    o.optString("pedido", ""), o.optString("seccion", ""), o.optJSONObject("campos"), densities)
            }

            @JvmStatic
            fun fromMessage(nodeId: String, path: String, data: ByteArray?): Order? = runCatching {
                parse(nodeId, path == WatchLink.PATH_REPEAT,
                    JSONObject(String(data ?: ByteArray(0), Charsets.UTF_8).ifBlank { "{}" }))
            }.getOrNull()

            @JvmStatic
            fun fromJson(text: String): Order? = runCatching {
                val o = JSONObject(text)
                parse(o.getString("nodo"), o.optBoolean("repetir"), o)
            }.getOrNull()
        }
    }

    class Resolved(
        @JvmField val name: String,
        @JvmField val spec: DirectLabels.Spec,
        @JvmField val densities: IntArray,
        @JvmField val request: PrintLog.Request,
    )

    /** [copies] veces el patrón del reloj; sin patrón, [fallback] (una densidad por etiqueta). */
    private fun densities(order: Order, fallback: IntArray): IntArray {
        val pattern = order.densities
        if (pattern != null) return IntArray(order.copies * pattern.size) { pattern[it % pattern.size] }
        val source = if (fallback.isEmpty()) intArrayOf(1) else fallback
        return IntArray(order.copies) { source[it % source.size] }
    }

    /** Lo que se imprime de un producto T, con sus campos ya calculados. */
    class TProduct(
        @JvmField val name: String,
        @JvmField val payload: String,
        @JvmField val displayCode: String,
        @JvmField val kind: BarcodeKind,
        @JvmField val t12: Boolean,
        @JvmField val original: Boolean,
        @JvmField val startB: Boolean,
        @JvmField val values: JSONObject,
        private val saver: () -> Unit,
    ) {
        fun save() = saver()
    }

    /**
     * Producto T con los campos del reloj encima de los guardados. Valida con las mismas
     * fórmulas del teléfono (lanza el error con su mensaje si algo no cuadra).
     */
    @JvmStatic
    fun tProduct(context: Context, section: String, id: String, fields: JSONObject?): TProduct {
        val store = CatalogStore(context)
        fun f(key: String, stored: String): String = fields?.optString(key, stored)?.trim() ?: stored
        val missing = IllegalStateException("ESE PRODUCTO YA NO ESTÁ EN $section DEL TELÉFONO.")
        when (section) {
            "T1", "T1.3" -> {
                val items = if (section == "T1") store.t1 else store.t13
                val item = items.firstOrNull { it.id == id } ?: throw missing
                val code = f("code", item.code); val price = f("price", item.price); val weight = f("weight", item.weight)
                val payload = if (section == "T1") FormulaEngine.calculateT1(code, price, weight)
                    else FormulaEngine.calculateT13(code, price, weight)
                val saved = CatalogStore.T1Item(id, item.name, code, price, weight)
                return TProduct(item.name, payload, payload, BarcodeKind.CODE128, false,
                    section == "T1.3", section == "T1",
                    JSONObject().put("name", item.name).put("code", code).put("price", price).put("weight", weight)) {
                    if (section == "T1") store.saveT1(saved) else store.saveT13(saved)
                }
            }
            "T1.2" -> {
                val item = store.t12.firstOrNull { it.id == id } ?: throw missing
                val first = f("first", item.first); val second = f("second", item.second)
                val third = f("third", item.third); val measure = f("measure", item.measure)
                val suffix = item.suffix // el sufijo es una letra: solo se cambia en el teléfono
                val r = FormulaEngine.calculateT12(first, second, third, measure, suffix)
                return TProduct(item.name, r.barcodePayload, r.finalCode, BarcodeKind.CODE128, true, false, false,
                    JSONObject().put("name", item.name).put("first", first).put("second", second).put("third", third)
                        .put("measure", measure).put("suffix", suffix)) {
                    store.saveT12(CatalogStore.T12Item(id, item.name, first, second, third, measure, suffix))
                }
            }
            "T2" -> {
                val item = store.t2.firstOrNull { it.id == id } ?: throw missing
                val code = f("productCode", item.productCode); val quantity = f("quantity", item.quantity)
                val unitPrice = f("unitPrice", item.unitPrice)
                val r = FormulaEngine.calculateT2(quantity, unitPrice, code)
                return TProduct(item.name, r.finalCode, r.finalCode, BarcodeKind.EAN13, false, false, false,
                    JSONObject().put("name", item.name).put("productCode", code).put("quantity", quantity)
                        .put("unitPrice", unitPrice)) {
                    store.saveT2(CatalogStore.T2Item(id, item.name, quantity, unitPrice, code))
                }
            }
            "T3" -> {
                val item = store.t3.firstOrNull { it.id == id } ?: throw missing
                val code = f("code", item.code); val price = f("price", item.price); val weight = f("weight", item.weight)
                val r = FormulaEngine.calculateT3(code, price, weight)
                return TProduct(item.name, r.finalCode, r.finalCode, BarcodeKind.CODE128, false, true, false,
                    JSONObject().put("name", item.name).put("code", code).put("price", price).put("weight", weight)) {
                    store.saveT3(CatalogStore.T3Item(id, item.name, code, price, weight))
                }
            }
        }
        throw IllegalStateException("SECCIÓN DESCONOCIDA: $section.")
    }

    /**
     * Qué imprimir. Lanza un error con el mensaje para el reloj si no se puede.
     * [save] = guardar en el teléfono los campos T que mandó el reloj (al imprimir).
     */
    @JvmStatic
    @JvmOverloads
    fun resolve(context: Context, order: Order, save: Boolean = false): Resolved {
        if (order.repeat) {
            val last = PrintLog.lastRequest(context)
                ?: throw IllegalStateException("AÚN NO HAY IMPRESIONES PARA REPETIR.")
            val spec = DirectLabels.forBarcode(last.payload, last.displayCode, last.kind, last.t12,
                last.original, last.startB)
            val densities = densities(order, last.densities)
            return Resolved(last.name, spec, densities, PrintLog.Request(last.name, last.payload,
                last.displayCode, last.kind, last.t12, densities, last.original, last.startB))
        }
        if (order.section.isNotEmpty()) {
            val p = tProduct(context, order.section, order.id, order.fields)
            val spec = DirectLabels.forBarcode(p.payload, p.displayCode, p.kind, p.t12, p.original, p.startB)
            val density = Recipes.suggestedDensity(context, p.kind == BarcodeKind.CODE128)
            val densities = densities(order, intArrayOf(density))
            if (save) {
                p.save()
                ProductHistory.setGenerated(context, order.section, order.id, p.values)
                WatchLink.catalogChanged(context)
            }
            return Resolved(p.name, spec, densities, PrintLog.Request(p.name, p.payload, p.displayCode, p.kind,
                p.t12, densities, p.original, p.startB))
        }
        val item = CatalogStore(context).findScanned(order.id)
            ?: throw IllegalStateException("ESE PRODUCTO YA NO ESTÁ EN EL CATÁLOGO DEL TELÉFONO.")
        val kind = runCatching { BarcodeKind.valueOf(item.kind) }.getOrElse {
            throw IllegalStateException("TIPO DE CÓDIGO DESCONOCIDO: ${item.kind}.")
        }
        val spec = DirectLabels.forBarcode(item.payload, item.payload, kind, false, false, false)
        val density = Recipes.suggestedDensity(context, kind == BarcodeKind.CODE128)
        val densities = densities(order, intArrayOf(density))
        return Resolved(item.name, spec, densities,
            PrintLog.Request(item.name, item.payload, item.payload, kind, false, densities))
    }

    /**
     * 1.31: el reloj imprimió directo con la impresora. Se guarda en el teléfono como si se
     * hubiera impreso aquí: campos T, registro de impresiones, última etiqueta y widget.
     */
    @JvmStatic
    fun recordFromWatch(context: Context, order: Order, printed: Int) {
        WatchLink.markWatchSeen(context)
        val resolved = runCatching { resolve(context, order, save = true) }.getOrNull() ?: return
        val count = printed.coerceIn(0, resolved.densities.size)
        if (count > 0) {
            val printer = DirectPrinter(context)
            try {
                for (i in 0 until count) {
                    PrintLog.recordPrinted(context, resolved.request, printer.params(resolved.spec, i + 1, resolved.densities[i]))
                }
            } finally {
                printer.release()
            }
        }
        PrintLog.setLastRequest(context, resolved.request)
        CornucopiaWidget.updateAll(context)
        WatchLink.lastChanged(context)
    }

    /** 1.30: el reloj cambió campos de un producto T (sin imprimir). Se guardan y se avisa. */
    @JvmStatic
    fun saveFields(context: Context, order: Order) {
        WatchLink.markWatchSeen(context)
        try {
            if (order.section !in SECTIONS) throw IllegalStateException("SECCIÓN DESCONOCIDA: ${order.section}.")
            tProduct(context, order.section, order.id, order.fields).save()
            WatchLink.catalogChanged(context)
            reply(context, order, "guardado", "")
        } catch (e: Exception) {
            reply(context, order, "no_guardado", errorText(e))
        }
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
            resolve(context, order, save = true)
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
            .put("seccion", order.section).put("id", order.id)
            .put("impresas", printed).put("total", total)
            .put("impresora", PrintSettings.printer(context).name)
            .put("quedan", PrinterStatusStore.remaining(context))
        WatchLink.send(context, order.nodeId, WatchLink.PATH_STATUS, o.toString().toByteArray(Charsets.UTF_8))
    }
}
