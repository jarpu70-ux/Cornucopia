package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View

/** 1.1 · INICIO: Catálogo y las secciones T, como en el teléfono. */
class InicioActivity : Activity() {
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
        build()
        Enlace.sincronizar(this)
    }

    override fun onResume() {
        super.onResume()
        Ui.focusForRotary(scroll)
    }

    override fun onStop() {
        Catalogo.removeListener(refresh)
        super.onStop()
    }

    private fun count(n: Int) = when (n) {
        0 -> "SIN PRODUCTOS"
        1 -> "1 PRODUCTO"
        else -> "$n PRODUCTOS"
    }

    private fun build() {
        if (isDestroyed) return
        val side = Ui.screenPx(this)
        val copia = Catalogo.copia(this)
        val content = Ui.column(this).apply {
            setPadding((side * 0.1f).toInt(), dp(8), (side * 0.1f).toInt(), (side * 0.18f).toInt())
        }
        content.addView(Ui.clock(this))
        content.addView(Ui.text(this, "CORNUCOPIA", 14f, Ui.LAV), Ui.wrap(dp(3)))

        if (copia.hash.isEmpty()) {
            content.addView(Ui.text(this, "AÚN NO LLEGA EL CATÁLOGO. ABRE CORNUCOPIA EN EL TELÉFONO (1.30 O MÁS NUEVA).",
                11f, Ui.MUTED, lines = 6).apply { setPadding(dp(8), 0, dp(8), 0) }, Ui.wrap(dp(12)))
            val retry = Ui.button(this, "REINTENTAR", primary = false, sizeSp = 12f)
            retry.setOnClickListener { Enlace.sincronizar(this) }
            content.addView(retry, Ui.wrap(dp(10)))
        } else {
            val size = dp(38)
            val catalogo = Ui.fila(this, Ui.etiqueta("C", size), "CATÁLOGO", count(copia.productos.size))
            catalogo.setOnClickListener { startActivity(Intent(this, CatalogoActivity::class.java)) }
            content.addView(catalogo, matchWidth(dp(6)))
            for (s in Secciones.TODAS) {
                val n = copia.secciones[s.key]?.size ?: 0
                val row = Ui.fila(this, Ui.etiqueta(s.etiqueta, size), s.key, count(n))
                row.setOnClickListener {
                    startActivity(Intent(this, SeccionActivity::class.java).putExtra(SeccionActivity.EXTRA_SECCION, s.key))
                }
                content.addView(row, matchWidth(0))
            }
            // 1.2: imprimir directo con la impresora o siempre por el teléfono.
            val directo = Directo.activo(this)
            val toggle = Ui.button(this, if (directo) "IMPRIMIR DIRECTO: SÍ" else "IMPRIMIR DIRECTO: NO",
                primary = directo, sizeSp = 11f)
            toggle.contentDescription = toggle.text
            toggle.setOnClickListener {
                Directo.setActivo(this, !Directo.activo(this))
                build()
            }
            content.addView(toggle, Ui.wrap(dp(10)))
            content.addView(Ui.text(this, if (directo) "SI NO ENCUENTRA LA IMPRESORA, USA EL TELÉFONO"
                else "TODO SE IMPRIME POR EL TELÉFONO", 8f, Ui.MUTED, lines = 2), Ui.wrap(dp(4)))
            val pendientes = Catalogo.pendientesPorMandar(this).size
            if (pendientes > 0) {
                content.addView(Ui.text(this, if (pendientes == 1) "1 CAMBIO POR CONFIRMAR EN EL TELÉFONO"
                    else "$pendientes CAMBIOS POR CONFIRMAR EN EL TELÉFONO", 8.5f, Ui.WARN, lines = 2), Ui.wrap(dp(6)))
            }
        }
        val y = scroll.scrollY
        scroll.removeAllViews()
        scroll.addView(content)
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun matchWidth(top: Int) = android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = top }

    @Suppress("unused")
    private fun hide(v: View) { v.visibility = View.GONE }
}
