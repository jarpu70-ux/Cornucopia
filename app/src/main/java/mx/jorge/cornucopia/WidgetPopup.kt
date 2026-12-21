package mx.jorge.cornucopia

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Ventanita flotante sobre la pantalla de inicio (buscar e ingresar producto desde el widget):
 * fondo oscurecido y una tarjeta arriba. Tocar fuera de la tarjeta la cierra.
 */
object WidgetPopup {

    /** Devuelve la tarjeta donde va el contenido; ya queda puesta como pantalla de la actividad. */
    fun frame(activity: Activity, scroll: Boolean, onOutside: () -> Unit): LinearLayout {
        val root = FrameLayout(activity)
        root.setBackgroundColor(Color.parseColor("#B3080814"))
        root.isClickable = true
        root.setOnClickListener { onOutside() }

        val card = LinearLayout(activity)
        card.orientation = LinearLayout.VERTICAL
        card.background = Neu.card(activity)
        card.isClickable = true // los toques dentro de la tarjeta no la cierran
        val side = WidgetUi.dp(activity, 10f)
        val top = WidgetUi.dp(activity, 40f)
        if (scroll) {
            val sv = ScrollView(activity)
            sv.isFillViewport = false
            sv.clipToPadding = false
            sv.setPadding(side, top, side, side)
            sv.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            // Tocar el espacio vacío del desplazable también cierra.
            sv.setOnClickListener { onOutside() }
            root.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
            params.setMargins(side, top, side, side)
            root.addView(card, params)
        }
        activity.setContentView(root)
        return card
    }

    fun titleRow(activity: Activity, title: String, onClose: () -> Unit): View {
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val text = TextView(activity)
        text.text = title.uppercase()
        text.setTextColor(Neu.TEXT)
        text.textSize = 18f
        text.typeface = Typeface.DEFAULT_BOLD
        row.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val close = ImageButton(activity)
        close.setImageResource(R.drawable.ic_close)
        close.setColorFilter(Neu.MUTED)
        close.background = null
        close.contentDescription = "CERRAR"
        close.setOnClickListener { onClose() }
        val size = WidgetUi.dp(activity, 40f)
        row.addView(close, LinearLayout.LayoutParams(size, size))
        row.setPadding(0, 0, 0, WidgetUi.dp(activity, 8f))
        return row
    }

    fun text(activity: Activity, value: String, color: Int = Neu.TEXT, sizeSp: Float = 14f, bold: Boolean = false): TextView {
        val t = TextView(activity)
        t.text = value.uppercase()
        t.setTextColor(color)
        t.textSize = sizeSp
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        return t
    }

    fun field(activity: Activity, hint: String, value: String): EditText {
        val f = EditText(activity)
        f.background = Neu.field(activity)
        f.hint = hint.uppercase()
        f.setText(value)
        f.setTextColor(Neu.TEXT)
        f.setHintTextColor(Neu.HINT)
        f.textSize = 16f
        f.isSingleLine = true
        return f
    }

    fun button(activity: Activity, label: String, accent: Boolean, onClick: () -> Unit): Button {
        val b = Button(activity)
        b.text = label.uppercase()
        b.isAllCaps = true
        b.background = Neu.button(activity, accent)
        b.setTextColor(if (accent) Color.WHITE else Neu.TEXT)
        b.typeface = Typeface.DEFAULT_BOLD
        b.textSize = 15f
        b.stateListAnimator = null
        b.setOnClickListener { onClick() }
        return b
    }

    fun matchWrap(topDp: Float = 0f, activity: Activity? = null): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (activity != null) p.topMargin = WidgetUi.dp(activity, topDp)
        return p
    }
}
