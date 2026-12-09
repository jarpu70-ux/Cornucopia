package mx.jorge.cornucopia.ajuste

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.muse.niimbot.NiimbotException
import com.muse.niimbot.NiimbotPrinter
import com.muse.niimbot.NiimbotPrinterConnector
import com.muse.niimbot.Opcodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ajuste: app mínima para re-acomodar el rollo (D11_H o D110_M) después de cortar,
 * sin tocar Cornucopia.
 *
 * - CALIBRAR AVANCE DEL ROLLO (0.3): CalibrateHeight (0x59 → 0x69), el botón
 *   "Calibración de avance de papel" de la app NIIMBOT; el dato es el tipo de papel.
 * - AJUSTAR POSICIÓN: LabelPositioningCalibration (0x8E). EXPERIMENTAL: en otros
 *   modelos avanza unos 15 cm ("Calibrate Label Offset").
 * - ETIQUETA EN BLANCO: imprime una etiqueta vacía; la impresora avanza hasta el
 *   siguiente hueco entre etiquetas. Seguro, pero gasta una etiqueta.
 */
class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var connectedD11H = false
    private var job: Job? = null
    private var pending: (() -> Unit)? = null

    private lateinit var valueField: EditText
    private lateinit var feedField: EditText
    private lateinit var statusText: TextView
    private lateinit var logText: TextView
    private val buttons = ArrayList<Button>()
    private val logLines = ArrayList<String>()

    private val cream = Color.parseColor("#F6EEDF")
    private val ink = Color.parseColor("#3A2415")
    private val orange = Color.parseColor("#E8711F")
    private val brown = Color.parseColor("#5B3A21")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun buildUi(): ScrollView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }
        root.addView(TextView(this).apply {
            text = "AJUSTE"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = .08f
            setTextColor(ink)
            gravity = Gravity.CENTER_HORIZONTAL
        })
        root.addView(text(
            "ÚSALA DESPUÉS DE CORTAR, ANTES DE IMPRIMIR LA SIGUIENTE TANDA. " +
                "DESCONECTA LA IMPRESORA DE NIIMBOT Y DE CORNUCOPIA ANTES DE USARLA."
        ).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(6), 0, dp(18)) })

        root.addView(label("PRUEBAS 0.4: REPETIR EL AJUSTE QUE HACE AL CERRAR LA TAPA (SIN GASTAR ETIQUETAS)"))
        root.addView(button("A · TRABAJO VACÍO", orange) { withPermission { emptyJob() } })
        root.addView(text("INICIA Y TERMINA UNA IMPRESIÓN SIN PÁGINAS. AL TERMINAR UN TRABAJO, LA IMPRESORA SACA Y REGRESA EL PAPEL: " +
            "PUEDE QUE LO REGRESE HASTA EL HUECO.").apply { textSize = 12f; setPadding(0, 0, 0, dp(8)) })
        root.addView(button("B · CAMBIAR TIPO DE PAPEL (5 → 1)", orange) { withPermission { labelTypeCycle() } })
        root.addView(text("CAMBIA A PAPEL TRANSPARENTE Y REGRESA A ETIQUETAS CON HUECO; AL CAMBIAR EL TIPO LA IMPRESORA PODRÍA VOLVER A BUSCAR EL HUECO.").apply {
            textSize = 12f; setPadding(0, 0, 0, dp(20))
        })

        root.addView(button("CALIBRAR AVANCE DEL ROLLO", orange) { withPermission { calibrateFeed() } })
        root.addView(text("NUEVO, PARA LA D11_H: ES EL MISMO COMANDO QUE «CALIBRACIÓN DE AVANCE DE PAPEL» DE LA APP NIIMBOT (0x59). " +
            "PUEDE AVANZAR UNA O VARIAS ETIQUETAS HASTA ENCONTRAR EL HUECO.").apply {
            textSize = 12f; setPadding(0, 0, 0, dp(8))
        })
        root.addView(label("TIPO DE PAPEL (1 = ETIQUETAS CON HUECO)"))
        feedField = numberField("1")
        root.addView(feedField, LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(button("AJUSTAR POSICIÓN (0x8E)", Color.parseColor("#B85A1C")) { withPermission { calibrate() } }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(20)
        })
        root.addView(text("EXPERIMENTAL: «CALIBRAR POSICIÓN DE LA ETIQUETA». EN OTROS MODELOS AVANZA UNOS 15 CM DE PAPEL.").apply {
            textSize = 12f; setPadding(0, 0, 0, dp(8))
        })
        root.addView(label("VALOR DEL COMANDO (EXPERIMENTAL)"))
        valueField = numberField("1")
        root.addView(valueField, LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(button("ETIQUETA EN BLANCO", brown) { withPermission { blankLabel() } }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(20)
        })
        root.addView(text("SEGURO: AVANZA UNA ETIQUETA COMPLETA HASTA EL SIGUIENTE HUECO. GASTA UNA ETIQUETA.").apply {
            textSize = 12f
        })

        statusText = text("LISTA.").apply { setPadding(0, dp(18), 0, dp(8)); typeface = Typeface.DEFAULT_BOLD }
        root.addView(statusText)

        root.addView(label("REGISTRO (MANTÉN PRESIONADO PARA COPIAR)"))
        logText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(ink)
            setTextIsSelectable(true)
            background = rounded(Color.WHITE, Color.parseColor("#CDB592"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            text = "—"
        }
        root.addView(logText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        return ScrollView(this).apply {
            setBackgroundColor(cream)
            addView(root)
        }
    }

    // ------------------------------------------------------------------ acciones

    /** A: PrintStart → PrintEnd sin páginas. */
    private fun emptyJob() {
        run("PROBANDO TRABAJO VACÍO…") { printer ->
            log("SetLabelType (0x23) 1")
            logReply(printer.command(Opcodes.SET_LABEL_TYPE, byteArrayOf(1), Opcodes.R_SET_LABEL, 5_000L))
            log("PrintStart (0x01)")
            logReply(printer.command(Opcodes.PRINT_START, byteArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0), Opcodes.R_PRINT_START, 5_000L))
            log("PrintEnd (0xF3)")
            logReply(printer.command(Opcodes.PRINT_END, byteArrayOf(1), Opcodes.R_PRINT_END, 20_000L))
            "LISTO. ¿EL PAPEL SALIÓ Y REGRESÓ? ¿QUEDÓ EN EL HUECO?"
        }
    }

    /** B: tipo de papel 5 (transparente) y de vuelta a 1 (con hueco). */
    private fun labelTypeCycle() {
        run("CAMBIANDO EL TIPO DE PAPEL…") { printer ->
            log("SetLabelType (0x23) 5")
            logReply(printer.command(Opcodes.SET_LABEL_TYPE, byteArrayOf(5), Opcodes.R_SET_LABEL, 10_000L))
            delay(1_500)
            log("SetLabelType (0x23) 1")
            logReply(printer.command(Opcodes.SET_LABEL_TYPE, byteArrayOf(1), Opcodes.R_SET_LABEL, 20_000L))
            "LISTO (QUEDÓ EN ETIQUETAS CON HUECO). ¿EL PAPEL SE MOVIÓ?"
        }
    }

    private fun logReply(reply: NiimbotPrinter.RawReply) {
        log("Respuesta 0x%02X: %s".format(reply.type, reply.hex.ifEmpty { "(sin datos)" }))
    }

    private fun calibrateFeed() {
        val type = feedField.text.toString().trim().toIntOrNull()?.coerceIn(0, 255) ?: 1
        run("CALIBRANDO EL AVANCE DEL ROLLO…") { printer ->
            log("CalibrateHeight (0x59) tipo=$type")
            describe(printer.calibrateRollFeed(type), "LA IMPRESORA ACEPTÓ LA CALIBRACIÓN")
        }
    }

    private fun calibrate() {
        val value = valueField.text.toString().trim().toIntOrNull()?.coerceIn(0, 255) ?: 1
        run("AJUSTANDO LA POSICIÓN…") { printer ->
            log("LabelPositioningCalibration (0x8E) valor=$value")
            describe(
                printer.command(Opcodes.LABEL_POSITIONING_CALIBRATION, byteArrayOf(value.toByte()),
                    Opcodes.R_LABEL_POSITIONING_CALIBRATION),
                "LA IMPRESORA ACEPTÓ EL AJUSTE",
            )
        }
    }

    /** Registra la respuesta cruda y la traduce. */
    private fun describe(reply: NiimbotPrinter.RawReply, accepted: String): String {
        log("Respuesta 0x%02X: %s".format(reply.type, reply.hex.ifEmpty { "(sin datos)" }))
        return when {
            reply.unsupported -> "ESTA IMPRESORA NO RECONOCE EL COMANDO (RESPONDIÓ 0x00)."
            reply.error -> "LA IMPRESORA RESPONDIÓ CON ERROR ${reply.hex}."
            reply.data.firstOrNull()?.toInt() == 1 -> "$accepted. REVISA SI EL PAPEL QUEDÓ EN EL HUECO."
            else -> "RESPUESTA ${reply.hex.ifEmpty { "VACÍA" }}. REVISA SI EL PAPEL QUEDÓ EN EL HUECO."
        }
    }

    private fun blankLabel() {
        run("AVANZANDO UNA ETIQUETA…") { printer ->
            // Etiqueta T14×50 completa, toda en blanco: D110_M 96 × 400, D11_H 144 × 591 puntos.
            val (w, h) = if (connectedD11H) 144 to 591 else 96 to 400
            val blank = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            try {
                printer.printBitmap(blank, density = 1, labelType = 1, copies = 1)
            } finally {
                blank.recycle()
            }
            "LISTO: SE AVANZÓ UNA ETIQUETA."
        }
    }

    private fun run(start: String, action: suspend (NiimbotPrinter) -> String) {
        if (job?.isActive == true) return
        buttons.forEach { it.isEnabled = false }
        status(start)
        job = scope.launch {
            var printer: NiimbotPrinter? = null
            try {
                status("CONECTANDO CON LA IMPRESORA NIIMBOT…")
                val transport = NiimbotPrinterConnector(applicationContext).connect(scope)
                log("Transporte: ${transport.name}")
                val active = NiimbotPrinter(transport, scope) { line ->
                    if (!line.startsWith("TX  ") && !line.startsWith("RX  ")) log(line)
                }
                printer = active
                val info = active.connect()
                if (!info.isD110M && !info.isD11H) throw NiimbotException("La impresora conectada es ${info.modelName}; se requiere una D110_M o D11_H.")
                connectedD11H = info.isD11H
                log("Conectada · batería ${info.battery} · firmware ${info.softVersion}")
                status(start)
                status(action(active))
            } catch (e: Exception) {
                log("Error: ${e.javaClass.simpleName}: ${e.message}")
                status(friendly(e))
            } finally {
                printer?.disconnect()
                buttons.forEach { it.isEnabled = true }
            }
        }
    }

    private fun friendly(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            m.contains("timeout", true) && (m.contains("PrintEnd", true) || m.contains("SetLabelType", true)) ->
                "LA IMPRESORA NO RESPONDIÓ A ESE PASO (VER REGISTRO). REVISA SI SE MOVIÓ EL PAPEL."
            m.contains("timeout", true) && m.contains("CalibrateHeight", true) ->
                "LA IMPRESORA NO RESPONDIÓ A LA CALIBRACIÓN EN 30 SEGUNDOS. REVISA SI AVANZÓ PAPEL Y DÓNDE SE DETUVO."
            m.contains("timeout", true) && m.contains("LabelPositioning", true) ->
                "LA IMPRESORA NO RESPONDIÓ AL AJUSTE DE POSICIÓN. PUEDE QUE ESTE MODELO NO LO SOPORTE."
            m.contains("timeout", true) && m.contains("0x8E", true) ->
                "LA IMPRESORA NO RESPONDIÓ AL AJUSTE. PUEDE QUE ESTE MODELO NO LO SOPORTE: USA ETIQUETA EN BLANCO."
            m.contains("timeout waiting", true) && m.contains("8F", true) ->
                "LA IMPRESORA NO RESPONDIÓ AL AJUSTE. PUEDE QUE ESTE MODELO NO LO SOPORTE: USA ETIQUETA EN BLANCO."
            m.contains("error after", true) ->
                "LA IMPRESORA RESPONDIÓ CON ERROR. PUEDE QUE ESTE MODELO NO LO SOPORTE: USA ETIQUETA EN BLANCO."
            m.contains("No NIIMBOT", true) || m.contains("could be reached", true) ->
                "NO SE ENCONTRÓ LA IMPRESORA. ENCIÉNDELA Y DESCONÉCTALA DE NIIMBOT Y CORNUCOPIA."
            m.contains("Bluetooth is turned off", true) -> "BLUETOOTH ESTÁ APAGADO."
            else -> "NO SE PUDO COMPLETAR: ${m.uppercase()}"
        }
    }

    // ------------------------------------------------------------------ permisos

    private fun permissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun withPermission(action: () -> Unit) {
        val missing = permissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { action(); return }
        pending = action
        requestPermissions(missing.toTypedArray(), REQUEST_BLUETOOTH)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_BLUETOOTH) return
        val action = pending
        pending = null
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) action?.invoke()
        else status("SIN EL PERMISO DE DISPOSITIVOS CERCANOS NO SE PUEDE HABLAR CON LA IMPRESORA.")
    }

    // ------------------------------------------------------------------ vista

    private fun status(message: String) {
        statusText.text = message
    }

    private fun log(line: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        logLines.add("$time $line")
        while (logLines.size > 40) logLines.removeAt(0)
        logText.text = logLines.joinToString("\n")
    }

    private fun numberField(value: String) = EditText(this).apply {
        setText(value)
        inputType = InputType.TYPE_CLASS_NUMBER
        textSize = 16f
        setTextColor(ink)
        background = rounded(Color.WHITE, Color.parseColor("#CDB592"))
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun text(value: String) = TextView(this).apply {
        text = value
        textSize = 14f
        setTextColor(ink)
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#6B4A33"))
        setPadding(0, dp(6), 0, dp(4))
    }

    private fun button(value: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = value
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        background = rounded(color, Color.TRANSPARENT)
        minHeight = dp(56)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(6) }
        buttons.add(this)
    }

    private fun rounded(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(18).toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }

    private fun dp(value: Int) = Math.round(value * resources.displayMetrics.density)

    private companion object {
        const val REQUEST_BLUETOOTH = 41
    }
}
