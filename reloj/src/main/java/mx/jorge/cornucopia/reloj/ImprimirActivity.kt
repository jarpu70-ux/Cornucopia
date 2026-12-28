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
        /** "repetir" (lo manda el mosaico) = volver a imprimir la última etiqueta. */
        const val EXTRA_ACTION = "accion"
        const val ACTION_REPEAT = "repetir"
        const val MAX_COPIES = 10
        /** Sin ninguna respuesta del teléfono después de mandar la orden. */
        const val NO_REPLY_MS = 25_000L
        /** Sin noticias a media impresión. */
        const val STALL_MS = 120_000L
        const val NO_REPLY = "EL TELÉFONO NO RESPONDIÓ. ABRE CORNUCOPIA EN EL TELÉFONO Y VUELVE A INTENTAR."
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
    private var nombre = ""
    private var stopListening: () -> Unit = {}
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { showResult(false, NO_REPLY, null) }
    private var countView: TextView? = null
    private var statusView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repetir = intent.getStringExtra(EXTRA_ACTION) == ACTION_REPEAT
        productId = intent.getStringExtra(EXTRA_ID)
        if (repetir) {
            val last = Ultima.load(this)
            nombre = last?.nombre?.ifBlank { last.codigo } ?: ""
            copias = (last?.copias ?: 1).coerceIn(1, MAX_COPIES)
        } else {
            nombre = Catalogo.find(this, productId)?.let { Catalogo.nombre(it) } ?: ""
        }
        copias = savedInstanceState?.getInt("copias", copias) ?: copias
        showConfirm()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("copias", copias)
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
        content.addView(Ui.text(this, if (repetir) "REPETIR" else "IMPRIMIR", 14f, Ui.LAV), Ui.wrap(dp(10)))
        content.addView(Ui.text(this, nombre, 12f, Ui.TEXT, lines = 2).apply {
            setPadding((side * 0.1f).toInt(), 0, (side * 0.1f).toInt(), 0)
        }, Ui.wrap(dp(4)))
        content.addView(Ui.text(this, "ETIQUETAS", 9f, Ui.MUTED, lines = 1), Ui.wrap(dp(11)))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val minus = roundButton("−") { changeCopies(-1) }.apply { contentDescription = "MENOS" }
        val plus = roundButton("+") { changeCopies(+1) }.apply { contentDescription = "MÁS" }
        val count = Ui.text(this, copias.toString(), 28f, Ui.TEXT, lines = 1)
        countView = count
        row.addView(minus, LinearLayout.LayoutParams(dp(34), dp(34)))
        row.addView(count, LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(plus, LinearLayout.LayoutParams(dp(34), dp(34)))
        content.addView(row, Ui.wrap(dp(4)))

        val printer = Ultima.impresora(this).ifEmpty { "IMPRESORA" }
        content.addView(Ui.text(this, "$printer · DESDE TU TELÉFONO", 8.5f, Ui.MUTED, lines = 1), Ui.wrap(dp(8)))
        val print = Ui.button(this, "IMPRIMIR")
        print.setOnClickListener { send() }
        content.addView(print, Ui.widthPx(this, (side * 0.48f).toInt(), dp(8)))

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
            val n = estado?.impresas?.takeIf { it > 0 } ?: copias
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

    private fun send() {
        Ui.keepScreenOn(this)
        pedido = Enlace.nuevoPedido()
        showProgress("ENVIANDO AL TELÉFONO…")
        stopListening()
        stopListening = Enlace.escuchar(this) { onEstado(it) }
        val orden = JSONObject().put("pedido", pedido).put("copias", copias)
        if (!repetir) orden.put("id", productId)
        Enlace.enviarOrden(this, if (repetir) Enlace.PATH_REPEAT else Enlace.PATH_PRINT, orden) { error ->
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
