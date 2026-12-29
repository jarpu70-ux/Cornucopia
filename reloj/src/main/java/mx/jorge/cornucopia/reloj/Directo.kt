package mx.jorge.cornucopia.reloj

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import mx.jorge.cornucopia.DirectLabels
import mx.jorge.cornucopia.LabelParams
import mx.jorge.cornucopia.PrintSession
import mx.jorge.cornucopia.PrintSettings
import mx.jorge.cornucopia.PrinterLink
import mx.jorge.cornucopia.PrinterStatusStore
import mx.jorge.cornucopia.Recipes
import mx.jorge.cornucopia.Symbology
import org.json.JSONObject
import mx.jorge.cornucopia.BarcodeKind as MotorKind

/**
 * 1.2: el reloj imprime directo con la NIIMBOT, con el mismo motor del teléfono (dibujo,
 * recetas y protocolo). Las recetas, la impresora y el rollo llegan del teléfono.
 *
 * Si no encuentra la impresora antes de imprimir la primera etiqueta (apagada, lejos u
 * ocupada con el teléfono), ImprimirActivity lo manda por el teléfono como antes. Nunca se
 * reintenta una impresión a medias, para no duplicar etiquetas.
 */
object Directo {
    private const val PREFS = "reloj_ajustes"
    private const val KEY_ON = "directo"
    /** Stop del CODE 128 = 2331112: 4 barras y 3 espacios (igual que el teléfono). */
    private const val CODE128_STOP_ELEMENTS = 7

    /** Un solo trabajo a la vez y que no se corte si se cierra la pantalla. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun activo(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

    fun setActivo(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
    }

    val PERMISOS: Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun tienePermisos(context: Context): Boolean =
        PERMISOS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** ¿Ya llegaron del teléfono la impresora y las recetas? */
    fun listo(context: Context): Boolean =
        context.getSharedPreferences("cornucopia_print", Context.MODE_PRIVATE).contains("printer")

    fun impresora(context: Context): String = PrintSettings.printer(context).name

    // ------------------------------------------------------------------ qué imprimir

    class Trabajo(
        val nombre: String,
        val spec: DirectLabels.Spec,
        val densidades: IntArray,
        /** Para el mosaico (PNG) y para avisarle al teléfono. */
        val payload: String,
        val display: String,
        val kind: BarcodeKind,
    )

    private fun motorKind(kind: BarcodeKind): MotorKind = MotorKind.valueOf(kind.name)

    private fun densidades(patron: IntArray, copias: Int) = IntArray(copias * patron.size) { patron[it % patron.size] }

    fun catalogo(p: Producto, patron: IntArray, copias: Int): Trabajo {
        val kind = Codigo.kind(p.kind)
        val spec = DirectLabels.forBarcode(p.payload, p.payload, motorKind(kind), false, false, false)
        return Trabajo(Catalogo.nombre(p), spec, densidades(patron, copias), p.payload, p.payload, kind)
    }

    /** Mismas banderas que el teléfono: T1 START B, T1.2 su patrón, T1.3 y T3 el original. */
    fun seccion(p: ProductoT, patron: IntArray, copias: Int): Trabajo {
        val c = Secciones.calcular(p)
        val t12 = p.seccion == "T1.2"
        val original = p.seccion == "T1.3" || p.seccion == "T3"
        val startB = p.seccion == "T1"
        val spec = DirectLabels.forBarcode(c.payload, c.display, motorKind(c.kind), t12, original, startB)
        return Trabajo(p.name.trim().ifEmpty { "SIN NOMBRE" }.uppercase(), spec, densidades(patron, copias),
            c.payload, c.display, c.kind)
    }

    /** La última del teléfono (necesita el código completo: Cornucopia 1.31 o más nueva). */
    fun repetir(u: Ultima.Info, patron: IntArray, copias: Int): Trabajo? {
        if (u.payload.isEmpty() || u.tipo.isEmpty()) return null
        val kind = Codigo.kind(u.tipo)
        val spec = DirectLabels.forBarcode(u.payload, u.codigo.ifEmpty { u.payload }, motorKind(kind),
            u.banderas.contains("t12"), u.banderas.contains("original"), u.banderas.contains("startB"))
        return Trabajo(u.nombre.ifBlank { u.codigo }.uppercase(), spec, densidades(patron, copias), u.payload,
            u.codigo.ifEmpty { u.payload }, kind)
    }

    /** La misma etiqueta que arma el botón IMPRIMIR del teléfono (DirectPrinter.params). */
    fun params(context: Context, spec: DirectLabels.Spec, id: Int, density: Int): LabelParams {
        val base = LabelParams(
            id = id,
            payload = spec.text,
            density = density,
            barsLengthMm = spec.lengthMm,
            barsHeightMm = spec.heightMm,
            reductionMm = 0.0,
            dither = true,
            showNumber = true,
            numberHeightMm = 1.0,
            showParams = false,
            widths = spec.widths,
            text = spec.text,
            crispTailElements = if (spec.code128) CODE128_STOP_ELEMENTS else 0,
            protectSpaces = spec.code128,
            symbology = if (spec.code128) Symbology.CODE128 else Symbology.EAN,
            autoRecipe = true,
        )
        return Recipes.applyTo(context, base, PrintSettings.printer(context), PrintSettings.effectiveLabelMm(context))
    }

    // ------------------------------------------------------------------ imprimir

    class Resultado(
        val impresas: Int,
        val total: Int,
        val error: Throwable?,
        /** true = no se imprimió nada porque no se pudo conectar: conviene mandarlo por el teléfono. */
        val porTelefono: Boolean,
    ) {
        val mensaje: String get() = error?.let { PrintSession.friendlyMessage(it).uppercase() } ?: ""
    }

    suspend fun imprimir(context: Context, trabajo: Trabajo, avisos: (String) -> Unit): Resultado {
        // En el reloj no se deja la conexión abierta: suelta la impresora para el teléfono.
        PrinterLink.keepAliveMs = 0
        val app = context.applicationContext
        val labels = trabajo.densidades.mapIndexed { i, d -> params(app, trabajo.spec, i + 1, d) }
        var printed = 0
        return try {
            PrintSession(app, scope).printAll(labels, object : PrintSession.Listener {
                override fun onStatus(message: String) = avisos(corto(message))
                override fun onPrinted(params: LabelParams) { printed++ }
            })
            Resultado(printed, labels.size, null, false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Resultado(printed, labels.size, e, printed == 0 && deConexion(e))
        }
    }

    /** Errores de antes de conectar (no la encontró, Bluetooth, permiso): se puede intentar por el teléfono. */
    fun deConexion(e: Throwable): Boolean {
        val m = (e.message.orEmpty() + " " + e.cause?.message.orEmpty()).lowercase()
        return listOf("no niimbot printer", "ble scan", "ble connect", "could be reached", "bluetooth",
            "permission", "security").any { m.contains(it) } || e is SecurityException
    }

    /** "Imprimiendo 1 de 2: …" -> "IMPRIMIENDO 1 DE 2" (pantalla chica). */
    fun corto(message: String): String {
        val upper = message.uppercase()
        return when {
            upper.startsWith("IMPRIMIENDO") -> upper.substringBefore(":").trim()
            upper.startsWith("CONECTADA") || upper.startsWith("CONEXIÓN ABIERTA") -> "IMPRESORA CONECTADA"
            upper.startsWith("CONECTANDO") -> "BUSCANDO LA IMPRESORA…"
            else -> upper
        }
    }

    fun quedan(context: Context): Int = PrinterStatusStore.remaining(context)

    // ------------------------------------------------------------------ ajustes del teléfono

    /** Escribe en el reloj las preferencias del motor tal como están en el teléfono. */
    fun aplicarAjustes(context: Context, json: String) {
        val root = JSONObject(json)
        for (name in root.keys()) {
            val values = root.optJSONObject(name) ?: continue
            val edit = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            for (key in values.keys()) {
                val e = values.optJSONObject(key) ?: continue
                when (e.optString("t")) {
                    "s" -> edit.putString(key, e.optString("v"))
                    "i" -> edit.putInt(key, e.optInt("v"))
                    "l" -> edit.putLong(key, e.optLong("v"))
                    "f" -> edit.putFloat(key, e.optDouble("v").toFloat())
                    "b" -> edit.putBoolean(key, e.optBoolean("v"))
                    "set" -> {
                        val arr = e.optJSONArray("v")
                        edit.putStringSet(key, (0 until (arr?.length() ?: 0)).map { arr!!.optString(it) }.toSet())
                    }
                }
            }
            edit.commit()
        }
    }
}
