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
 * Cada producto guarda los mismos campos que usa la app (nombre, código, peso, etc.).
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

    /** Campos obligatorios por sección, con su valor por defecto. */
    private val REQUIRED = mapOf(
        "t1" to linkedMapOf("name" to "", "code" to "", "price" to "", "weight" to ""),
        "t12" to linkedMapOf("name" to "", "first" to "", "second" to "", "third" to "", "measure" to "", "suffix" to ""),
        "t2" to linkedMapOf("name" to "", "quantity" to "", "unitPrice" to "", "productCode" to ""),
        "t3" to linkedMapOf("name" to "", "code" to "", "price" to "", "weight" to ""),
        "t13" to linkedMapOf("name" to "", "code" to "", "price" to "", "weight" to ""),
        "catalogo" to linkedMapOf("name" to "", "payload" to "", "kind" to "CODE128", "weight" to ""),
        "papelera" to linkedMapOf("section" to "", "productId" to "", "name" to ""),
    )

    private const val STATE_PREFS = "cornucopia_backup"
    const val AUTO_FOLDER = "Download/Cornucopia"

    // ------------------------------------------------------------------ exportar

    @JvmStatic
    fun export(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(CATALOG_PREFS, Context.MODE_PRIVATE)
        val sections = JSONObject()
        SECTIONS.forEach { (name, key) ->
            sections.put(name, runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray()))
        }
        return JSONObject()
            .put("formato", FORMAT)
            .put("app", "Cornucopia " + appVersion(context))
            .put("fecha", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
            .put("secciones", sections)
    }

    @JvmStatic
    fun exportText(context: Context): String = export(context).toString(2)

    @JvmStatic
    fun suggestedFileName(): String =
        "cornucopia-respaldo-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json"

    /** Escribe el respaldo en un archivo que eligió el usuario (Drive, Descargas, etc.). */
    @JvmStatic
    fun writeTo(context: Context, uri: Uri) {
        context.contentResolver.openOutputStream(uri, "wt")?.use {
            it.write(exportText(context).toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("No se pudo abrir el archivo.")
    }

    /**
     * Respaldo automático en Descargas/Cornucopia: un archivo por día, que se actualiza
     * solo si el catálogo cambió. Sobrevive aunque se desinstale la app. No lanza errores.
     */
    @JvmStatic
    fun autoBackup(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val state = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            val sections = export(context).getJSONObject("secciones").toString()
            val hash = sections.hashCode()
            if (state.getInt("hash", 0) == hash && state.contains("hash")) return
            val text = exportText(context).toByteArray(Charsets.UTF_8)
            val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            val name = "cornucopia-auto-$day.json"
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
            resolver.openOutputStream(target, "wt")?.use { it.write(text) }
            state.edit().putInt("hash", hash).putLong("time", System.currentTimeMillis())
                .putString("file", name).apply()
        }
    }

    /** "Último respaldo automático: …" para la pantalla de respaldo. */
    @JvmStatic
    fun lastAutoBackupText(context: Context): String {
        val state = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        if (!state.contains("time")) return "AÚN NO HAY RESPALDO AUTOMÁTICO."
        val time = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(state.getLong("time", 0)))
        return "ÚLTIMO RESPALDO AUTOMÁTICO: $time\nDESCARGAS/CORNUCOPIA/${state.getString("file", "")}"
    }

    // ------------------------------------------------------------------ importar

    /** Respaldo leído y listo para importar. */
    class Parsed(val sections: Map<String, JSONArray>, val format: Int, val app: String, val date: String) {
        fun count(name: String) = sections[name]?.length() ?: 0
        fun summary(): String =
            "T1: ${count("t1")} · T1.2: ${count("t12")} · T1.3: ${count("t13")} · T2: ${count("t2")} · T3: ${count("t3")}\n" +
                "CATÁLOGO: ${count("catalogo")} · PAPELERA: ${count("papelera")}\n" +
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
            ?: throw IllegalArgumentException("El archivo no es un respaldo de Cornucopia.")
        // Solo las secciones que trae el archivo: un respaldo viejo (sin T3) no borra el T3 actual.
        val sections = SECTIONS.keys.filter { raw.has(it) }
            .associateWith { name -> normalize(name, raw.optJSONArray(name) ?: JSONArray()) }
        return Parsed(sections, json.optInt("formato", 0), json.optString("app", "?"), json.optString("fecha", "?"))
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
     * Importa. [replace] = true deja el catálogo igual al respaldo; false agrega solo lo
     * que falte (no duplica ids ni, en el catálogo, códigos ya existentes).
     * Antes de cambiar nada guarda un respaldo automático de lo que había.
     * Devuelve cuántos productos se agregaron o reemplazaron.
     */
    @JvmStatic
    fun importBackup(context: Context, parsed: Parsed, replace: Boolean): Int {
        // Respaldo de seguridad de lo actual (se fuerza aunque no haya cambios).
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit().remove("hash").apply()
        autoBackup(context)

        val prefs = context.getSharedPreferences(CATALOG_PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        var changed = 0
        SECTIONS.forEach { (name, key) ->
            val incoming = parsed.sections[name] ?: return@forEach
            if (replace) {
                edit.putString(key, incoming.toString())
                changed += incoming.length()
            } else {
                val current = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray())
                val idKey = if (name == "papelera") "trashId" else "id"
                val ids = HashSet<String>()
                val payloads = HashSet<String>()
                for (i in 0 until current.length()) current.optJSONObject(i)?.let {
                    ids.add(it.optString(idKey)); payloads.add(it.optString("payload"))
                }
                for (i in 0 until incoming.length()) {
                    val item = incoming.getJSONObject(i)
                    if (item.optString(idKey) in ids) continue
                    if (name == "catalogo" && item.optString("payload") in payloads) continue
                    current.put(item); changed++
                }
                edit.putString(key, current.toString())
            }
        }
        edit.apply()
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit().remove("hash").apply()
        return changed
    }

    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")
}
