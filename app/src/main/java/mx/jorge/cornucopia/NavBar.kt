package mx.jorge.cornucopia

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Banda inferior fija en todas las pantallas: INICIO · RESPALDO · ESCÁNER (lente al centro) ·
 * CALIBRACIÓN · PAPELERA. Solo íconos, sin nombre.
 */
object NavBar {
    enum class Tab { NONE, HOME, BACKUP, SCAN, CALIBRATION, TRASH }

    fun interface Listener {
        fun onSelect(tab: Tab)
    }

    /** Nombres para lectores de pantalla (y las pruebas). */
    @JvmStatic
    fun label(tab: Tab): String = when (tab) {
        Tab.HOME -> "INICIO"
        Tab.BACKUP -> "RESPALDO"
        Tab.SCAN -> "ESCANEAR"
        Tab.CALIBRATION -> "CALIBRACIÓN"
        Tab.TRASH -> "PAPELERA"
        Tab.NONE -> ""
    }

    /** [content] arriba (ocupa el resto) y la banda abajo; respeta las barras del sistema. */
    @JvmStatic
    fun wrap(context: Context, content: View, active: Tab, listener: Listener): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Neu.BG)
        }
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val bar = create(context, active, listener)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            var keyboard = false
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = bars.top
                bottom = bars.bottom
                keyboard = insets.isVisible(WindowInsets.Type.ime())
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottom)
            // Con el teclado abierto la banda se esconde para dejar espacio a los campos.
            bar.visibility = if (keyboard) View.GONE else View.VISIBLE
            insets
        }
        return root
    }

    @JvmStatic
    fun create(context: Context, active: Tab, listener: Listener): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val holder = FrameLayout(context).apply {
            setPadding(dp(12), dp(6), dp(12), dp(10))
            clipChildren = false
            clipToPadding = false
        }
        val band = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Neu.card(context, 26f, 0f)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            clipChildren = false
            clipToPadding = false
        }
        val tabs = listOf(
            Tab.HOME to R.drawable.ic_home,
            Tab.BACKUP to R.drawable.ic_cloud,
            Tab.SCAN to R.drawable.ic_scan,
            Tab.CALIBRATION to R.drawable.ic_gear,
            Tab.TRASH to R.drawable.ic_trash,
        )
        for ((tab, icon) in tabs) {
            val button = ImageButton(context).apply {
                setImageResource(icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = label(tab)
                setOnClickListener { listener.onSelect(tab) }
            }
            if (tab == Tab.SCAN) {
                // Escáner: el mismo ícono dentro de una lente de vidrio, un poco más grande.
                button.setColorFilter(android.graphics.Color.WHITE)
                button.background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), LensDrawable(), null)
                button.setPadding(dp(15), dp(15), dp(15), dp(15))
                button.elevation = dp(4).toFloat()
                val size = dp(60)
                band.addView(button, LinearLayout.LayoutParams(size, size).apply {
                    weight = 0f
                    setMargins(dp(10), -dp(14), dp(10), 0)
                })
            } else {
                button.setColorFilter(if (tab == active) Neu.LAVENDER else Neu.MUTED)
                button.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, null)
                button.setPadding(dp(13), dp(13), dp(13), dp(13))
                band.addView(button, LinearLayout.LayoutParams(0, dp(52), 1f))
            }
        }
        holder.addView(band, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(62)).apply {
            topMargin = dp(10)
        })
        return holder
    }

    /** Círculo índigo con brillo de vidrio y borde claro. */
    private class LensDrawable : Drawable() {
        private val base = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x55FFFFFF
        }
        private val gloss = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val b = bounds
            val r = minOf(b.width(), b.height()) / 2f
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            base.shader = RadialGradient(cx - r * 0.35f, cy - r * 0.4f, r * 1.5f,
                intArrayOf(Neu.LAVENDER, Neu.INDIGO, 0xFF3F3A9E.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, base)
            gloss.shader = LinearGradient(0f, cy - r, 0f, cy, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
            canvas.drawOval(RectF(cx - r * 0.72f, cy - r * 0.92f, cx + r * 0.72f, cy - r * 0.05f), gloss)
            ring.strokeWidth = r * 0.06f
            canvas.drawCircle(cx, cy, r - ring.strokeWidth / 2f, ring)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
