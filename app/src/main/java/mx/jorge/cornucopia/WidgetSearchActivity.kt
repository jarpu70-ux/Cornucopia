package mx.jorge.cornucopia

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Ventanita flotante del widget para buscar por nombre o peso (en un widget no se puede
 * escribir). Los resultados salen mientras se escribe; al cerrarla el widget muestra los mismos.
 */
class WidgetSearchActivity : Activity() {
    private lateinit var field: EditText
    private lateinit var count: TextView
    private lateinit var results: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val card = WidgetPopup.frame(this, scroll = false) { finish() }
        card.addView(WidgetPopup.titleRow(this, "Buscar en el catálogo") { finish() })

        field = WidgetPopup.field(this, "Nombre o peso", WidgetState.query(this))
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        field.imeOptions = EditorInfo.IME_ACTION_DONE
        field.setSelection(field.text.length)
        field.setOnEditorActionListener { _, _, _ -> finish(); true }
        card.addView(field, WidgetPopup.matchWrap())

        count = WidgetPopup.text(this, "", Neu.MUTED, 12f, bold = true)
        count.setPadding(0, WidgetUi.dp(this, 10f), 0, WidgetUi.dp(this, 2f))
        card.addView(count)

        results = LinearLayout(this)
        results.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(results)
        // Lo último: si hay muchos resultados, se desplazan dentro de la tarjeta.
        card.addView(scroll, WidgetPopup.matchWrap())

        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = refresh()
        })
        refresh()
        field.requestFocus()
    }

    private fun refresh() {
        val query = field.text.toString()
        val found = CatalogList.search(CatalogStore(this).scanned, query)
        results.removeAllViews()
        count.text = when {
            found.isEmpty() && query.isBlank() -> "TODAVÍA NO HAY PRODUCTOS EN EL CATÁLOGO."
            found.isEmpty() -> "SIN RESULTADOS."
            found.size == 1 -> "1 RESULTADO · TOCA PARA ABRIR SU FICHA"
            else -> "${found.size} RESULTADOS · TOCA UNO PARA ABRIR SU FICHA"
        }
        for ((i, item) in found.take(SHOWN).withIndex()) {
            if (i > 0) {
                val line = View(this)
                line.setBackgroundColor(Neu.LABEL_EDGE)
                results.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
            }
            results.addView(WidgetUi.productRow(this, item) { open(item) })
        }
    }

    private fun open(item: CatalogStore.ScannedItem) {
        WidgetState.setQuery(this, field.text.toString())
        startActivity(Intent(this, MainActivity::class.java)
            .setAction(WidgetState.ACTION_OPEN_PRODUCT)
            .putExtra(WidgetState.EXTRA_PRODUCT_ID, item.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    override fun onPause() {
        super.onPause()
        // El widget se queda mostrando lo que se buscó (vacío = todos).
        WidgetState.setQuery(this, field.text.toString())
        CatalogWidget.refresh(this)
    }

    companion object {
        const val SHOWN = 60
    }
}
