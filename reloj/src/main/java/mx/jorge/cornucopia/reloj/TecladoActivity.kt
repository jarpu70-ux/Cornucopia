package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * 1.1 · TECLADO numérico grande para los campos T. [EXTRA_DIGITS] > 0 = exactamente esas
 * cifras (los ceros iniciales se conservan); 0 = número con punto decimal.
 * La primera tecla reemplaza el valor anterior (como una calculadora).
 */
class TecladoActivity : Activity() {
    companion object {
        const val EXTRA_KEY = "campo"
        const val EXTRA_LABEL = "etiqueta"
        const val EXTRA_VALUE = "valor"
        const val EXTRA_DIGITS = "digitos"
    }

    var texto = ""
        private set
    private var nuevo = true
    private var digitos = 0
    private lateinit var display: TextView
    private lateinit var aviso: TextView
    private lateinit var ok: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        digitos = intent.getIntExtra(EXTRA_DIGITS, 0)
        texto = savedInstanceState?.getString("texto") ?: intent.getStringExtra(EXTRA_VALUE).orEmpty()
        nuevo = savedInstanceState?.getBoolean("nuevo") ?: true
        val side = Ui.screenPx(this)
        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        fun at(view: View, cx: Float, cy: Float, w: Int, h: Int) {
            root.addView(view, FrameLayout.LayoutParams(w, h).apply {
                leftMargin = (side * cx - w / 2f).toInt(); topMargin = (side * cy - h / 2f).toInt()
            })
        }

        at(Ui.text(this, intent.getStringExtra(EXTRA_LABEL).orEmpty(), 8.5f, Ui.MUTED, lines = 1),
            0.5f, 0.125f, (side * 0.7f).toInt(), dp(14))
        display = TextView(this).apply {
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Ui.TEXT)
            gravity = Gravity.CENTER
            maxLines = 1
            background = Ui.rounded(Ui.INSET, dp(10).toFloat())
            contentDescription = "VALOR"
        }
        at(display, 0.5f, 0.215f, (side * 0.42f).toInt(), (side * 0.1f).toInt())
        aviso = Ui.text(this, "", 7.5f, Ui.MUTED, lines = 1)
        at(aviso, 0.5f, 0.292f, (side * 0.6f).toInt(), dp(12))

        val key = (side * 0.128f).toInt()
        val xs = floatArrayOf(0.346f, 0.5f, 0.654f)
        val ys = floatArrayOf(0.375f, 0.517f, 0.658f, 0.8f)
        val labels = arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9")
        for (i in labels.indices) at(tecla(labels[i]) { escribir(labels[i]) }, xs[i % 3], ys[i / 3], key, key)
        at(borrar(), xs[0], ys[3], key, key)
        at(tecla("0") { escribir("0") }, xs[1], ys[3], key, key)
        ok = tecla("OK", primary = true) { aceptar() }.apply { textSize = 12f }
        at(ok, xs[2], ys[3], key, key)
        if (digitos == 0) {
            // Punto decimal junto al valor (no cabe una quinta fila en la pantalla redonda).
            at(tecla(".") { escribir(".") }.apply { contentDescription = "PUNTO" }, 0.8f, 0.215f,
                (side * 0.1f).toInt(), (side * 0.1f).toInt())
        }
        setContentView(root)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("texto", texto)
        outState.putBoolean("nuevo", nuevo)
    }

    private fun tecla(label: String, primary: Boolean = false, action: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(if (primary) 0xFFFFFFFF.toInt() else Ui.TEXT)
        background = if (primary) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Ui.INDIGO_LIGHT, Ui.INDIGO))
            .apply { shape = GradientDrawable.OVAL }
            else GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.SECONDARY) }
        elevation = dp(2).toFloat()
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            action()
        }
    }

    private fun borrar(): View = FrameLayout(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.SECONDARY) }
        elevation = dp(2).toFloat()
        contentDescription = "BORRAR"
        addView(ImageView(this@TecladoActivity).apply { setImageResource(R.drawable.ic_backspace) },
            FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        setOnClickListener { borrarUno() }
        setOnLongClickListener { texto = ""; nuevo = false; refresh(); true }
    }

    fun escribir(c: String) {
        if (nuevo) { texto = ""; nuevo = false }
        if (c == ".") {
            if (digitos > 0 || texto.contains('.')) return
            if (texto.isEmpty()) texto = "0"
        } else if (digitos > 0 && texto.length >= digitos) return
        else if (digitos == 0 && texto.replace(".", "").length >= 8) return
        texto += c
        refresh()
    }

    fun borrarUno() {
        if (nuevo) { texto = ""; nuevo = false } else if (texto.isNotEmpty()) texto = texto.dropLast(1)
        refresh()
    }

    private fun campo() = Secciones.Campo(intent.getStringExtra(EXTRA_KEY).orEmpty(), "", digitos)

    fun aceptar() {
        val problema = Secciones.problema(campo(), texto)
        if (problema != null) {
            aviso.text = problema
            aviso.setTextColor(Ui.WARN)
            display.performHapticFeedback(HapticFeedbackConstants.REJECT)
            return
        }
        setResult(RESULT_OK, Intent().putExtra(EXTRA_KEY, intent.getStringExtra(EXTRA_KEY)).putExtra(EXTRA_VALUE, texto))
        finish()
    }

    private fun refresh() {
        display.text = texto.ifEmpty { " " }
        val problema = Secciones.problema(campo(), texto)
        aviso.setTextColor(Ui.MUTED)
        aviso.text = when {
            nuevo -> "ESCRIBE EL NUEVO VALOR"
            problema != null -> problema
            else -> "LISTO · TOCA OK"
        }
        ok.alpha = if (problema == null) 1f else 0.45f
    }
}
