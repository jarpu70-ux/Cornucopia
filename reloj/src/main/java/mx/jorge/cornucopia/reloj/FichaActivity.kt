package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.ImageView

/** 2 · FICHA: foto, nombre, peso, PNG (tocarlo lo muestra grande) e IMPRIMIR. */
class FichaActivity : Activity() {
    companion object {
        const val EXTRA_ID = "id"
    }

    lateinit var scroll: RotaryScrollView
        private set
    private val refresh = Runnable { build() }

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

    private fun build() {
        if (isFinishing || isDestroyed) return
        val p = Catalogo.find(this, intent.getStringExtra(EXTRA_ID))
        if (p == null) {
            finish()
            return
        }
        val side = Ui.screenPx(this)
        val content = Ui.column(this).apply {
            setPadding((side * 0.12f).toInt(), dp(8), (side * 0.12f).toInt(), (side * 0.2f).toInt())
        }
        content.addView(Ui.clock(this))

        Catalogo.foto(this, p)?.let { photo ->
            val size = (side * 0.27f).toInt()
            val image = ImageView(this).apply {
                setImageBitmap(Ui.roundedBitmap(photo, size, dp(12).toFloat()))
                contentDescription = "FOTO DEL PRODUCTO"
            }
            content.addView(image, Ui.widthPx(this, size, dp(6)))
        }

        content.addView(Ui.text(this, Catalogo.nombre(p), 13.5f, Ui.TEXT, lines = 2), Ui.wrap(dp(7)))
        content.addView(Ui.text(this, Catalogo.detalles(p), 10.5f, Ui.MUTED, bold = false, lines = 1), Ui.wrap(dp(3)))

        val labelWidth = (side * 0.64f).toInt()
        val card = FrameLayout(this).apply {
            background = Ui.rounded(Color.WHITE, dp(10).toFloat())
            setPadding(dp(5), dp(6), dp(5), dp(4))
            elevation = dp(3).toFloat()
            contentDescription = "CÓDIGO · TOCA PARA VERLO GRANDE"
            setOnClickListener {
                startActivity(Intent(this@FichaActivity, CodigoActivity::class.java).putExtra(CodigoActivity.EXTRA_ID, p.id))
            }
        }
        val label = runCatching { Codigo.label(Codigo.kind(p.kind), p.payload, labelWidth) }.getOrNull()
        if (label != null) {
            card.addView(ImageView(this).apply {
                setImageBitmap(label)
                adjustViewBounds = true
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        } else {
            card.addView(Ui.text(this, "NO SE PUDO DIBUJAR EL CÓDIGO\n" + p.payload, 10f, Color.DKGRAY, lines = 3))
        }
        content.addView(card, Ui.widthPx(this, labelWidth, dp(9)))

        val print = Ui.button(this, "IMPRIMIR")
        print.setOnClickListener {
            startActivity(Intent(this, ImprimirActivity::class.java).putExtra(ImprimirActivity.EXTRA_ID, p.id))
        }
        content.addView(print, Ui.widthPx(this, (side * 0.5f).toInt(), dp(10)))

        val y = scroll.scrollY
        scroll.removeAllViews()
        scroll.addView(content)
        scroll.post { scroll.scrollTo(0, y) }
    }
}
