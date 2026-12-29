package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 3 · CONFIRMAR (cuántas etiquetas) → IMPRIMIENDO → 4 · RESULTADO.
 *
 * El reloj solo manda la orden: imprime el teléfono con su impresora. El mosaico abre esta
 * pantalla con REPETIR (nunca imprime con un solo toque, igual que el widget del teléfono).
 */
class ImprimirActivity : Activity() {
    companion object {
        const val EXTRA_ID = "id"
        /** 1.1: producto de una sección T ("T1", "T1.2", "T1.3", "T2", "T3"). */
        const val EXTRA_SECCION = "seccion"
        /** "repetir" (lo manda el mosaico) = volver a imprimir la última etiqueta. */
        const val EXTRA_ACTION = "accion"
        const val ACTION_REPEAT = "repetir"
        const val MAX_COPIES = 10
        /** Sin ninguna respuesta del teléfono después de mandar la orden. */
        const val NO_REPLY_MS = 25_000L
        /** Sin noticias a media impresión. */
        const val STALL_MS = 120_000L
        const val NO_REPLY = "EL TELÉFONO NO RESPONDIÓ. ABRE CORNUCOPIA EN EL TELÉFONO Y VUELVE A INTENTAR."
        const val REQUEST_BLUETOOTH = 7
    }

    enum class Fase { CONFIRMAR, IMPRIMIENDO, LISTO, ERROR }

    var fase = Fase.CONFIRMAR
        private set
    var copias = 1
        private set
    var pedido = ""
        private set
    private var repetir = false
    private var productId: String? = null
    private var seccion: String? = null
    private var nombre = ""
    /** Densidades de cada etiqueta: [1], [2] o [1, 2] (D1 & 2 = dos etiquetas por copia). */
    var patron = intArrayOf(1)
        private set
    private var sugerida = 1
    private var stopListening: () -> Unit = {}
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { showResult(false, NO_REPLY, null) }
    private var countView: TextView? = null
    private var statusView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repetir = intent.getStringExtra(EXTRA_ACTION) == ACTION_REPEAT
        productId = intent.getStringExtra(EXTRA_ID)
        seccion = intent.getStringExtra(EXTRA_SECCION)
        val copia = Catalogo.copia(this)
        when {
            repetir -> {
                val last = Ultima.load(this)
                nombre = last?.nombre?.ifBlank { last.codigo } ?: ""
                val (p, n) = patronDe(last?.densidades.orEmpty(), last?.copias ?: 1)
                patron = p
                copias = n.coerceIn(1, MAX_COPIES)
                sugerida = patron[0]
            }
            seccion != null -> {
                val p = Catalogo.findT(this, seccion, productId)
                nombre = p?.let { it.name.trim().ifEmpty { "SIN NOMBRE" }.uppercase() + " · " + it.seccion } ?: ""
                val kind = p?.let { runCatching { Secciones.calcular(it).kind }.getOrNull() } ?: BarcodeKind.CODE128
                sugerida = copia.sugerida(kind)
                patron = intArrayOf(sugerida)
            }
            else -> {
                val p = Catalogo.find(this, productId)
                nombre = p?.let { Catalogo.nombre(it) } ?: ""
                sugerida = copia.sugerida(Codigo.kind(p?.kind ?: "CODE128"))
                patron = intArrayOf(sugerida)
            }
        }
        copias = savedInstanceState?.getInt("copias", copias) ?: copias
        savedInstanceState?.getIntArray("patron")?.let { if (it.isNotEmpty()) patron = it }
        showConfirm()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("copias", copias)
        outState.putIntArray("patron", patron)
    }

    /** "1,2,1,2" → ([1, 2], 2 copias); "2,2,2" → ([2], 3); "" → ([1], [copias]). */
    fun patronDe(densidades: String, copiasGuardadas: Int): Pair<IntArray, Int> {
        val list = densidades.split(',').mapNotNull { it.trim().toIntOrNull()?.coerceIn(1, 2) }
        if (list.isEmpty()) return intArrayOf(1) to copiasGuardadas
        if (list.all { it == list[0] }) return intArrayOf(list[0]) to list.size
        if (list.size % 2 == 0 && list.chunked(2).all { it == listOf(1, 2) }) return intArrayOf(1, 2) to list.size / 2
        return intArrayOf(list[0]) to list.size
    }

    private var chips: List<Pair<IntArray, TextView>> = emptyList()

    fun elegirPatron(value: IntArray) {
        patron = value
        for ((p, chip) in chips) pintarChip(chip, p.contentEquals(patron))
    }

    private fun pintarChip(chip: TextView, on: Boolean) {
        chip.setTextColor(if (on) 0xFFFFFFFF.toInt() else Ui.TEXT)
        chip.background = if (on) android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Ui.INDIGO_LIGHT, Ui.INDIGO)
        ).apply { cornerRadius = dp(16).toFloat() } else Ui.rounded(Ui.SECONDARY, dp(16).toFloat())
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopListening()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ pantallas

    private fun frame(content: View, scroll: Boolean = false): View {
        val root: View
        if (scroll) {
            val s = RotaryScrollView(this)
            s.addView(content)
            root = s
        } else {
            val f = FrameLayout(this)
            f.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            root = f
        }
        root.setBackgroundColor(Ui.BG)
        setContentView(root)
        Ui.focusForRotary(root)
        return root
    }

    private fun showConfirm() {
        fase = Fase.CONFIRMAR
        val side = Ui.screenPx(this)
        val content = Ui.column(this)
        content.addView(Ui.clock(this))
        if (nombre.isEmpty()) {
            content.addView(Ui.text(this, if (repetir) "REPETIR" else "IMPRIMIR", 14f, Ui.LAV), Ui.wrap(dp(14)))
            content.addView(Ui.text(this, if (repetir) "AÚN NO HAY IMPRESIONES PARA REPETIR."
                else "ESE PRODUCTO YA NO ESTÁ EN EL CATÁLOGO.", 11f, Ui.MUTED, lines = 4).apply {
                setPadding((side * 0.12f).toInt(), 0, (side * 0.12f).toInt(), 0)
            }, Ui.wrap(dp(8)))
            val done = Ui.button(this, "LISTO", primary = false, sizeSp = 12f)
            done.setOnClickListener { finish() }
            content.addView(done, Ui.wrap(dp(12)))
            frame(content)
            return
        }
        content.addView(Ui.text(this, if (repetir) "REPETIR" else "IMPRIMIR", 13f, Ui.LAV), Ui.wrap(dp(4)))
        content.addView(Ui.text(this, nombre, 11f, Ui.TEXT, lines = 1).apply {
            setPadding((side * 0.12f).toInt(), 0, (side * 0.12f).toInt(), 0)
        }, Ui.wrap(dp(2)))
        content.addView(Ui.text(this, "ETIQUETAS", 8f, Ui.MUTED, lines = 1), Ui.wrap(dp(6)))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val minus = roundButton("−") { changeCopies(-1) }.apply { contentDescription = "MENOS" }
        val plus = roundButton("+") { changeCopies(+1) }.apply { contentDescription = "MÁS" }
        val count = Ui.text(this, copias.toString(), 28f, Ui.TEXT, lines = 1)
        countView = count
        row.addView(minus, LinearLayout.LayoutParams(dp(30), dp(30)))
        row.addView(count, LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(plus, LinearLayout.LayoutParams(dp(30), dp(30)))
        content.addView(row, Ui.wrap(dp(2)))

        // 1.1: densidad, como los botones D1, D2 y D1 & 2 del teléfono.
        content.addView(Ui.text(this, "DENSIDAD", 8f, Ui.MUTED, lines = 1), Ui.wrap(dp(6)))
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val opciones = listOf(intArrayOf(1) to "D1", intArrayOf(2) to "D2", intArrayOf(1, 2) to "D1 & 2")
        chips = opciones.map { (p, label) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                contentDescription = "DENSIDAD $label"
                setOnClickListener { elegirPatron(p) }
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(if (p.size == 2) dp(50) else dp(40), dp(24)).apply {
                marginStart = dp(3); marginEnd = dp(3)
            })
            p to chip
        }
        elegirPatron(patron)
        content.addView(chipRow, Ui.wrap(dp(3)))

        val printer = Ultima.impresora(this).ifEmpty { "IMPRESORA" }
        val via = (if (Directo.activo(this) && Directo.listo(this)) "DIRECTO" else "POR TELÉFONO") + " · $printer"
        val nota = if (repetir) "COMO LA ÚLTIMA · $via" else "SUGERIDA D$sugerida · $via"
        content.addView(Ui.text(this, nota, 7.5f, Ui.MUTED, lines = 1), Ui.wrap(dp(4)))
        val print = Ui.button(this, "IMPRIMIR", sizeSp = 13f)
        print.setOnClickListener { send() }
        content.addView(print, Ui.widthPx(this, (side * 0.46f).toInt(), dp(6)))

        val root = frame(content)
        // El bisel cambia el número de etiquetas.
        root.setOnGenericMotionListener { v, event ->
            val delta = Ui.rotaryDelta(v, event) ?: return@setOnGenericMotionListener false
            if (delta != 0) changeCopies(if (delta > 0) -1 else +1)
            true
        }
    }

    fun changeCopies(by: Int) {
        val next = (copias + by).coerceIn(1, MAX_COPIES)
        if (next == copias) return
        copias = next
        countView?.text = copias.toString()
        countView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun roundButton(sign: String, action: () -> Unit): TextView = TextView(this).apply {
        text = sign
        textSize = 20f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setTextColor(Ui.TEXT)
        gravity = Gravity.CENTER
        includeFontPadding = false
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Ui.SECONDARY)
        }
        elevation = dp(3).toFloat()
        setOnClickListener { action() }
    }

    private fun showProgress(message: String) {
        fase = Fase.IMPRIMIENDO
        val content = Ui.column(this)
        content.addView(Ui.clock(this))
        content.addView(ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Ui.LAV)
        }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { topMargin = dp(16); gravity = Gravity.CENTER_HORIZONTAL })
        content.addView(Ui.text(this, nombre, 11.5f, Ui.TEXT, lines = 2).apply {
            setPadding(dp(26), 0, dp(26), 0)
        }, Ui.wrap(dp(12)))
        val status = Ui.text(this, message, 9.5f, Ui.MUTED, lines = 2).apply { setPadding(dp(26), 0, dp(26), 0) }
        statusView = status
        content.addView(status, Ui.wrap(dp(5)))
        frame(content)
    }

    fun showResult(ok: Boolean, message: String, estado: Enlace.Estado?) {
        handler.removeCallbacks(timeout)
        stopListening()
        stopListening = {}
        fase = if (ok) Fase.LISTO else Fase.ERROR
        val content = Ui.column(this).apply { setPadding(0, 0, 0, dp(30)) }
        content.addView(Ui.clock(this))
        content.addView(ResultIcon(this, ok), LinearLayout.LayoutParams(dp(54), dp(54)).apply {
            topMargin = dp(10); gravity = Gravity.CENTER_HORIZONTAL
        })
        if (ok) {
            val n = estado?.impresas?.takeIf { it > 0 } ?: (copias * patron.size)
            content.addView(Ui.text(this, "IMPRESO", 16f, Ui.TEXT, lines = 1), Ui.wrap(dp(9)))
            content.addView(Ui.text(this, nombre + " · " + (if (n == 1) "1 ETIQUETA" else "$n ETIQUETAS"),
                9.5f, Ui.MUTED, lines = 2).apply { setPadding(dp(24), 0, dp(24), 0) }, Ui.wrap(dp(5)))
            val printer = estado?.impresora.orEmpty()
            val left = estado?.quedan ?: -1
            val line = listOfNotNull(printer.ifEmpty { null }, if (left >= 0) "QUEDAN $left" else null).joinToString(" · ")
            if (line.isNotEmpty()) content.addView(Ui.text(this, line, 9.5f, Ui.MUTED, lines = 1), Ui.wrap(dp(2)))
            val done = Ui.button(this, "LISTO", primary = false, sizeSp = 12f)
            done.setOnClickListener { finish() }
            content.addView(done, Ui.widthPx(this, dp(96), dp(10)))
            frame(content)
            content.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } else {
            content.addView(Ui.text(this, "NO SE IMPRIMIÓ", 14f, Ui.TEXT, lines = 1), Ui.wrap(dp(9)))
            if (estado != null && estado.impresas > 0) {
                content.addView(Ui.text(this, "SALIERON ${estado.impresas} DE ${estado.total}.", 9.5f, Ui.WARN, lines = 1),
                    Ui.wrap(dp(4)))
            }
            content.addView(Ui.text(this, message, 9.5f, Ui.MUTED, bold = true, lines = 6).apply {
                setPadding(dp(26), 0, dp(26), 0)
            }, Ui.wrap(dp(5)))
            val again = Ui.button(this, "REINTENTAR", sizeSp = 12f)
            again.setOnClickListener { showConfirm() }
            content.addView(again, Ui.widthPx(this, dp(118), dp(10)))
            val done = Ui.button(this, "LISTO", primary = false, sizeSp = 12f)
            done.setOnClickListener { finish() }
            content.addView(done, Ui.widthPx(this, dp(96), dp(6)))
            frame(content, scroll = true)
        }
    }

    // ------------------------------------------------------------------ orden

    /** La orden tal como la recibe el teléfono (también para anotar una impresión directa). */
    private fun orden(): JSONObject {
        val orden = JSONObject().put("pedido", pedido).put("copias", copias)
            .put("densidades", org.json.JSONArray().apply { patron.forEach { put(it) } })
        if (!repetir) orden.put("id", productId)
        val s = seccion
        if (!repetir && s != null) {
            orden.put("seccion", s)
            // Los campos tal como se ven en el reloj (con los cambios que aún no confirma el teléfono).
            Catalogo.findT(this, s, productId)?.let { orden.put("campos", JSONObject(it.campos as Map<*, *>)) }
        }
        return orden
    }

    /** 1.2: lo que se imprimiría directo; null = solo se puede por el teléfono. */
    private fun trabajo(): Directo.Trabajo? = runCatching {
        when {
            repetir -> Ultima.load(this)?.let { Directo.repetir(it, patron, copias) }
            seccion != null -> Catalogo.findT(this, seccion, productId)?.let { Directo.seccion(it, patron, copias) }
            else -> Catalogo.find(this, productId)?.let { Directo.catalogo(it, patron, copias) }
        }
    }.getOrNull()

    private fun send() {
        Ui.keepScreenOn(this)
        pedido = Enlace.nuevoPedido()
        val directo = Directo.activo(this) && Directo.listo(this)
        if (directo && !Directo.tienePermisos(this)) {
            requestPermissions(Directo.PERMISOS, REQUEST_BLUETOOTH)
            return
        }
        val t = if (directo) trabajo() else null
        if (t != null) imprimirDirecto(t) else enviarAlTelefono("ENVIANDO AL TELÉFONO…")
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_BLUETOOTH) return
        val t = if (Directo.tienePermisos(this)) trabajo() else null
        if (t != null) imprimirDirecto(t)
        else enviarAlTelefono("SIN PERMISO DE BLUETOOTH · POR EL TELÉFONO…")
    }

    /** 1.2: con la impresora, desde el reloj. Si no la encuentra, por el teléfono. */
    private fun imprimirDirecto(t: Directo.Trabajo) {
        showProgress("BUSCANDO LA IMPRESORA…")
        val app = applicationContext
        val orden = orden()
        Directo.scope.launch {
            val r = Directo.imprimir(app, t) { msg -> if (!isDestroyed) statusView?.text = msg }
            if (r.error == null) {
                // El mosaico del reloj y el registro del teléfono.
                guardarUltima(app, t)
                Enlace.avisarImpreso(app, orden, r.impresas)
            }
            if (isDestroyed || fase != Fase.IMPRIMIENDO) return@launch
            when {
                r.error == null -> showResult(true, "", Enlace.Estado(pedido, "listo", t.nombre, r.impresas, r.total,
                    Directo.impresora(app), Directo.quedan(app)))
                r.porTelefono -> enviarAlTelefono("NO LA ENCONTRÉ DIRECTO · POR EL TELÉFONO…")
                else -> showResult(false, r.mensaje, Enlace.Estado(pedido, "error", r.mensaje, r.impresas, r.total, "", -1))
            }
        }
    }

    private fun guardarUltima(context: Context, t: Directo.Trabajo) {
        val png = runCatching {
            val label = Codigo.label(t.kind, t.payload, 420, t.display)
            java.io.ByteArrayOutputStream().also { label.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                .toByteArray()
        }.getOrNull()
        val previa = if (repetir) Ultima.load(context) else null
        val banderas = previa?.banderas ?: ((if (seccion == "T1.2") "t12," else "") +
            (if (seccion == "T1.3" || seccion == "T3") "original," else "") + (if (seccion == "T1") "startB," else ""))
        Ultima.save(context, Ultima.Info(t.nombre, t.display, t.densidades.size, Directo.impresora(context),
            Directo.quedan(context), System.currentTimeMillis(), t.densidades.joinToString(","), t.payload,
            t.kind.name, banderas), png)
        Datos.actualizarMosaico(context)
    }

    private fun enviarAlTelefono(mensaje: String) {
        if (fase != Fase.IMPRIMIENDO) showProgress(mensaje) else statusView?.text = mensaje
        stopListening()
        stopListening = Enlace.escuchar(this) { onEstado(it) }
        Enlace.enviarOrden(this, if (repetir) Enlace.PATH_REPEAT else Enlace.PATH_PRINT, orden()) { error ->
            if (fase != Fase.IMPRIMIENDO) return@enviarOrden
            if (error != null) showResult(false, error, null)
            else {
                statusView?.text = "ESPERANDO AL TELÉFONO…"
                handler.removeCallbacks(timeout)
                handler.postDelayed(timeout, NO_REPLY_MS)
            }
        }
    }

    fun onEstado(e: Enlace.Estado) {
        if (e.pedido != pedido || fase != Fase.IMPRIMIENDO) return
        when (e.fase) {
            "imprimiendo" -> {
                statusView?.text = e.mensaje.ifEmpty { "IMPRIMIENDO…" }
                handler.removeCallbacks(timeout)
                handler.postDelayed(timeout, STALL_MS)
            }
            "listo" -> showResult(true, "", e)
            "error" -> showResult(false, e.mensaje.ifEmpty { "NO SE PUDO IMPRIMIR." }, e)
        }
    }

    /** Palomita verde o signo de admiración naranja. */
    private class ResultIcon(context: Context, private val ok: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            paint.style = Paint.Style.FILL
            paint.color = if (ok) Ui.OK_BG else Ui.WARN_BG
            canvas.drawOval(0f, 0f, w, h, paint)
            paint.color = if (ok) Ui.OK else Ui.WARN
            paint.strokeWidth = w * 0.1f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            if (ok) {
                paint.style = Paint.Style.STROKE
                val path = Path().apply {
                    moveTo(w * 0.28f, h * 0.52f)
                    lineTo(w * 0.44f, h * 0.68f)
                    lineTo(w * 0.73f, h * 0.36f)
                }
                canvas.drawPath(path, paint)
            } else {
                canvas.drawLine(w / 2, h * 0.27f, w / 2, h * 0.58f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(w / 2, h * 0.74f, w * 0.06f, paint)
            }
        }
    }
}
