package mx.jorge.cornucopia.reloj

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.wear.tiles.TileService
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Comunicación con Cornucopia del teléfono (Wear OS Data Layer).
 *
 * - Datos (llegan solos): /cornucopia/catalogo (paquete ZIP) y /cornucopia/ultima.
 * - Mensajes al teléfono: /cornucopia/sincronizar, /cornucopia/imprimir, /cornucopia/repetir.
 * - Mensajes del teléfono: /cornucopia/estado (cómo va cada impresión).
 */
object Enlace {
    const val PATH_CATALOG = "/cornucopia/catalogo"
    const val PATH_LAST = "/cornucopia/ultima"
    const val PATH_PRINT = "/cornucopia/imprimir"
    const val PATH_REPEAT = "/cornucopia/repetir"
    const val PATH_SYNC = "/cornucopia/sincronizar"
    const val PATH_STATUS = "/cornucopia/estado"
    /** 1.1: cambios de campos de un producto T (el teléfono los guarda). */
    const val PATH_SAVE = "/cornucopia/guardar"
    /** 1.2: impresora, recetas y rollo del teléfono (para imprimir directo). */
    const val PATH_SETTINGS = "/cornucopia/ajustes"
    /** 1.2: el reloj imprimió directo; el teléfono lo anota. */
    const val PATH_PRINTED = "/cornucopia/impreso"
    const val PHONE_CAPABILITY = "cornucopia_telefono"

    const val NO_PHONE = "NO ENCUENTRO EL TELÉFONO. REVISA QUE ESTÉ CERCA, CON BLUETOOTH Y CON CORNUCOPIA 1.29 O MÁS NUEVA."

    /** Estado de una impresión, tal como lo manda el teléfono. */
    class Estado(
        val pedido: String,
        val fase: String,
        val mensaje: String,
        val impresas: Int,
        val total: Int,
        val impresora: String,
        val quedan: Int,
        val seccion: String = "",
        val id: String = "",
    ) {
        companion object {
            fun parse(data: ByteArray?): Estado? = runCatching {
                val o = JSONObject(String(data ?: ByteArray(0), Charsets.UTF_8))
                Estado(o.optString("pedido"), o.optString("fase"), o.optString("mensaje"), o.optInt("impresas"),
                    o.optInt("total"), o.optString("impresora"), o.optInt("quedan", -1),
                    o.optString("seccion"), o.optString("id"))
            }.getOrNull()
        }
    }

    /** Lo que habla con Google Play services. Las pruebas lo cambian por uno simulado. */
    interface Transporte {
        fun telefono(context: Context): String?
        fun enviar(context: Context, nodo: String, path: String, data: ByteArray)
        /** Escucha mensajes; devuelve cómo dejar de escuchar. */
        fun escuchar(context: Context, alRecibir: (path: String, data: ByteArray) -> Unit): () -> Unit
        /** Lee los datos que ya están sincronizados (por si el servicio no los recibió). */
        fun revisarDatos(context: Context)
    }

    object PlayServices : Transporte {
        override fun telefono(context: Context): String? {
            val info = Tasks.await(Wearable.getCapabilityClient(context)
                .getCapability(PHONE_CAPABILITY, CapabilityClient.FILTER_REACHABLE), 10, TimeUnit.SECONDS)
            val nodes = info.nodes
            return (nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull())?.id
        }

        override fun enviar(context: Context, nodo: String, path: String, data: ByteArray) {
            Tasks.await(Wearable.getMessageClient(context).sendMessage(nodo, path, data), 10, TimeUnit.SECONDS)
        }

        override fun escuchar(context: Context, alRecibir: (String, ByteArray) -> Unit): () -> Unit {
            val client = Wearable.getMessageClient(context)
            val listener = MessageClient.OnMessageReceivedListener { event -> alRecibir(event.path, event.data) }
            client.addListener(listener)
            return { client.removeListener(listener) }
        }

        override fun revisarDatos(context: Context) {
            val buffer = Tasks.await(Wearable.getDataClient(context).dataItems, 15, TimeUnit.SECONDS)
            val maps = ArrayList<Pair<String, DataMap>>()
            try {
                for (item in buffer) {
                    val path = item.uri.path ?: continue
                    maps.add(path to DataMapItem.fromDataItem(item).dataMap)
                }
            } finally {
                buffer.release()
            }
            for ((path, map) in maps) Datos.procesar(context, path, map)
        }
    }

    @JvmStatic
    var transporte: Transporte = PlayServices

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "cornucopia-enlace").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    fun nuevoPedido(): String = UUID.randomUUID().toString().substring(0, 8)

    /**
     * Al abrir la app: lee lo ya sincronizado, vuelve a mandar los cambios que el teléfono
     * aún no confirma y le pide que mande lo más nuevo.
     */
    fun sincronizar(context: Context) {
        val app = context.applicationContext
        executor.execute {
            runCatching { transporte.revisarDatos(app) }
            runCatching {
                val nodo = transporte.telefono(app) ?: return@runCatching
                for (p in Catalogo.pendientesPorMandar(app)) {
                    runCatching { transporte.enviar(app, nodo, PATH_SAVE, cambio(p).toString().toByteArray(Charsets.UTF_8)) }
                }
                transporte.enviar(app, nodo, PATH_SYNC, ByteArray(0))
            }
        }
    }

    private fun cambio(p: ProductoT): JSONObject = JSONObject().put("pedido", nuevoPedido()).put("seccion", p.seccion)
        .put("id", p.id).put("campos", JSONObject(p.campos as Map<*, *>))

    /** Cambio de campos de un producto T: al teléfono (si no está, se manda después). */
    fun guardar(context: Context, p: ProductoT) {
        val app = context.applicationContext
        executor.execute {
            runCatching {
                val nodo = transporte.telefono(app) ?: return@runCatching
                transporte.enviar(app, nodo, PATH_SAVE, cambio(p).toString().toByteArray(Charsets.UTF_8))
            }
        }
    }

    /** Manda una orden al teléfono. [listo] recibe null si salió, o el error (en el hilo principal). */
    fun enviarOrden(context: Context, path: String, orden: JSONObject, listo: (String?) -> Unit) {
        val app = context.applicationContext
        executor.execute {
            val error = try {
                val nodo = transporte.telefono(app)
                if (nodo == null) NO_PHONE else {
                    transporte.enviar(app, nodo, path, orden.toString().toByteArray(Charsets.UTF_8))
                    null
                }
            } catch (e: Exception) {
                NO_PHONE
            }
            main.post { listo(error) }
        }
    }

    /** 1.2: avisa al teléfono de una impresión directa (si no está cerca, solo se pierde el registro). */
    fun avisarImpreso(context: Context, orden: JSONObject, impresas: Int) {
        val app = context.applicationContext
        val body = JSONObject(orden.toString()).put("impresas", impresas)
        executor.execute {
            runCatching {
                val nodo = transporte.telefono(app) ?: return@runCatching
                transporte.enviar(app, nodo, PATH_PRINTED, body.toString().toByteArray(Charsets.UTF_8))
            }
        }
    }

    fun escuchar(context: Context, alRecibir: (Estado) -> Unit): () -> Unit = runCatching {
        transporte.escuchar(context.applicationContext) { path, data ->
            if (path == PATH_STATUS) Estado.parse(data)?.let { estado -> main.post { alRecibir(estado) } }
        }
    }.getOrDefault({})
}

/** Procesa los datos que manda el teléfono (desde el servicio o al abrir la app). */
object Datos {
    /** Para pruebas: lee el contenido de un Asset. */
    var leerAsset: (Context, com.google.android.gms.wearable.Asset) -> ByteArray = { context, asset ->
        val response = Tasks.await(Wearable.getDataClient(context).getFdForAsset(asset), 60, TimeUnit.SECONDS)
        response.inputStream.use { it.readBytes() }
    }

    fun procesar(context: Context, path: String, map: DataMap) {
        when (path) {
            Enlace.PATH_CATALOG -> catalogo(context, map)
            Enlace.PATH_LAST -> ultima(context, map)
            Enlace.PATH_SETTINGS -> map.getString("ajustes", "").takeIf { it.isNotEmpty() }?.let {
                Directo.aplicarAjustes(context, it)
            }
        }
    }

    fun catalogo(context: Context, map: DataMap) {
        val hash = map.getString("hash", "")
        if (hash.isNotEmpty() && hash == Catalogo.copia(context).hash) return
        val asset = map.getAsset("paquete") ?: return
        Catalogo.install(context, leerAsset(context, asset).inputStream())
    }

    fun ultima(context: Context, map: DataMap) {
        val hora = map.getLong("hora", 0L)
        val actual = Ultima.load(context)
        if (actual != null && actual.hora == hora && hora != 0L) return
        val png = map.getAsset("etiqueta")?.let { runCatching { leerAsset(context, it) }.getOrNull() }
        Ultima.save(context, Ultima.Info(map.getString("nombre", ""), map.getString("codigo", ""),
            map.getInt("copias", 1), map.getString("impresora", ""), map.getInt("quedan", -1), hora,
            map.getString("densidades", ""), map.getString("payload", ""), map.getString("tipo", ""),
            map.getString("banderas", "")), png)
        actualizarMosaico(context)
    }

    /**
     * "guardado" (el teléfono ya tiene el cambio) o "no_guardado" (no lo aceptó: se vuelve
     * a lo del teléfono): en los dos casos deja de estar pendiente.
     */
    fun estadoGuardado(context: Context, e: Enlace.Estado) {
        if (e.seccion.isEmpty() || e.id.isEmpty()) return
        if (e.fase == "guardado" || e.fase == "no_guardado") Catalogo.olvidarPendiente(context, e.seccion, e.id)
    }

    fun actualizarMosaico(context: Context) {
        runCatching { TileService.getUpdater(context).requestUpdate(UltimaTile::class.java) }
    }
}
