package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * 1.1 · FICHA T: PNG con el código al día y los campos de la sección. Tocar un campo abre
 * el teclado; el cambio se ve de inmediato y se guarda en el teléfono.
 */
class FichaTActivity : Activity() {
    companion object {
        const val EXTRA_SECCION = "seccion"
        const val EXTRA_ID = "id"
        const val REQUEST_CAMPO = 2
    }

    lateinit var scroll: RotaryScrollView
        private set
    private val refresh = Runnable { build() }

    private val seccionKey: String? get() = intent.getStringExtra(EXTRA_SECCION)
    private val productId: String? get() = intent.getStringExtra(EXTRA_ID)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scroll = RotaryScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        setContentView(scroll)
        build()
    }

    override fun onStart() {
        super.onStart()
        Catalogo.addListener(refresh)
    }

    override fun onResume() {
        super.onResume()
        Ui.focusForRotary(scroll)
    }

    override fun onStop() {
        Catalogo.removeListener(refresh)
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAMPO || resultCode != RESULT_OK || data == null) return
        val key = data.getStringExtra(TecladoActivity.EXTRA_KEY) ?: return
        val value = data.getStringExtra(TecladoActivity.EXTRA_VALUE) ?: return
        cambiar(key, value)
    }

    /** Cambia un campo: se ve aquí, queda pendiente y se manda al teléfono. */
    fun cambiar(key: String, value: String) {
        val s = seccionKey ?: return
        val id = productId ?: return
        val updated = Catalogo.editarT(this, s, id, key, value) ?: return
        Enlace.guardar(this, updated)
        build()
    }

    private fun build() {
        if (isFinishing || isDestroyed) return
        val seccion = Secciones.get(seccionKey)
        val p = Catalogo.findT(this, seccionKey, productId)
        if (seccion == null || p == null) {
            finish()
            return
        }
        val side = Ui.screenPx(this)
        val content = Ui.column(this).apply {
            setPadding((side * 0.13f).toInt(), dp(5), (side * 0.13f).toInt(), (side * 0.2f).toInt())
        }
        content.addView(Ui.clock(this))
        content.addView(Ui.text(this, p.name.trim().ifEmpty { "SIN NOMBRE" }.uppercase(), 13.5f, Ui.TEXT, lines = 2), Ui.wrap(dp(4)))
        content.addView(Ui.text(this, seccion.titulo, 9.5f, Ui.MUTED, bold = false, lines = 1), Ui.wrap(dp(1)))

        val calculo = runCatching { Secciones.calcular(p) }
        val labelWidth = (side * 0.62f).toInt()
        calculo.getOrNull()?.let { c ->
            val label = runCatching { Codigo.label(c.kind, c.payload, labelWidth, c.display) }.getOrNull()
            val card = FrameLayout(this).apply {
                background = Ui.rounded(Color.WHITE, dp(10).toFloat())
                setPadding(dp(5), dp(6), dp(5), dp(4))
                elevation = dp(3).toFloat()
                contentDescription = "CÓDIGO · TOCA PARA VERLO GRANDE"
                setOnClickListener {
                    startActivity(Intent(this@FichaTActivity, CodigoActivity::class.java)
                        .putExtra(CodigoActivity.EXTRA_SECCION, p.seccion).putExtra(CodigoActivity.EXTRA_ID, p.id))
                }
            }
            if (label != null) card.addView(ImageView(this).apply { setImageBitmap(label); adjustViewBounds = true },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            else card.addView(Ui.text(this, c.display, 11f, Color.DKGRAY, lines = 2))
            content.addView(card, Ui.widthPx(this, labelWidth, dp(7)))
        }
        calculo.exceptionOrNull()?.let { e ->
            content.addView(Ui.text(this, (e.message ?: "REVISA LAS CIFRAS.").uppercase(), 9.5f, Ui.WARN, lines = 4).apply {
                background = Ui.rounded(Ui.WARN_BG, dp(12).toFloat())
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }, Ui.widthPx(this, labelWidth, dp(7)))
        }

        val fieldWidth = (side * 0.7f).toInt()
        for (campo in seccion.campos) {
            val box = campoView(campo.label, p.campos[campo.key].orEmpty().ifEmpty { "—" }, campo.editable)
            if (campo.editable) box.setOnClickListener {
                startActivityForResult(Intent(this, TecladoActivity::class.java)
                    .putExtra(TecladoActivity.EXTRA_KEY, campo.key)
                    .putExtra(TecladoActivity.EXTRA_LABEL, campo.label)
                    .putExtra(TecladoActivity.EXTRA_VALUE, p.campos[campo.key].orEmpty())
                    .putExtra(TecladoActivity.EXTRA_DIGITS, campo.digitos), REQUEST_CAMPO)
            }
            content.addView(box, Ui.widthPx(this, fieldWidth, dp(5)))
        }
        calculo.getOrNull()?.extras?.forEach { (label, value) ->
            content.addView(campoView(label, value, false, Ui.LAV), Ui.widthPx(this, fieldWidth, dp(5)))
        }
        if (p.pendiente) {
            content.addView(Ui.text(this, "CAMBIOS POR CONFIRMAR EN EL TELÉFONO", 8.5f, Ui.WARN, lines = 2), Ui.wrap(dp(6)))
        }

        val print = Ui.button(this, "IMPRIMIR")
        print.isEnabled = calculo.isSuccess
        print.alpha = if (calculo.isSuccess) 1f else 0.4f
        print.setOnClickListener {
            startActivity(Intent(this, ImprimirActivity::class.java)
                .putExtra(ImprimirActivity.EXTRA_SECCION, p.seccion).putExtra(ImprimirActivity.EXTRA_ID, p.id))
        }
        content.addView(print, Ui.widthPx(this, (side * 0.48f).toInt(), dp(9)))

        val y = scroll.scrollY
        scroll.removeAllViews()
        scroll.addView(content)
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun campoView(label: String, value: String, editable: Boolean, color: Int = Ui.TEXT): FrameLayout {
        val box = FrameLayout(this).apply {
            background = Ui.rounded(if (editable) Ui.INSET else 0xFF28294A.toInt(), dp(14).toFloat())
            setPadding(dp(11), dp(5), dp(11), dp(6))
            contentDescription = "$label: $value"
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(Ui.text(this, label, 8f, Ui.MUTED, bold = true, lines = 1).apply { gravity = Gravity.START })
        texts.addView(Ui.text(this, value, 12.5f, color, bold = true, lines = 1).apply { gravity = Gravity.START },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(1) })
        box.addView(texts, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
            .apply { marginEnd = if (editable) dp(20) else 0 })
        if (editable) {
            box.addView(ImageView(this).apply { setImageResource(R.drawable.ic_edit) },
                FrameLayout.LayoutParams(dp(14), dp(14), Gravity.END or Gravity.CENTER_VERTICAL))
        }
        return box
    }
}
