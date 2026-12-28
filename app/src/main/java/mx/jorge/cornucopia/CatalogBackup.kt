package mx.jorge.cornucopia

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Respaldo del catálogo en un archivo JSON con número de formato.
 *
 * Archivo (formato 1):
 * {
 *   "formato": 1, "app": "Cornucopia 1.11", "fecha": "2026-12-04T01:55:00",
 *   "secciones": { "t1": [...], "t12": [...], "t2": [...], "t3": [...], "catalogo": [...], "papelera": [...] }
 * }
 * Cada producto guarda los mismos campos que usa la app (nombre, código, peso, etc.) y,
 * desde la 1.19, su **ubicación** ("ubicacion": "T1", "T1.2", "T1.3", "T2", "T3",
 * "CATÁLOGO" o "PAPELERA"). Al importar, cada producto va a la sección que dice su
 * ubicación aunque venga en otra lista (o en una lista suelta "productos"). Las fotos
 * del Catálogo van en "fotos": { id: jpeg en base64 }.
 *
 * Reglas para que los respaldos sigan sirviendo en versiones futuras:
 * - "formato" dice qué versión es el archivo; [migrate] convierte formatos viejos al actual.
 * - Nunca se quitan campos, solo se agregan. Al importar, un campo que falte se llena con
 *   un valor por defecto ([normalize]) y los campos desconocidos se ignoran.
 * - La llave de cada producto es su id; en el catálogo también su código.
 */
object CatalogBackup {
    const val FORMAT = 1

    // Mismo almacenamiento que CatalogStore.
    private const val CATALOG_PREFS = "cod_catalog_v1"
    private val SECTIONS = linkedMapOf(
        "t1" to "t1_items",
        "t12" to "t12_items",
        "t2" to "t2_items",
        "t3" to "t3_items",
        "t13" to "t13_items",
        "catalogo" to "scanned_items",
        "papelera" to "trash_items",
    )

    /** Etiqueta de ubicación que se escribe en cada producto del archivo. */
    private val LABELS = mapOf(
        "t1" to "T1", "t12" to "T1.2", "t13" to "T1.3", "t2" to "T2", "t3" to "T3",
        "catalogo" to "CATÁLOGO", "papelera" to "PAPELERA",
    )

    /** Nombres que se aceptan para cada sección (sin acentos, puntos ni espacios). */
    private val ALIASES = mapOf(
        "t1" to "t1", "t12" to "t12", "t13" to "t13", "t2" to "t2", "t3" to "t3",
        "catalogo" to "catalogo", "catalog" to "catalogo", "scanned" to "catalogo", "scanneditems" to "catalogo",
        "escaneados" to "catalogo", "papelera" to "papelera", "trash" to "papelera", "trashitems" to "papelera",
        "t1items" to "t1", "t12items" to "t12", "t13items" to "t13", "t2items" to "t2", "t3items" to "t3",
    )

    /** "T1.2" → "t12", "Catálogo" → "catalogo"; null si no es una sección conocida. */
    @JvmStatic
    fun sectionOf(label: String?): String? {
        if (label.isNullOrBlank()) return null
        val plain = java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]"), "")
        return ALIASES[plain]
    }

    /** Campos que identifican un producto (para no duplicarlo al COMBINAR). */
    private val SIGNATURE = mapOf(
        "t1" to listOf("name", "code", "price", "weight"),
        "t13" to listOf("name", "code", "price", "weight"),
        "t3" to listOf("name", "code", "price", "weight"),
        "t12" to listOf("name", "first", "second", "third", "measure", "suffix"),
        "t2" to listOf("name", "quantity", "unitPrice", "productCode"),
    )

    /** Campos obligatorios por sección, con su valor por defecto. */
    private val REQUIRED = mapOf(
        "t1" to linkedMapOf("name" to "", "code" to "", "price" to "", "weight" to ""),
        "t12" to linkedMapOf("name" to "", "first" to "", "second" to "", "third" to "", "measure" to "", "suffix" to ""),
        "t2" to linkedMapOf("name" to "", "quantity" to "", "unitPrice" to "", "productCode" to ""),
        "t3" to linkedMapOf("name" to "", "code" to "", "price" to "", "weight" to ""),
        "t13" to linkedMapOf("name" to "", "code" to "", "price" to "", "weight" to ""),
        "catalogo" to linkedMapOf("name" to "", "payload" to "", "kind" to "CODE128", "weight" to "", "price" to ""),
        "papelera" to linkedMapOf("section" to "", "productId" to "", "name" to ""),
    )

    private const val STATE_PREFS = "cornucopia_backup"
    const val AUTO_FOLDER = "Download/Cornucopia"

    // ------------------------------------------------------------------ exportar

    @JvmStatic
    fun export(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(CATALOG_PREFS, Context.MODE_PRIVATE)
        val sections = JSONObject()
        val photos = JSONObject()
        SECTIONS.forEach { (name, key) ->
            val stored = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray())
            val labeled = JSONArray()
            for (i in 0 until stored.length()) {
                val item = stored.optJSONObject(i) ?: continue
                val copy = JSONObject(item.toString()).put("ubicacion", LABELS[name])
                labeled.put(copy)
                // Fotos del Catálogo (también de los que están en la papelera).
                val photoId = when (name) {
                    "catalogo" -> copy.optString("id")
                    "papelera" -> if (sectionOf(copy.optString("section")) == "catalogo") copy.optString("productId") else ""
                    else -> ""
                }
                if (photoId.isNotBlank() && !photos.has(photoId)) {
                    ProductPhotos.toBase64(context, photoId)?.let { photos.put(photoId, it) }
                }
            }
            sections.put(name, labeled)
        }
        return JSONObject()
            .put("formato", FORMAT)
            .put("app", "Cornucopia " + appVersion(context))
            .put("fecha", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
            .put("secciones", sections)
            .put("fotos", photos)
    }

    /** Hace que el siguiente respaldo automático se escriba aunque las listas no cambien (p. ej. una foto nueva). */
    @JvmStatic
    fun markChanged(context: Context) {
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit().remove("hash").apply()
        CatalogWidget.refresh(context)
        // 1.29: el reloj recibe el Catálogo actualizado (solo si ya se conectó alguna vez).
        WatchLink.catalogChanged(context)
    }

    @JvmStatic
    fun exportText(context: Context): String = export(context).toString(2)

    @JvmStatic
    fun suggestedFileName(): String =
        "cornucopia-respaldo-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json"

    /** Escribe el respaldo en un archivo que eligió el usuario (Drive, Descargas, etc.). */
    @JvmStatic
    fun writeTo(context: Context, uri: Uri) {
        val text = exportText(context)
        context.contentResolver.openOutputStream(uri, "wt")?.use {
            it.write(text.toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("No se pudo abrir el archivo.")
        remember(context, text)
    }

    /**
     * Respaldo programado (4:00 PM y 00:00, ver [BackupScheduler]) en Descargas/Cornucopia:
     * `cornucopia-auto-AAAAMMDD-1600.json` / `-0000.json`. Solo se escribe si el catálogo
     * cambió desde el respaldo automático anterior. Sobrevive aunque se desinstale la app.
     * No lanza errores.
     */
    @JvmStatic
    fun scheduledBackup(context: Context, slotTime: Long, label: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val state = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            val exported = export(context)
            val hash = (exported.getJSONObject("secciones").toString() +
                exported.optJSONObject("fotos")?.toString().orEmpty()).hashCode()
            // El horario cuenta como hecho aunque no haya cambios (no se repite al abrir la app).
            state.edit().putLong("slot", maxOf(slotTime, state.getLong("slot", 0))).apply()
            if (state.getInt("hash", 0) == hash && state.contains("hash")) return
            val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(slotTime))
            val name = "cornucopia-auto-$day-$label.json"
            val text = exported.toString(2)
            writeDownload(context, name, text)
            state.edit().putInt("hash", hash).putLong("time", System.currentTimeMillis())
                .putString("file", name).apply()
        }
    }

    /** Copia de seguridad antes de importar (siempre se escribe). */
    @JvmStatic
    fun safetyBackup(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val name = "cornucopia-seguridad-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json"
            writeDownload(context, name, exportText(context))
        }
    }

    /** Último horario programado que ya se procesó (ms). */
    @JvmStatic
    fun lastScheduledSlot(context: Context): Long =
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getLong("slot", 0)

    private fun writeDownload(context: Context, name: String, text: String) {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        var uri: Uri? = null
        resolver.query(
            collection, arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(name, "$AUTO_FOLDER/"), null
        )?.use { c ->
            if (c.moveToFirst()) uri = android.content.ContentUris.withAppendedId(collection, c.getLong(0))
        }
        val target = uri ?: resolver.insert(collection, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, AUTO_FOLDER)
        }) ?: return
        resolver.openOutputStream(target, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        remember(context, text)
    }

    // ------------------------------------------------------------------ último respaldo

    private const val LAST_FILE = "ultimo-respaldo.json"

    /** Copia interna del último respaldo escrito (para DESHACER → valores originales). */
    @JvmStatic
    internal fun remember(context: Context, text: String) {
        runCatching { java.io.File(context.filesDir, LAST_FILE).writeText(text, Charsets.UTF_8) }
    }

    /**
     * El último respaldo: la copia interna; si aún no hay (respaldos hechos antes de la
     * 1.20), el archivo más reciente de Descargas/Cornucopia que la app pueda leer.
     */
    @JvmStatic
    fun lastBackupJson(context: Context): JSONObject? {
        val file = java.io.File(context.filesDir, LAST_FILE)
        if (file.exists()) return runCatching { migrate(JSONObject(file.readText(Charsets.UTF_8))) }.getOrNull()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            resolver.query(
                collection, arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.RELATIVE_PATH}=? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE 'cornucopia-%.json'",
                arrayOf("$AUTO_FOLDER/"), "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val uri = android.content.ContentUris.withAppendedId(collection, c.getLong(0))
                    val text = runCatching {
                        resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    }.getOrNull() ?: continue
                    val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
                    remember(context, text)
                    return@runCatching migrate(json)
                }
            }
            null
        }.getOrNull()
    }

    /** "Último respaldo automático: …" para la pantalla de respaldo. */
    @JvmStatic
    fun lastAutoBackupText(context: Context): String {
        val state = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val next = BackupScheduler.next(System.currentTimeMillis())
        val nextText = "PRÓXIMO: " + SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(next.time))
        if (!state.contains("time")) return "AÚN NO HAY RESPALDO AUTOMÁTICO (4:00 PM Y 12:00 AM).\n$nextText"
        val time = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(state.getLong("time", 0)))
        return "ÚLTIMO RESPALDO AUTOMÁTICO: $time\nDESCARGAS/CORNUCOPIA/${state.getString("file", "")}\n$nextText"
    }

    // ------------------------------------------------------------------ importar

    /** Respaldo leído y listo para importar. */
    class Parsed(
        val sections: Map<String, JSONArray>, val format: Int, val app: String, val date: String,
        val photos: Map<String, String> = emptyMap(),
    ) {
        fun count(name: String) = sections[name]?.length() ?: 0
        fun summary(): String =
            "T1: ${count("t1")} · T1.2: ${count("t12")} · T1.3: ${count("t13")} · T2: ${count("t2")} · T3: ${count("t3")}\n" +
                "CATÁLOGO: ${count("catalogo")} · PAPELERA: ${count("papelera")}" +
                (if (photos.isNotEmpty()) " · FOTOS: ${photos.size}" else "") + "\n" +
                "Hecho con $app el ${date.replace('T', ' ')}" +
                (if (format > FORMAT) "\nAVISO: el respaldo es de una versión más nueva; se importa lo que esta versión entiende." else "")
    }

    @JvmStatic
    fun read(context: Context, uri: Uri): Parsed {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw IllegalArgumentException("No se pudo leer el archivo.")
        val json = runCatching { JSONObject(text) }.getOrElse {
            throw IllegalArgumentException("El archivo no es un respaldo de Cornucopia.")
        }
        val migrated = migrate(json)
        val raw = migrated.optJSONObject("secciones")
        val loose = migrated.optJSONArray("productos")
        if (raw == null && loose == null) throw IllegalArgumentException("El archivo no es un respaldo de Cornucopia.")

        // Cada producto va a la sección de su "ubicacion"; si no tiene, a la de la lista donde viene.
        val routed = LinkedHashMap<String, JSONArray>()
        fun route(item: JSONObject, listSection: String?) {
            val target = sectionOf(item.optString("ubicacion")) ?: listSection ?: return
            routed.getOrPut(target) { JSONArray() }.put(item)
        }
        if (raw != null) {
            for (key in raw.keys().asSequence().toList()) {
                val listSection = sectionOf(key)
                val array = raw.optJSONArray(key)
                if (array == null) {
                    // Una sección conocida que no es lista cuenta como vacía (no se ignora en silencio).
                    if (listSection != null) routed.getOrPut(listSection) { JSONArray() }
                    continue
                }
                // La sección aparece aunque venga vacía: REEMPLAZAR la deja vacía.
                if (listSection != null) routed.getOrPut(listSection) { JSONArray() }
                for (i in 0 until array.length()) array.optJSONObject(i)?.let { route(it, listSection) }
            }
        }
        if (loose != null) for (i in 0 until loose.length()) loose.optJSONObject(i)?.let { route(it, null) }

        // Solo las secciones que trae el archivo: un respaldo viejo (sin T3) no borra el T3 actual.
        val sections = SECTIONS.keys.filter { routed.containsKey(it) }
            .associateWith { name -> normalize(name, routed[name] ?: JSONArray()) }

        val photos = LinkedHashMap<String, String>()
        migrated.optJSONObject("fotos")?.let { obj ->
            for (id in obj.keys()) obj.optString(id).takeIf { it.isNotBlank() }?.let { photos[id] = it }
        }
        return Parsed(sections, json.optInt("formato", 0), json.optString("app", "?"), json.optString("fecha", "?"), photos)
    }

    /**
     * Convierte formatos viejos al actual. Formato 1 es el primero; cuando cambie la
     * estructura, aquí se agrega un paso "de N a N+1" y nunca se borran los anteriores.
     */
    private fun migrate(json: JSONObject): JSONObject {
        var format = json.optInt("formato", 1)
        val out = JSONObject(json.toString())
        // Ejemplo futuro: if (format == 1) { …convertir a 2… ; format = 2 }
        if (format < 1) format = 1
        out.put("formato", format)
        return out
    }

    /** Completa campos que falten para que la app nunca falle al leer el catálogo. */
    private fun normalize(section: String, array: JSONArray): JSONArray {
        val required = REQUIRED[section] ?: return array
        val out = JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val copy = JSONObject(item.toString())
            copy.remove("ubicacion") // ya se usó para elegir la sección
            val idKey = if (section == "papelera") "trashId" else "id"
            if (copy.optString(idKey).isBlank()) copy.put(idKey, "imp-" + UUID.randomUUID().toString().take(8))
            required.forEach { (field, default) -> if (!copy.has(field) || copy.isNull(field)) copy.put(field, default) }
            for (key in copy.keys().asSequence().toList()) {
                if (key != "data" && copy.opt(key) !is String) copy.put(key, copy.opt(key)?.toString() ?: "")
            }
            if (section == "papelera" && copy.optJSONObject("data") == null) copy.put("data", JSONObject())
            if (section == "catalogo" && copy.optString("payload").isBlank()) continue
            out.put(copy)
        }
        return out
    }

    /**
     * Producto del respaldo con el mismo nombre que uno tuyo en la misma sección, pero con otros
     * valores. COMBINAR ya no lo agrega como copia: se pregunta si se sustituye.
     */
    class Conflict internal constructor(
        @JvmField val section: String,
        @JvmField val currentId: String,
        @JvmField val name: String,
        @JvmField val mine: JSONObject,
        @JvmField val incoming: JSONObject,
    ) {
        /** "T1 · PYMAM" */
        val label: String get() = "${LABELS[section] ?: section} · ${name.trim().uppercase(Locale.ROOT)}"
        val mineText: String get() = values(mine)
        val incomingText: String get() = values(incoming)

        private fun values(item: JSONObject): String =
            (SIGNATURE[section] ?: emptyList()).filter { it != "name" }
                .joinToString(" · ") { item.optString(it).trim().ifEmpty { "—" } }
    }

    class ImportResult internal constructor(@JvmField val changed: Int, @JvmField val conflicts: List<Conflict>)

    /** Importa sin preguntar: en COMBINAR, los productos con el mismo nombre se quedan como los tienes. */
    @JvmStatic
    fun importBackup(context: Context, parsed: Parsed, replace: Boolean): Int =
        importWithConflicts(context, parsed, replace).changed

    /** SÍ: tu producto toma los valores del respaldo (conserva su id, no se duplica). */
    @JvmStatic
    fun replaceWith(context: Context, conflict: Conflict): Boolean {
        val key = SECTIONS[conflict.section] ?: return false
        val prefs = context.getSharedPreferences(CATALOG_PREFS, Context.MODE_PRIVATE)
        val list = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optString("id") != conflict.currentId) continue
            val replacement = JSONObject(conflict.incoming.toString())
            replacement.put("id", conflict.currentId)
            replacement.remove("ubicacion")
            list.put(i, replacement)
            prefs.edit().putString(key, list.toString()).apply()
            context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit().remove("hash").apply()
            return true
        }
        return false
    }

    private fun nameKey(item: JSONObject): String = Search.normalize(item.optString("name"))

    /**
     * Importa. [replace] = true deja el catálogo igual al respaldo; false agrega solo lo
     * que falte (no duplica ids ni, en el catálogo, códigos ya existentes) y devuelve los
     * productos con el mismo nombre y otros valores para preguntar si se sustituyen.
     * Antes de cambiar nada guarda una copia de seguridad de lo que había.
     */
    @JvmStatic
    fun importWithConflicts(context: Context, parsed: Parsed, replace: Boolean): ImportResult {
        val conflicts = ArrayList<Conflict>()
        // Copia de seguridad de lo actual antes de cambiar nada.
        safetyBackup(context)

        val prefs = context.getSharedPreferences(CATALOG_PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        var changed = 0
        val photoMoves = LinkedHashMap<String, String>() // id en el archivo → id en la app
        SECTIONS.forEach { (name, key) ->
            val incoming = parsed.sections[name] ?: return@forEach
            if (replace) {
                edit.putString(key, incoming.toString())
                changed += incoming.length()
                for (i in 0 until incoming.length()) incoming.optJSONObject(i)?.let {
                    val photoId = photoIdOf(name, it)
                    if (photoId != null) photoMoves[photoId] = photoId
                }
            } else {
                val current = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray())
                val idKey = if (name == "papelera") "trashId" else "id"
                val ids = HashSet<String>()
                val payloads = HashMap<String, String>() // código → id (catálogo)
                val signatures = HashSet<String>()
                val byName = HashMap<String, MutableList<JSONObject>>() // nombre → tus productos (T1…T3)
                for (i in 0 until current.length()) current.optJSONObject(i)?.let {
                    ids.add(it.optString(idKey)); payloads[it.optString("payload")] = it.optString(idKey)
                    signature(name, it)?.let { sig -> signatures.add(sig) }
                    if (SIGNATURE.containsKey(name) && nameKey(it).isNotEmpty()) byName.getOrPut(nameKey(it)) { ArrayList() }.add(it)
                }
                for (i in 0 until incoming.length()) {
                    val item = JSONObject(incoming.getJSONObject(i).toString())
                    val sig = signature(name, item)
                    // Ya está igual (mismo nombre y mismos campos): no se duplica.
                    if (sig != null && sig in signatures) continue
                    // Mismo nombre en la misma sección pero otros valores: no se duplica; se pregunta.
                    val sameName = if (sig != null) byName[nameKey(item)] else null
                    if (!sameName.isNullOrEmpty()) {
                        val mine = sameName.firstOrNull { it.optString(idKey) == item.optString(idKey) } ?: sameName.first()
                        conflicts.add(Conflict(name, mine.optString(idKey), item.optString("name"),
                            JSONObject(mine.toString()), JSONObject(item.toString())))
                        continue
                    }
                    if (name == "catalogo" && item.optString("payload") in payloads) {
                        // Ya lo tienes: solo se trae su foto si al tuyo le falta.
                        payloads[item.optString("payload")]?.let { photoMoves[item.optString("id")] = it }
                        continue
                    }
                    if (name == "papelera" && item.optString(idKey) in ids) continue
                    // Mismo id pero datos distintos (p. ej. un producto de fábrica que editaste):
                    // antes se saltaba y se perdía; ahora entra con un id nuevo.
                    val oldId = item.optString(idKey)
                    if (oldId in ids) item.put(idKey, newImportId(oldId))
                    if (name == "catalogo") photoMoves[oldId] = item.optString(idKey)
                    if (name == "papelera") photoIdOf(name, item)?.let { photoMoves[it] = it }
                    ids.add(item.optString(idKey))
                    sig?.let { signatures.add(it) }
                    if (sig != null && nameKey(item).isNotEmpty()) byName.getOrPut(nameKey(item)) { ArrayList() }.add(item)
                    payloads[item.optString("payload")] = item.optString(idKey)
                    current.put(item); changed++
                }
                edit.putString(key, current.toString())
            }
        }
        edit.apply()

        // Fotos: las de los productos importados (sin pisar una foto que ya tengas, al COMBINAR).
        for ((fromId, toId) in photoMoves) {
            val data = parsed.photos[fromId] ?: continue
            if (!replace && ProductPhotos.has(context, toId)) continue
            ProductPhotos.fromBase64(context, toId, data)
        }
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit().remove("hash").apply()
        return ImportResult(changed, conflicts)
    }

    private fun signature(section: String, item: JSONObject): String? {
        val fields = SIGNATURE[section] ?: return null
        return fields.joinToString("\u0001") { item.optString(it).trim().uppercase(Locale.ROOT) }
    }

    private fun photoIdOf(section: String, item: JSONObject): String? = when (section) {
        "catalogo" -> item.optString("id").takeIf { it.isNotBlank() }
        "papelera" -> if (sectionOf(item.optString("section")) == "catalogo") item.optString("productId").takeIf { it.isNotBlank() } else null
        else -> null
    }

    private fun newImportId(old: String): String =
        old.substringBefore('-').ifBlank { "imp" } + "-imp-" + UUID.randomUUID().toString().take(8)

    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")
}
