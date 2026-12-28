package mx.jorge.cornucopia.reloj

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipInputStream

/** Un producto del Catálogo de Cornucopia (copia que manda el teléfono). */
data class Producto(
    val id: String,
    val name: String,
    val payload: String,
    val kind: String,
    val weight: String,
    val price: String,
    val foto: Boolean,
)

/**
 * Copia del Catálogo en el reloj: carpeta "catalogo" con catalogo.json y fotos/<id>.jpg.
 * Se reemplaza completa cada vez que llega un paquete nuevo del teléfono.
 */
object Catalogo {
    private const val DIR = "catalogo"

    class Copia(val productos: List<Producto>, val impresora: String, val hash: String) {
        val vacia: Boolean get() = productos.isEmpty()
    }

    private val EMPTY = Copia(emptyList(), "", "")
    @Volatile private var cache: Copia? = null
    @Volatile private var cacheStamp = 0L
    private val listeners = CopyOnWriteArrayList<Runnable>()
    private val main = Handler(Looper.getMainLooper())
    private val thumbs = LruCache<String, Bitmap>(80)

    fun dir(context: Context) = File(context.filesDir, DIR)
    private fun json(context: Context) = File(dir(context), "catalogo.json")

    fun copia(context: Context): Copia {
        val file = json(context)
        val stamp = if (file.exists()) file.lastModified() + file.length() else 0L
        cache?.let { if (stamp == cacheStamp) return it }
        val loaded = if (file.exists()) runCatching { parse(file.readText()) }.getOrDefault(EMPTY) else EMPTY
        cache = loaded
        cacheStamp = stamp
        return loaded
    }

    fun find(context: Context, id: String?): Producto? = id?.let { wanted -> copia(context).productos.firstOrNull { it.id == wanted } }

    fun parse(text: String): Copia {
        val root = JSONObject(text)
        val arr = root.optJSONArray("productos")
        val out = ArrayList<Producto>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            out.add(Producto(id, o.optString("name"), o.optString("payload"), o.optString("kind", "CODE128"),
                o.optString("weight"), o.optString("price"), o.optBoolean("foto", false)))
        }
        return Copia(out, root.optString("impresora"), root.optString("hash"))
    }

    /** Instala el paquete ZIP del teléfono. Si viene dañado, se conserva la copia anterior. */
    fun install(context: Context, zip: InputStream): Copia {
        val target = dir(context)
        val temp = File(context.filesDir, "$DIR-nuevo").apply { deleteRecursively(); mkdirs() }
        val base = temp.canonicalPath + File.separator
        ZipInputStream(zip).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val out = File(temp, entry.name)
                // Nunca fuera de la carpeta nueva.
                if (!out.canonicalPath.startsWith(base)) continue
                if (entry.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                out.outputStream().use { input.copyTo(it) }
            }
        }
        val parsed = parse(File(temp, "catalogo.json").readText())
        val old = File(context.filesDir, "$DIR-viejo").apply { deleteRecursively() }
        if (target.exists()) target.renameTo(old)
        if (!temp.renameTo(target)) {
            old.renameTo(target)
            throw IllegalStateException("No se pudo guardar el catálogo.")
        }
        old.deleteRecursively()
        cache = null
        thumbs.evictAll()
        notifyChanged()
        return parsed
    }

    fun fotoFile(context: Context, p: Producto) = File(dir(context), "fotos/" + safe(p.id) + ".jpg")

    fun safe(id: String): String = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    fun foto(context: Context, p: Producto): Bitmap? {
        if (!p.foto) return null
        val file = fotoFile(context, p)
        if (!file.exists()) return null
        thumbs.get(p.id)?.let { return it }
        val bitmap = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() ?: return null
        thumbs.put(p.id, bitmap)
        return bitmap
    }

    // ------------------------------------------------------------------ avisos

    fun addListener(listener: Runnable) { listeners.add(listener) }
    fun removeListener(listener: Runnable) { listeners.remove(listener) }
    /** Pruebas: olvida las pantallas que quedaron abiertas. */
    fun clearListeners() { listeners.clear() }
    fun notifyChanged() {
        for (l in listeners) main.post(l)
    }

    // ------------------------------------------------------------------ orden y búsqueda (igual que en el teléfono)

    /** Peso de menor a mayor; los que no tienen peso van al principio. */
    fun ordenados(items: List<Producto>): List<Producto> =
        items.withIndex().sortedWith(compareBy<IndexedValue<Producto>> {
            if (Search.parseNumber(it.value.weight) == null) 0 else 1
        }.thenBy { Search.parseNumber(it.value.weight) ?: 0.0 }.thenBy { it.index }).map { it.value }

    /** Vacía: todos. Número: por peso (± 20) y nombre. Texto: todas las palabras en nombre o código. */
    fun buscar(items: List<Producto>, query: String?): List<Producto> {
        if (Search.normalize(query).isEmpty()) return ordenados(items)
        val numeric = Search.parseNumber(query) != null
        val byWeight = ArrayList<Producto>()
        val byName = ArrayList<Producto>()
        for (item in items) {
            if (numeric && Search.weightDiff(query, item.weight) != null) byWeight.add(item)
            else if (Search.matchesText(query, item.name, item.payload)) byName.add(item)
        }
        byWeight.sortBy { Math.abs(Search.weightDiff(query, it.weight) ?: 0.0) }
        return byWeight + byName
    }

    fun nombre(p: Producto): String = p.name.trim().ifEmpty { "SIN NOMBRE" }.uppercase()

    /** "0.264 KG · ~$24", "-" si no tiene peso. */
    fun detalles(p: Producto): String {
        val weight = if (p.weight.trim().isEmpty()) "-" else p.weight.trim() + " KG"
        return if (p.price.trim().isEmpty()) weight else "$weight · ~$" + p.price.trim()
    }
}

/** Última etiqueta impresa en el teléfono (para REPETIR y el mosaico). */
object Ultima {
    class Info(
        val nombre: String,
        val codigo: String,
        val copias: Int,
        val impresora: String,
        val quedan: Int,
        val hora: Long,
    ) {
        val hay: Boolean get() = codigo.isNotEmpty()
    }

    private fun json(context: Context) = File(context.filesDir, "ultima.json")
    fun imageFile(context: Context) = File(context.filesDir, "ultima.png")

    fun load(context: Context): Info? {
        val file = json(context)
        if (!file.exists()) return null
        return runCatching {
            val o = JSONObject(file.readText())
            Info(o.optString("nombre"), o.optString("codigo"), o.optInt("copias", 1).coerceAtLeast(1),
                o.optString("impresora"), o.optInt("quedan", -1), o.optLong("hora"))
        }.getOrNull()
    }

    fun save(context: Context, info: Info, png: ByteArray?) {
        val o = JSONObject().put("nombre", info.nombre).put("codigo", info.codigo).put("copias", info.copias)
            .put("impresora", info.impresora).put("quedan", info.quedan).put("hora", info.hora)
        val image = imageFile(context)
        if (png != null && png.isNotEmpty()) image.writeBytes(png) else image.delete()
        json(context).writeText(o.toString())
        Catalogo.notifyChanged()
    }

    fun image(context: Context): Bitmap? = imageFile(context).takeIf { it.exists() }?.let {
        runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull()
    }

    /** "D11_H" de la última impresión o, si no hay, la impresora que mandó el teléfono. */
    fun impresora(context: Context): String =
        load(context)?.impresora?.takeIf { it.isNotEmpty() } ?: Catalogo.copia(context).impresora
}
