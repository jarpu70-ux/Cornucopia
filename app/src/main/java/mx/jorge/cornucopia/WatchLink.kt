package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Enlace con Cornucopia en el reloj (1.29).
 *
 * - El teléfono le manda al reloj el Catálogo completo (nombre, peso, precio, código y una
 *   miniatura de la foto) en un paquete ZIP, cada vez que cambia. El reloj guarda su copia
 *   y la puede consultar aunque el teléfono esté lejos.
 * - También le manda la última etiqueta impresa (para el mosaico REPETIR).
 * - Nada de esto se hace hasta que el reloj aparece por primera vez (el reloj pide
 *   [PATH_SYNC] al abrir su app): sin reloj, Cornucopia no toca Google Play services.
 */
object WatchLink {
    const val PATH_CATALOG = "/cornucopia/catalogo"
    const val PATH_LAST = "/cornucopia/ultima"
    const val PATH_PRINT = "/cornucopia/imprimir"
    const val PATH_REPEAT = "/cornucopia/repetir"
    const val PATH_SYNC = "/cornucopia/sincronizar"
    const val PATH_STATUS = "/cornucopia/estado"
    /** 1.30: el reloj cambió campos de un producto T. */
    const val PATH_SAVE = "/cornucopia/guardar"
    /** 1.31: impresora, recetas y rollo, para que el reloj imprima directo igual que aquí. */
    const val PATH_SETTINGS = "/cornucopia/ajustes"
    /** 1.31: el reloj imprimió directo; el teléfono lo anota en su registro. */
    const val PATH_PRINTED = "/cornucopia/impreso"
    /** Preferencias del motor de impresión que se copian tal cual al reloj. */
    @JvmField
    val SETTINGS_PREFS = listOf("cornucopia_print", "cornucopia_recipes", "cornucopia_rolls", "cornucopia_printer_status")

    /** Lado mayor de las miniaturas que viajan al reloj. */
    const val THUMB_PX = 160
    /** Ancho máximo del PNG de la última etiqueta. */
    const val LABEL_PX = 420
    private const val PREFS = "cornucopia_reloj"
    private const val DEBOUNCE_MS = 2_000L

    /** Quien entrega los datos y mensajes. Las pruebas lo cambian por uno simulado. */
    interface Sender {
        /** Valores: String, Int, Long o ByteArray (viaja como Asset). */
        fun putData(context: Context, path: String, values: Map<String, Any>)
        fun sendMessage(context: Context, nodeId: String, path: String, data: ByteArray)
    }

    object PlayServicesSender : Sender {
        override fun putData(context: Context, path: String, values: Map<String, Any>) {
            val request = PutDataMapRequest.create(path)
            for ((key, value) in values) when (value) {
                is String -> request.dataMap.putString(key, value)
                is Int -> request.dataMap.putInt(key, value)
                is Long -> request.dataMap.putLong(key, value)
                is ByteArray -> request.dataMap.putAsset(key, Asset.createFromBytes(value))
            }
            Tasks.await(Wearable.getDataClient(context).putDataItem(request.asPutDataRequest().setUrgent()),
                30, TimeUnit.SECONDS)
        }

        override fun sendMessage(context: Context, nodeId: String, path: String, data: ByteArray) {
            Tasks.await(Wearable.getMessageClient(context).sendMessage(nodeId, path, data), 15, TimeUnit.SECONDS)
        }
    }

    @JvmStatic
    var sender: Sender = PlayServicesSender

    /** Paquetes (catálogo, última etiqueta): uno a la vez. */
    private val dataExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "cornucopia-reloj-datos").apply { isDaemon = true }
    }
    /** Mensajes de estado al reloj: aparte, para que un paquete grande no los retrase. */
    private val messageExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "cornucopia-reloj-mensajes").apply { isDaemon = true }
    }
    private var pendingCatalog: ScheduledFuture<*>? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ reloj visto

    @JvmStatic
    fun watchSeen(context: Context): Boolean = prefs(context).getBoolean("visto", false)

    @JvmStatic
    fun markWatchSeen(context: Context) {
        if (!watchSeen(context)) prefs(context).edit().putBoolean("visto", true).apply()
    }

    /** Ya se preguntó lo de funcionar en segundo plano (se pregunta una sola vez). */
    @JvmStatic
    fun backgroundAsked(context: Context): Boolean = prefs(context).getBoolean("segundo_plano", false)

    @JvmStatic
    fun setBackgroundAsked(context: Context) {
        prefs(context).edit().putBoolean("segundo_plano", true).apply()
    }

    // ------------------------------------------------------------------ avisos

    /** El Catálogo cambió: se manda al reloj 2 s después (varios cambios seguidos = un envío). */
    @JvmStatic
    fun catalogChanged(context: Context) {
        if (!watchSeen(context)) return
        val app = context.applicationContext
        synchronized(this) {
            pendingCatalog?.cancel(false)
            pendingCatalog = dataExecutor.schedule({
                runCatching { pushCatalog(app, false) }
                runCatching { pushSettings(app, false) }
            }, DEBOUNCE_MS, TimeUnit.MILLISECONDS)
        }
    }

    /** Hubo una impresión: el mosaico del reloj muestra la última etiqueta. */
    @JvmStatic
    fun lastChanged(context: Context) {
        if (!watchSeen(context)) return
        val app = context.applicationContext
        dataExecutor.execute {
            runCatching { pushLast(app) }
            // El rollo y las etiquetas restantes cambiaron al imprimir.
            runCatching { pushSettings(app, false) }
        }
    }

    /** El reloj pidió todo (abrió su app). Bloquea: se llama desde el servicio del reloj. */
    @JvmStatic
    fun pushAllNow(context: Context) {
        markWatchSeen(context)
        val app = context.applicationContext
        dataExecutor.submit {
            runCatching { pushCatalog(app, true) }
            runCatching { pushSettings(app, true) }
            runCatching { pushLast(app) }
        }.get(90, TimeUnit.SECONDS)
    }

    /** Mensaje al reloj (estado de una impresión). No bloquea. */
    @JvmStatic
    fun send(context: Context, nodeId: String, path: String, data: ByteArray) {
        val app = context.applicationContext
        messageExecutor.execute { runCatching { sender.sendMessage(app, nodeId, path, data) } }
    }

    // ------------------------------------------------------------------ catálogo

    class Package(val bytes: ByteArray, val hash: String, val products: Int, val photos: Int)

    /** Manda el paquete si cambió desde el último envío ([force] = siempre). */
    @JvmStatic
    fun pushCatalog(context: Context, force: Boolean) {
        val pkg = buildPackage(context)
        if (!force && pkg.hash == prefs(context).getString("hash", null)) return
        sender.putData(context, PATH_CATALOG, mapOf(
            "paquete" to pkg.bytes, "hash" to pkg.hash, "hora" to System.currentTimeMillis()))
        prefs(context).edit().putString("hash", pkg.hash).apply()
    }

    /** ZIP con catalogo.json y fotos/<id>.jpg. */
    @JvmStatic
    fun buildPackage(context: Context): Package {
        val items = CatalogStore(context).scanned
        val digest = MessageDigest.getInstance("SHA-1")
        val products = JSONArray()
        val photos = LinkedHashMap<String, File>()
        for (item in items) {
            val o = JSONObject().put("id", item.id).put("name", item.name).put("payload", item.payload)
                .put("kind", item.kind).put("weight", item.weight).put("price", item.price)
            val file = ProductPhotos.file(context, item.id)
            if (file.exists() && file.length() > 0) {
                o.put("foto", true)
                photos[item.id] = file
                digest.update("${item.id}:${file.lastModified()}:${file.length()};".toByteArray())
            }
            products.put(o)
        }
        val root = JSONObject().put("formato", 1).put("productos", products)
            .put("impresora", PrintSettings.printer(context).name)
            .put("secciones", sections(CatalogStore(context)))
            .put("sugerida", JSONObject()
                .put("CODE128", Recipes.suggestedDensity(context, true))
                .put("EAN", Recipes.suggestedDensity(context, false)))
        digest.update(root.toString().toByteArray(Charsets.UTF_8))
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        root.put("hash", hash)

        var photoCount = 0
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("catalogo.json"))
            zip.write(root.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for ((id, file) in photos) {
                val bytes = runCatching { thumbBytes(context, id, file) }.getOrNull() ?: continue
                zip.putNextEntry(ZipEntry("fotos/" + safe(id) + ".jpg"))
                zip.write(bytes)
                zip.closeEntry()
                photoCount++
            }
        }
        return Package(out.toByteArray(), hash, items.size, photoCount)
    }

    /** 1.30: productos de T1, T1.2, T1.3, T2 y T3 con las mismas llaves que el respaldo. */
    @JvmStatic
    fun sections(store: CatalogStore): JSONObject {
        fun t1(items: List<CatalogStore.T1Item>) = JSONArray().apply {
            for (i in items) put(JSONObject().put("id", i.id).put("name", i.name).put("code", i.code)
                .put("price", i.price).put("weight", i.weight))
        }
        val t12 = JSONArray().apply {
            for (i in store.t12) put(JSONObject().put("id", i.id).put("name", i.name).put("first", i.first)
                .put("second", i.second).put("third", i.third).put("measure", i.measure).put("suffix", i.suffix))
        }
        val t2 = JSONArray().apply {
            for (i in store.t2) put(JSONObject().put("id", i.id).put("name", i.name).put("productCode", i.productCode)
                .put("quantity", i.quantity).put("unitPrice", i.unitPrice))
        }
        val t3 = JSONArray().apply {
            for (i in store.t3) put(JSONObject().put("id", i.id).put("name", i.name).put("code", i.code)
                .put("price", i.price).put("weight", i.weight))
        }
        return JSONObject().put("T1", t1(store.t1)).put("T1.2", t12).put("T1.3", t1(store.t13))
            .put("T2", t2).put("T3", t3)
    }

    private var catalogListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null

    /**
     * 1.30: cualquier cambio en el catálogo del teléfono (T1…T3, Catálogo, papelera) llega
     * al reloj. Android guarda el escucha con referencia débil: se conserva aquí.
     */
    @JvmStatic
    fun listenCatalog(context: Context) {
        if (catalogListener != null) return
        val app = context.applicationContext
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> catalogChanged(app) }
        catalogListener = listener
        app.getSharedPreferences("cod_catalog_v1", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(listener)
    }

    /** Mismo nombre de archivo que usa el reloj para buscar la foto. */
    @JvmStatic
    fun safe(id: String): String = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    /** Miniatura JPEG; se guarda en caché mientras la foto no cambie. */
    private fun thumbBytes(context: Context, id: String, photo: File): ByteArray? {
        val dir = File(context.cacheDir, "reloj").apply { mkdirs() }
        val prefix = safe(id) + "_"
        val cached = File(dir, "$prefix${photo.lastModified()}_${photo.length()}.jpg")
        if (cached.length() > 0) return cached.readBytes()
        val source = ProductPhotos.thumbnail(context, id, THUMB_PX) ?: return null
        // ProductPhotos guarda su miniatura en memoria: se copia, nunca se recicla.
        val scale = THUMB_PX.toFloat() / maxOf(source.width, source.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(source,
            maxOf(1, (source.width * scale).toInt()), maxOf(1, (source.height * scale).toInt()), true) else source
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        if (small !== source) small.recycle()
        dir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
        runCatching { cached.writeBytes(bytes) }
        return bytes
    }

    // ------------------------------------------------------------------ ajustes de impresión

    /** {preferencias: {llave: {"t": tipo, "v": valor}}} de [SETTINGS_PREFS]. */
    @JvmStatic
    fun settingsJson(context: Context): JSONObject {
        val root = JSONObject()
        for (name in SETTINGS_PREFS) {
            val o = JSONObject()
            val all = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE).all
            for (key in all.keys.sorted()) {
                val e = when (val v = all[key]) {
                    is String -> JSONObject().put("t", "s").put("v", v)
                    is Int -> JSONObject().put("t", "i").put("v", v)
                    is Long -> JSONObject().put("t", "l").put("v", v)
                    is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                    is Boolean -> JSONObject().put("t", "b").put("v", v)
                    is Set<*> -> JSONObject().put("t", "set").put("v", JSONArray(v.map { it.toString() }.sorted()))
                    else -> null
                }
                if (e != null) o.put(key, e)
            }
            root.put(name, o)
        }
        return root
    }

    /** Manda los ajustes si cambiaron desde el último envío ([force] = siempre). */
    @JvmStatic
    fun pushSettings(context: Context, force: Boolean) {
        val json = settingsJson(context).toString()
        val hash = MessageDigest.getInstance("SHA-1").digest(json.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        if (!force && hash == prefs(context).getString("hash_ajustes", null)) return
        sender.putData(context, PATH_SETTINGS, mapOf("ajustes" to json, "hash" to hash, "hora" to System.currentTimeMillis()))
        prefs(context).edit().putString("hash_ajustes", hash).apply()
    }

    // ------------------------------------------------------------------ última etiqueta

    @JvmStatic
    fun pushLast(context: Context) {
        val values = HashMap<String, Any>()
        values["hora"] = System.currentTimeMillis()
        values["impresora"] = PrintSettings.printer(context).name
        values["quedan"] = PrinterStatusStore.remaining(context)
        val last = PrintLog.lastRequest(context)
        if (last != null) {
            values["nombre"] = last.name
            values["codigo"] = last.displayCode
            values["copias"] = last.densities.size
            values["densidades"] = last.densities.joinToString(",")
            // 1.31: para que REPETIR pueda imprimir directo desde el reloj.
            values["payload"] = last.payload
            values["tipo"] = last.kind.name
            values["banderas"] = (if (last.t12) "t12," else "") + (if (last.original) "original," else "") +
                (if (last.startB) "startB," else "")
            labelPng(context, last)?.let { values["etiqueta"] = it }
        }
        sender.putData(context, PATH_LAST, values)
    }

    /** El mismo PNG que se ve en la app; si no se puede, la imagen de la última impresión. */
    @JvmStatic
    fun labelPng(context: Context, r: PrintLog.Request): ByteArray? {
        val bitmap = runCatching {
            when {
                r.kind == BarcodeKind.EAN13 -> Ean13Renderer.render(r.payload)
                r.kind == BarcodeKind.CODE128 && r.original -> BarcodeRenderer.renderT12(r.payload, r.payload)
                r.kind == BarcodeKind.CODE128 && r.t12 -> BarcodeRenderer.renderT12(r.payload, r.displayCode)
                r.kind == BarcodeKind.CODE128 && r.startB -> BarcodeRenderer.renderStartB(r.payload)
                else -> ZxingBarcodeRenderer.render(r.kind, r.payload)
            }
        }.getOrNull() ?: PrintLog.lastImage(context) ?: return null
        val scale = LABEL_PX.toFloat() / bitmap.width
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, LABEL_PX,
            maxOf(1, (bitmap.height * scale).toInt()), true) else bitmap
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        if (small !== bitmap) small.recycle()
        bitmap.recycle()
        return bytes
    }
}
