package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * 6 · CÓDIGO EN PANTALLA: blanco, con el brillo al máximo y barras de puntos enteros, para
 * pasarlo por un lector de imagen (como el Steren). Tocar la pantalla la cierra.
 */
class CodigoActivity : Activity() {
    companion object {
        const val EXTRA_ID = "id"
        /** 1.1: producto de una sección T. */
        const val EXTRA_SECCION = "seccion"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val seccion = intent.getStringExtra(EXTRA_SECCION)
        val id = intent.getStringExtra(EXTRA_ID)
        // Nombre, tipo, barras y texto: del Catálogo o calculados de la sección T.
        val datos: Array<Any>? = if (seccion != null) {
            Catalogo.findT(this, seccion, id)?.let { t ->
                runCatching { Secciones.calcular(t) }.getOrNull()?.let { c ->
                    arrayOf<Any>(t.name.trim().ifEmpty { "SIN NOMBRE" }.uppercase(), c.kind, c.payload, c.display)
                }
            }
        } else {
            Catalogo.find(this, id)?.let { arrayOf<Any>(Catalogo.nombre(it), Codigo.kind(it.kind), it.payload, it.payload) }
        }
        if (datos == null) {
            finish()
            return
        }
        val nombre = datos[0] as String
        val kind = datos[1] as BarcodeKind
        val payload = datos[2] as String
        val texto = (datos[3] as String).takeIf { it != payload }
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        Ui.keepScreenOn(this)

        val side = Ui.screenPx(this)
        val content = Ui.column(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        content.addView(Ui.clock(this, 0xFF3C3C46.toInt()), Ui.wrap(dp(8)))
        content.addView(Ui.text(this, nombre, 12.5f, 0xFF14141E.toInt(), lines = 2).apply {
            setPadding((side * 0.14f).toInt(), 0, (side * 0.14f).toInt(), 0)
        }, Ui.wrap((side * 0.07f).toInt()))
        val bitmap = runCatching {
            Codigo.scan(kind, payload, (side * 0.86f).toInt(), (side * 0.33f).toInt(),
                if ((texto ?: payload).length > 16) side * 0.042f else side * 0.052f, texto)
        }.getOrNull()
        if (bitmap != null) {
            content.addView(ImageView(this).apply {
                setImageBitmap(bitmap)
                contentDescription = "CÓDIGO " + payload
            }, Ui.wrap((side * 0.04f).toInt()))
        } else {
            content.addView(Ui.text(this, payload, 14f, Color.BLACK, lines = 2), Ui.wrap(dp(20)))
        }
        content.addView(Ui.text(this, "BRILLO AL MÁXIMO · TOCA PARA CERRAR", 8.5f, 0xFF78787F.toInt(), bold = true, lines = 1),
            Ui.wrap((side * 0.05f).toInt()))

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.WHITE)
        root.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        root.setOnClickListener { finish() }
        setContentView(root)
    }
}
