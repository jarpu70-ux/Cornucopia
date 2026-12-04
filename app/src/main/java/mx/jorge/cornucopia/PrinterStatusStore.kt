package mx.jorge.cornucopia

import android.content.Context
import com.muse.niimbot.NiimbotPrinter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Último estado conocido de la impresora: batería y etiquetas restantes del rollo.
 *
 * Se actualiza cada vez que Cornucopia se conecta (al imprimir o con ACTUALIZAR) y se
 * muestra en la pantalla principal sin tener que volver a conectar.
 *
 * - Batería: el dato de GetInfo. En estas impresoras suele venir como nivel 1–4
 *   (se muestra como 25/50/75/100 %); si llega un número mayor se toma como %.
 * - Rollo: chip RFID de los rollos originales NIIMBOT (total y usadas). Un rollo sin
 *   chip, o que no se pudo leer, se muestra como "sin dato".
 */
object PrinterStatusStore {
    private const val PREFS = "cornucopia_printer_status"

    /**
     * Lee batería y rollo con una impresora ya conectada y lo guarda. No lanza errores.
     * Devuelve el largo de etiqueta detectado por el chip (o null) y lo guarda en
     * [PrintSettings] para el modo AUTO.
     */
    suspend fun refresh(context: Context, printer: NiimbotPrinter, profile: PrinterProfile, battery: Int): Int? {
        val rfid = runCatching { printer.readRfid() }.getOrNull()
        val detected = RollDetector.labelLengthMm(context, rfid)
        // Rollo no reconocido: se olvida la detección anterior y se usa 50 mm (el rollo
        // habitual), para no recortar un 14×50 con el largo de un 12×40 anterior.
        PrintSettings.setDetectedLabelMm(context, detected)
        val edit = prefs(context).edit()
            .putString("printer", profile.displayName)
            .putInt("battery", battery)
            .putLong("time", System.currentTimeMillis())
        if (rfid != null && rfid.totalLabels > 0) {
            edit.putInt("total", rfid.totalLabels).putInt("used", rfid.usedLabels)
        } else {
            edit.remove("total").remove("used")
        }
        // Lo que trae el chip, para reconocer rollos nuevos.
        if (rfid != null) {
            edit.putString("chip", "${rfid.barcode} · ${rfid.totalLabels} · tipo ${rfid.type}")
            edit.putString("barcode", rfid.barcode)
        } else {
            edit.putString("chip", "sin chip")
            edit.remove("barcode")
        }
        if (detected != null) edit.putInt("detected", detected) else edit.remove("detected")
        edit.apply()
        return detected
    }

    @JvmStatic
    fun hasData(context: Context): Boolean = prefs(context).contains("time")

    /** true si el último rollo leído tiene chip (se puede enseñar su tamaño). */
    @JvmStatic
    fun canTeachRoll(context: Context): Boolean = !prefs(context).getString("barcode", null).isNullOrBlank()

    /** true si el último rollo leído se reconoció. */
    @JvmStatic
    fun rollRecognized(context: Context): Boolean = prefs(context).contains("detected")

    /** Enseña el tamaño del rollo puesto: lo recuerda por su código de chip y lo usa ya. */
    @JvmStatic
    fun teachRoll(context: Context, mm: Int) {
        val barcode = prefs(context).getString("barcode", null) ?: return
        RollDetector.learn(context, barcode, mm)
        prefs(context).edit().putInt("detected", mm).apply()
        PrintSettings.setDetectedLabelMm(context, mm)
    }

    /** Texto para la pantalla principal (en mayúsculas). */
    @JvmStatic
    fun describe(context: Context): String {
        val p = prefs(context)
        if (!p.contains("time")) return "IMPRESORA: SIN DATOS.\nTOCA ACTUALIZAR CON LA IMPRESORA ENCENDIDA."
        val name = p.getString("printer", "NIIMBOT").orEmpty().uppercase(Locale.ROOT)
        val battery = batteryText(p.getInt("battery", -1))
        val roll = if (p.contains("total")) {
            val total = p.getInt("total", 0)
            val used = p.getInt("used", 0)
            val remaining = (total - used).coerceAtLeast(0)
            "ROLLO: $remaining DE $total ETIQUETAS"
        } else {
            "ROLLO: SIN DATO"
        }
        val time = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(p.getLong("time", 0)))
        val mode = PrintSettings.labelMode(context)
        val label = if (mode != PrintSettings.LABEL_AUTO) "ETIQUETA: $mode MM (FIJA)"
            else if (p.contains("detected")) "ETIQUETA: ${p.getInt("detected", 50)} MM (DETECTADA)"
            else "ETIQUETA: ${PrintSettings.effectiveLabelMm(context)} MM (NO SE RECONOCIÓ EL ROLLO)"
        val chip = p.getString("chip", null)?.let { "\nCHIP: ${it.uppercase(Locale.ROOT)}" } ?: ""
        return "$name\nBATERÍA: $battery · $roll\n$label$chip\nACTUALIZADO: $time"
    }

    /** Aviso de rollo por acabarse: menos de este número de etiquetas. */
    const val LOW_ROLL = 15

    /** Etiquetas restantes, o -1 si no hay dato. */
    @JvmStatic
    fun remaining(context: Context): Int {
        val p = prefs(context)
        if (!p.contains("total")) return -1
        return (p.getInt("total", 0) - p.getInt("used", 0)).coerceAtLeast(0)
    }

    @JvmStatic
    fun rollIsLow(context: Context): Boolean = remaining(context).let { it in 0 until LOW_ROLL }

    @JvmStatic
    fun batteryShort(context: Context): String = batteryText(prefs(context).getInt("battery", -1))
        .replace(" ", "").replace("SINDATO", "—")

    /** Una línea: "D11_H · 🔋 75% · 🏷 96/150 · 50 MM" */
    @JvmStatic
    fun compactLine(context: Context): String {
        val p = prefs(context)
        if (!p.contains("time")) return "SIN DATOS DE LA IMPRESORA"
        val name = p.getString("printer", "NIIMBOT").orEmpty().removePrefix("NIIMBOT ").uppercase(Locale.ROOT)
        val roll = if (p.contains("total")) "${remaining(context)}/${p.getInt("total", 0)}" else "—"
        val mm = PrintSettings.effectiveLabelMm(context)
        val mark = when {
            PrintSettings.labelMode(context) != PrintSettings.LABEL_AUTO -> " FIJA"
            p.contains("detected") -> ""
            else -> " ?"
        }
        return "$name · 🔋 ${batteryShort(context)} · 🏷 $roll · $mm MM$mark"
    }

    @JvmStatic
    fun updatedText(context: Context): String {
        val p = prefs(context)
        if (!p.contains("time")) return ""
        return "ACTUALIZADO " + SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(p.getLong("time", 0)))
    }

    /** 0..1 del rollo restante, o -1 si no hay dato. */
    @JvmStatic
    fun rollFraction(context: Context): Double {
        val p = prefs(context)
        if (!p.contains("total")) return -1.0
        val total = p.getInt("total", 0)
        if (total <= 0) return -1.0
        return ((total - p.getInt("used", 0)).coerceAtLeast(0)).toDouble() / total
    }

    private fun batteryText(value: Int): String = when {
        value < 0 -> "SIN DATO"
        value <= 4 -> "${value * 25} %"
        value <= 100 -> "$value %"
        else -> "SIN DATO"
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
