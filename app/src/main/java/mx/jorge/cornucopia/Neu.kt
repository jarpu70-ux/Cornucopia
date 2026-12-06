package mx.jorge.cornucopia

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable

/**
 * Estilo "neumórfico índigo": botones como teclas bajo una funda de goma oscura.
 *
 * Todo se dibuja aquí (sin imágenes): una tecla elevada tiene sombra oscura abajo a la
 * derecha y luz arriba a la izquierda; una hundida (campos, pozos de íconos, tecla
 * presionada) tiene las sombras por dentro. La sombra necesita espacio, así que cada
 * fondo deja un margen [margin] alrededor de la tecla.
 */
object Neu {
    @JvmField val BG = Color.parseColor("#2C2D4A")
    @JvmField val TEXT = Color.parseColor("#ECEBF7")
    @JvmField val MUTED = Color.parseColor("#ABAACB")
    @JvmField val HINT = Color.parseColor("#7F7EA6")
    @JvmField val LAVENDER = Color.parseColor("#A9A4F5")
    @JvmField val INDIGO = Color.parseColor("#6C64E3")
    @JvmField val WARN = Color.parseColor("#F2A65A")
    @JvmField val OK = Color.parseColor("#7BD88F")
    @JvmField val BAD = Color.parseColor("#FF8A7A")
    @JvmField val TRACK = Color.parseColor("#23243C")
    @JvmField val LABEL_EDGE = Color.parseColor("#4A4B78")

    private val DARK = Color.parseColor("#1A1B2E")
    private val LIGHT = Color.parseColor("#3D3E66")
    private val RAISE_TOP = Color.parseColor("#35365C")
    private val RAISE_BOTTOM = Color.parseColor("#272840")
    private val ACCENT_TOP = Color.parseColor("#7C75F0")
    private val ACCENT_BOTTOM = Color.parseColor("#5850CC")
    private val INSET_FILL = Color.parseColor("#28293F")

    const val RAISED = 0
    const val ACCENT = 1
    const val INSET = 2

    /** Margen de sombra en dp alrededor de cada tecla. */
    const val MARGIN_DP = 7f

    @JvmStatic
    fun marginPx(context: Context): Int = Math.round(MARGIN_DP * context.resources.displayMetrics.density)

    /** Tecla con estado presionado (se hunde). */
    @JvmStatic
    @JvmOverloads
    fun button(context: Context, accent: Boolean, radiusDp: Float = 18f): Drawable {
        val d = context.resources.displayMetrics.density
        val normal = NeuDrawable(if (accent) ACCENT else RAISED, radiusDp * d, MARGIN_DP * d, d, padH = 16f, padV = 10f)
        val pressed = NeuDrawable(if (accent) ACCENT else INSET, radiusDp * d, MARGIN_DP * d, d, padH = 16f, padV = 10f, pressed = true)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(-android.R.attr.state_enabled), NeuDrawable(RAISED, radiusDp * d, MARGIN_DP * d, d, padH = 16f, padV = 10f, dim = true))
            addState(intArrayOf(), normal)
        }
    }

    /** Tarjeta elevada (estado de la impresora, avisos). */
    @JvmStatic
    @JvmOverloads
    fun card(context: Context, radiusDp: Float = 24f, padDp: Float = 14f): Drawable {
        val d = context.resources.displayMetrics.density
        return NeuDrawable(RAISED, radiusDp * d, MARGIN_DP * d, d, padH = padDp, padV = padDp)
    }

    /** Campo de texto hundido. */
    @JvmStatic
    fun field(context: Context): Drawable {
        val d = context.resources.displayMetrics.density
        return NeuDrawable(INSET, 14f * d, 3f * d, d, padH = 15f, padV = 11f)
    }

    /** Ícono dentro de un pozo redondo hundido (botones del inicio). */
    @JvmStatic
    @JvmOverloads
    fun iconWell(context: Context, iconRes: Int, sizeDp: Int = 36): Drawable {
        val d = context.resources.displayMetrics.density
        val size = Math.round(sizeDp * d)
        val well = NeuDrawable(INSET, size / 2f, 0f, d, padH = 0f, padV = 0f).apply { setBounds(0, 0, size, size) }
        val icon = context.getDrawable(iconRes)!!.mutate()
        icon.setTint(LAVENDER)
        val inset = Math.round(size * 0.22f)
        return object : LayerDrawable(arrayOf(well, icon)) {
            override fun getIntrinsicWidth() = size
            override fun getIntrinsicHeight() = size
        }.apply { setLayerInset(1, inset, inset, inset, inset) }
    }
}

/** Fondo neumórfico dibujado a mano (ver [Neu]). */
class NeuDrawable(
    private val mode: Int,
    private val radius: Float,
    private val margin: Float,
    private val density: Float,
    private val padH: Float,
    private val padV: Float,
    private val pressed: Boolean = false,
    private val dim: Boolean = false,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    private val dark = Color.parseColor("#1A1B2E")
    private val light = Color.parseColor("#3D3E66")

    override fun draw(canvas: Canvas) {
        rect.set(bounds)
        rect.inset(margin, margin)
        if (rect.width() <= 0 || rect.height() <= 0) return
        val r = minOf(radius, rect.height() / 2f, rect.width() / 2f)
        when (mode) {
            Neu.INSET -> drawInset(canvas, r)
            else -> drawRaised(canvas, r, mode == Neu.ACCENT)
        }
    }

    private fun drawRaised(canvas: Canvas, r: Float, accent: Boolean) {
        val blur = (if (pressed) 3f else 7f) * density
        val off = (if (pressed) 1.5f else 4.5f) * density
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = if (accent) Color.parseColor("#6058D6") else Color.parseColor("#2C2D4A")
        // Luz arriba-izquierda, sombra abajo-derecha.
        paint.setShadowLayer(blur, -off, -off, light)
        canvas.drawRoundRect(rect, r, r, paint)
        paint.setShadowLayer(blur, off, off, dark)
        canvas.drawRoundRect(rect, r, r, paint)
        paint.clearShadowLayer()
        val top = if (accent) (if (pressed) Color.parseColor("#5850CC") else Color.parseColor("#7C75F0"))
        else Color.parseColor("#35365C")
        val bottom = if (accent) (if (pressed) Color.parseColor("#6C64E3") else Color.parseColor("#5850CC"))
        else Color.parseColor("#272840")
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, top, bottom, Shader.TileMode.CLAMP)
        if (dim) paint.alpha = 140
        canvas.drawRoundRect(rect, r, r, paint)
        paint.alpha = 255
        // Brillo fino en la orilla superior, como la goma.
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            Color.argb(if (accent) 70 else 30, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * density
        val half = paint.strokeWidth / 2f
        canvas.drawRoundRect(rect.left + half, rect.top + half, rect.right - half, rect.bottom - half, r, r, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    private fun drawInset(canvas: Canvas, r: Float) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#28293F")
        canvas.drawRoundRect(rect, r, r, paint)
        path.reset()
        path.addRoundRect(rect, r, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(path)
        val blur = 5f * density
        val off = 3.5f * density
        val ringWidth = blur * 4
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ringWidth
        val ring = RectF(rect).apply { inset(-ringWidth / 2f, -ringWidth / 2f) }
        // Sombra interior: un anillo por fuera de la tecla cuya sombra cae hacia dentro
        // (oscura arriba-izquierda, luz abajo-derecha). setShadowLayer funciona con
        // aceleración por hardware desde Android 9; BlurMaskFilter no.
        val rr = r + ringWidth / 2f
        paint.color = dark
        paint.setShadowLayer(blur, off, off, dark)
        canvas.drawRoundRect(ring, rr, rr, paint)
        paint.color = light
        paint.setShadowLayer(blur, -off, -off, light)
        canvas.drawRoundRect(ring, rr, rr, paint)
        paint.clearShadowLayer()
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(save)
    }

    override fun getPadding(padding: Rect): Boolean {
        val h = Math.round(margin + padH * density)
        val v = Math.round(margin + padV * density)
        padding.set(h, v, h, v)
        return true
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
