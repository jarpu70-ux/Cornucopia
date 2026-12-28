package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.app.AlertDialog
import android.app.RemoteInput
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.wear.input.RemoteInputIntentHelper

/**
 * 1 · CATÁLOGO: lista con fotos (ordenada por peso, como en el teléfono) y BUSCAR por voz,
 * teclado o escritura a mano (la entrada del sistema del reloj).
 */
class CatalogoActivity : Activity() {
    companion object {
        const val REQUEST_SEARCH = 1
        const val KEY_QUERY = "q"
        const val EXTRA_QUERY = "buscar"
    }

    lateinit var list: RotaryListView
        private set
    private lateinit var adapter: ProductAdapter
    private lateinit var count: TextView
    private lateinit var pill: TextView
    private lateinit var clear: ImageView
    private lateinit var emptyBox: LinearLayout
    private lateinit var emptyText: TextView
    private var query = ""
    private val refresh = Runnable { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        query = savedInstanceState?.getString(KEY_QUERY) ?: intent.getStringExtra(EXTRA_QUERY).orEmpty()
        val side = Ui.screenPx(this)

        list = RotaryListView(this).apply {
            val h = (side * 0.1f).toInt()
            setPadding(h, 0, h, (side * 0.16f).toInt())
        }

        val header = Ui.column(this).apply { setPadding(0, dp(8), 0, dp(6)) }
        header.addView(Ui.clock(this))
        header.addView(Ui.text(this, "CATÁLOGO", 14f, Ui.LAV), Ui.wrap(dp(3)))
        count = Ui.text(this, "", 9.5f, Ui.MUTED, bold = false, lines = 1)
        header.addView(count, Ui.wrap(dp(1)))

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pill = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Ui.MUTED)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(14), dp(8))
            background = Ui.rounded(Ui.INSET, dp(20).toFloat())
            val mic = getDrawable(R.drawable.ic_mic)!!.mutate()
            mic.setBounds(0, 0, dp(16), dp(16))
            setCompoundDrawablesRelative(mic, null, null, null)
            compoundDrawablePadding = dp(6)
            contentDescription = "BUSCAR"
            setOnClickListener { search() }
        }
        searchRow.addView(pill, LinearLayout.LayoutParams((side * 0.52f).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        clear = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            background = Ui.rounded(Ui.SECONDARY, dp(16).toFloat())
            setPadding(dp(7), dp(7), dp(7), dp(7))
            contentDescription = "BORRAR BÚSQUEDA"
            setOnClickListener { setQuery("") }
        }
        searchRow.addView(clear, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(6) })
        header.addView(searchRow, Ui.wrap(dp(7)))
        header.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT)

        emptyBox = Ui.column(this).apply { setPadding(dp(18), dp(10), dp(18), dp(4)) }
        emptyText = Ui.text(this, "", 11f, Ui.MUTED, bold = true, lines = 6)
        emptyBox.addView(emptyText)
        val retry = Ui.button(this, "REINTENTAR", primary = false, sizeSp = 12f)
        retry.setOnClickListener {
            Enlace.sincronizar(this)
            emptyText.text = "PIDIENDO EL CATÁLOGO AL TELÉFONO…"
        }
        emptyBox.addView(retry, Ui.wrap(dp(10)))
        emptyBox.tag = retry
        emptyBox.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT)

        adapter = ProductAdapter()
        list.addHeaderView(header, null, false)
        list.addFooterView(emptyBox, null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val p = adapter.getItem(position - list.headerViewsCount) ?: return@setOnItemClickListener
            startActivity(Intent(this, FichaActivity::class.java).putExtra(FichaActivity.EXTRA_ID, p.id))
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        root.addView(list, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        reload()
    }

    override fun onStart() {
        super.onStart()
        Catalogo.addListener(refresh)
        reload()
        Enlace.sincronizar(this)
    }

    override fun onResume() {
        super.onResume()
        Ui.focusForRotary(list)
    }

    override fun onStop() {
        Catalogo.removeListener(refresh)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_QUERY, query)
    }

    fun setQuery(value: String) {
        query = value.trim()
        reload()
        list.setSelection(0)
    }

    private fun reload() {
        if (isDestroyed) return
        val copia = Catalogo.copia(this)
        val items = Catalogo.buscar(copia.productos, query)
        adapter.set(items)
        val total = copia.productos.size
        val llego = copia.hash.isNotEmpty() || copia.productos.isNotEmpty()
        count.text = when {
            copia.productos.isEmpty() -> "SIN PRODUCTOS"
            query.isEmpty() -> if (total == 1) "1 PRODUCTO" else "$total PRODUCTOS"
            else -> "${items.size} DE $total"
        }
        if (query.isEmpty()) {
            pill.text = "BUSCAR"
            pill.setTextColor(Ui.MUTED)
            clear.visibility = View.GONE
        } else {
            pill.text = "“" + query.uppercase() + "”"
            pill.setTextColor(Ui.TEXT)
            clear.visibility = View.VISIBLE
        }
        val retry = emptyBox.tag as View
        when {
            !llego -> {
                emptyBox.visibility = View.VISIBLE
                emptyText.text = "AÚN NO LLEGA EL CATÁLOGO. ABRE CORNUCOPIA EN EL TELÉFONO (1.30 O MÁS NUEVA)."
                retry.visibility = View.VISIBLE
            }
            copia.productos.isEmpty() -> {
                emptyBox.visibility = View.VISIBLE
                emptyText.text = "EL CATÁLOGO ESTÁ VACÍO. LOS PRODUCTOS SE AGREGAN EN EL TELÉFONO."
                retry.visibility = View.GONE
            }
            items.isEmpty() -> {
                emptyBox.visibility = View.VISIBLE
                emptyText.text = "SIN RESULTADOS."
                retry.visibility = View.GONE
            }
            else -> emptyBox.visibility = View.GONE
        }
    }

    /** Voz, teclado o escritura a mano: lo que ofrezca el reloj. */
    private fun search() {
        val input = RemoteInput.Builder(KEY_QUERY).setLabel("BUSCAR POR NOMBRE O PESO").build()
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(input))
        try {
            startActivityForResult(intent, REQUEST_SEARCH)
        } catch (e: Exception) {
            typedSearch()
        }
    }

    /** Si el reloj no tiene la entrada del sistema: un campo de texto. */
    private fun typedSearch() {
        val field = EditText(this).apply {
            setText(query)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(Ui.TEXT)
        }
        AlertDialog.Builder(this)
            .setTitle("BUSCAR")
            .setView(field)
            .setPositiveButton("BUSCAR") { _, _ -> setQuery(field.text.toString()) }
            .setNegativeButton("CANCELAR", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SEARCH || resultCode != RESULT_OK || data == null) return
        val text = RemoteInput.getResultsFromIntent(data)?.getCharSequence(KEY_QUERY)?.toString() ?: return
        setQuery(text)
    }

    // ------------------------------------------------------------------ lista

    inner class ProductAdapter : BaseAdapter() {
        private var items: List<Producto> = emptyList()
        private val circles = LruCache<String, Bitmap>(60)

        fun set(value: List<Producto>) {
            items = value
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Producto? = items.getOrNull(position)
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val holder = (convertView?.tag as? Holder) ?: Holder()
            val p = items[position]
            holder.name.text = Catalogo.nombre(p)
            holder.details.text = Catalogo.detalles(p)
            holder.photo.setImageBitmap(thumb(p))
            holder.root.contentDescription = Catalogo.nombre(p)
            return holder.root
        }

        private fun thumb(p: Producto): Bitmap {
            val key = p.id + (if (p.foto) ":f" else ":-")
            circles.get(key)?.let { return it }
            val size = dp(38)
            val photo = Catalogo.foto(this@CatalogoActivity, p)
            val bitmap = if (photo != null) Ui.circle(photo, size) else initial(p, size)
            circles.put(key, bitmap)
            return bitmap
        }

        /** Sin foto: círculo con la inicial. */
        private fun initial(p: Producto, size: Int): Bitmap {
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.SECONDARY }
            canvas.drawOval(0f, 0f, size.toFloat(), size.toFloat(), paint)
            paint.color = Ui.LAV
            paint.textSize = size * 0.45f
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            val letter = Catalogo.nombre(p).firstOrNull { it.isLetterOrDigit() }?.toString() ?: "?"
            canvas.drawText(letter, size / 2f, size / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
            return out
        }

        inner class Holder {
            val root = FrameLayout(this@CatalogoActivity)
            val photo = ImageView(this@CatalogoActivity)
            val name = Ui.text(this@CatalogoActivity, "", 12.5f, Ui.TEXT, bold = true, lines = 2).apply {
                gravity = Gravity.START
            }
            val details = Ui.text(this@CatalogoActivity, "", 10.5f, Ui.MUTED, bold = false, lines = 1).apply {
                gravity = Gravity.START
            }

            init {
                val card = LinearLayout(this@CatalogoActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = Ui.rounded(Ui.CARD, dp(26).toFloat())
                    setPadding(dp(6), dp(6), dp(12), dp(6))
                }
                card.addView(photo, LinearLayout.LayoutParams(dp(38), dp(38)))
                val texts = LinearLayout(this@CatalogoActivity).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(name)
                texts.addView(details, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
                card.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginStart = dp(9) })
                root.setPadding(0, dp(3), 0, dp(3))
                root.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
                root.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT)
                root.tag = this
            }
        }
    }
}
