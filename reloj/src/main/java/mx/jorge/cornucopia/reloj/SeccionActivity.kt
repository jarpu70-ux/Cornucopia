package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** 1.1 · LISTA T: productos de T1, T1.2, T1.3, T2 o T3 con sus campos. */
class SeccionActivity : Activity() {
    companion object {
        const val EXTRA_SECCION = "seccion"
        const val REQUEST_SEARCH = 3
    }

    lateinit var list: RotaryListView
        private set
    private lateinit var seccion: Secciones.Seccion
    private lateinit var adapter: Adapter
    private lateinit var count: TextView
    private lateinit var pill: TextView
    private lateinit var clear: ImageView
    private lateinit var empty: TextView
    private var query = ""
    private val refresh = Runnable { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        seccion = Secciones.get(intent.getStringExtra(EXTRA_SECCION)) ?: run { finish(); return }
        query = savedInstanceState?.getString("q").orEmpty()
        val side = Ui.screenPx(this)
        list = RotaryListView(this).apply {
            val h = (side * 0.1f).toInt()
            setPadding(h, 0, h, (side * 0.16f).toInt())
        }
        val header = Ui.column(this).apply { setPadding(0, dp(8), 0, dp(6)) }
        header.addView(Ui.clock(this))
        header.addView(Ui.text(this, seccion.titulo, 14f, Ui.LAV, lines = 1), Ui.wrap(dp(3)))
        count = Ui.text(this, "", 9.5f, Ui.MUTED, bold = false, lines = 1)
        header.addView(count, Ui.wrap(dp(1)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        pill = Ui.pildoraBuscar(this, (side * 0.52f).toInt()) {
            Ui.buscar(this, REQUEST_SEARCH, query) { setQuery(it) }
        }
        row.addView(pill, LinearLayout.LayoutParams((side * 0.52f).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        clear = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            background = Ui.rounded(Ui.SECONDARY, dp(16).toFloat())
            setPadding(dp(7), dp(7), dp(7), dp(7))
            contentDescription = "BORRAR BÚSQUEDA"
            setOnClickListener { setQuery("") }
        }
        row.addView(clear, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(6) })
        header.addView(row, Ui.wrap(dp(7)))
        header.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT)

        empty = Ui.text(this, "", 11f, Ui.MUTED, lines = 5).apply {
            setPadding(dp(18), dp(10), dp(18), dp(4))
            layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT)
        }
        adapter = Adapter()
        list.addHeaderView(header, null, false)
        list.addFooterView(empty, null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val p = adapter.getItem(position - list.headerViewsCount) ?: return@setOnItemClickListener
            startActivity(Intent(this, FichaTActivity::class.java)
                .putExtra(FichaTActivity.EXTRA_SECCION, p.seccion).putExtra(FichaTActivity.EXTRA_ID, p.id))
        }
        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        root.addView(list, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        reload()
    }

    override fun onStart() {
        super.onStart()
        if (!::seccion.isInitialized) return
        Catalogo.addListener(refresh)
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) Ui.focusForRotary(list)
    }

    override fun onStop() {
        Catalogo.removeListener(refresh)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("q", query)
    }

    fun setQuery(value: String) {
        query = value.trim()
        reload()
        list.setSelection(0)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SEARCH && resultCode == RESULT_OK) Ui.textoBuscado(data)?.let { setQuery(it) }
    }

    private fun reload() {
        if (isDestroyed || !::adapter.isInitialized) return
        val all = Catalogo.productosT(this, seccion.key)
        val items = if (Search.normalize(query).isEmpty()) all
            else all.filter { p -> Search.matchesText(query, p.name, *p.campos.values.toTypedArray()) }
        adapter.set(items)
        count.text = when {
            query.isNotEmpty() -> "${items.size} DE ${all.size}"
            all.size == 1 -> "1 PRODUCTO"
            else -> "${all.size} PRODUCTOS"
        }
        if (query.isEmpty()) {
            pill.text = "BUSCAR"; pill.setTextColor(Ui.MUTED); clear.visibility = View.GONE
        } else {
            pill.text = "“" + query.uppercase() + "”"; pill.setTextColor(Ui.TEXT); clear.visibility = View.VISIBLE
        }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (all.isEmpty()) "NO HAY PRODUCTOS EN ${seccion.key}. SE AGREGAN EN EL TELÉFONO." else "SIN RESULTADOS."
    }

    inner class Adapter : BaseAdapter() {
        private var items: List<ProductoT> = emptyList()
        private val circle by lazy { Ui.etiqueta(seccion.etiqueta, dp(38)) }

        fun set(value: List<ProductoT>) { items = value; notifyDataSetChanged() }
        override fun getCount() = items.size
        override fun getItem(position: Int): ProductoT? = items.getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val p = items[position]
            val name = p.name.trim().ifEmpty { "SIN NOMBRE" }.uppercase()
            val detail = Secciones.resumen(p) + if (p.pendiente) " · POR CONFIRMAR" else ""
            val row = (convertView as? FrameLayout) ?: Ui.fila(this@SeccionActivity, circle, name, detail, detalleLineas = 2).apply {
                layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT)
            }
            (row.findViewWithTag<TextView>("nombre"))?.text = name
            (row.findViewWithTag<TextView>("detalle"))?.text = detail
            row.contentDescription = name
            return row
        }
    }
}
