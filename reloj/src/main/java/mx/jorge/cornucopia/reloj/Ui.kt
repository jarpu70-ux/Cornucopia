package mx.jorge.cornucopia.reloj

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.roundToInt

fun Context.dp(value: Int): Int = Ui.dp(this, value.toFloat())

/** Colores y piezas del tema neumórfico índigo de Cornucopia, adaptados a la pantalla redonda. */
object Ui {
    const val BG = 0xFF2C2D4A.toInt()
    const val INSET = 0xFF212239.toInt()
    const val CARD = 0xFF36375A.toInt()
    const val SECONDARY = 0xFF3A3B5E.toInt()
    const val TEXT = 0xFFECEBF7.toInt()
    const val MUTED = 0xFFA4A3C2.toInt()
    const val LAV = 0xFFA9A4F5.toInt()
    const val INDIGO_LIGHT = 0xFF7A73EC.toInt()
    const val INDIGO = 0xFF5850D6.toInt()
    const val OK = 0xFF7BD88F.toInt()
    const val OK_BG = 0xFF285C42.toInt()
    const val WARN = 0xFFF4A35A.toInt()
    const val WARN_BG = 0xFF5E3E26.toInt()

    fun dp(context: Context, value: Float): Int = (value * context.resources.displayMetrics.density).roundToInt()

    fun text(context: Context, value: String, sizeSp: Float, color: Int = TEXT, bold: Boolean = true,
             lines: Int = 2): TextView = TextView(context).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        gravity = Gravity.CENTER
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    fun clock(context: Context, color: Int = TEXT): TextClock = TextClock(context).apply {
        format12Hour = "h:mm"
        format24Hour = "H:mm"
        textSize = 12f
        setTextColor(color)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
    }

    fun rounded(color: Int, radiusPx: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx
    }

    /** Botón índigo (principal) o gris índigo (secundario), en forma de píldora. */
    fun button(context: Context, label: String, primary: Boolean = true, sizeSp: Float = 14f): Button =
        Button(context).apply {
            text = label
            isAllCaps = true
            textSize = sizeSp
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) Color.WHITE else TEXT)
            stateListAnimator = null
            elevation = context.dp(3).toFloat()
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
            background = if (primary) {
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(INDIGO_LIGHT, INDIGO))
                    .apply { cornerRadius = context.dp(24).toFloat() }
            } else rounded(SECONDARY, context.dp(24).toFloat())
        }

    fun column(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    fun wrap(topMargin: Int = 0): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { this.topMargin = topMargin; gravity = Gravity.CENTER_HORIZONTAL }

    fun widthPx(context: Context, widthPx: Int, topMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(widthPx, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            this.topMargin = topMargin; gravity = Gravity.CENTER_HORIZONTAL
        }

    /** Lado de la pantalla en px (el reloj es redondo y cuadrado). */
    fun screenPx(context: Context): Int = context.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) }

    /** Recorta en círculo (miniaturas de la lista). */
    fun circle(source: Bitmap, sizePx: Int): Bitmap {
        val side = minOf(source.width, source.height)
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = sizePx.toFloat() / side
        val m = android.graphics.Matrix()
        m.setScale(scale, scale)
        m.postTranslate(-(source.width - side) / 2f * scale, -(source.height - side) / 2f * scale)
        shader.setLocalMatrix(m)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
        canvas.drawOval(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), paint)
        return out
    }

    /** Recorta con esquinas redondeadas (foto de la ficha). */
    fun roundedBitmap(source: Bitmap, sizePx: Int, radiusPx: Float): Bitmap {
        val side = minOf(source.width, source.height)
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = sizePx.toFloat() / side
        val m = android.graphics.Matrix()
        m.setScale(scale, scale)
        m.postTranslate(-(source.width - side) / 2f * scale, -(source.height - side) / 2f * scale)
        shader.setLocalMatrix(m)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
        canvas.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), radiusPx, radiusPx, paint)
        return out
    }

    /** Giro del bisel o de la corona: cuánto desplazar (en px, positivo = hacia abajo). */
    fun rotaryDelta(view: View, event: MotionEvent): Int? {
        if (event.action != MotionEvent.ACTION_SCROLL) return null
        if (!event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) return null
        val factor = ViewConfiguration.get(view.context).scaledVerticalScrollFactor
        return (-event.getAxisValue(MotionEvent.AXIS_SCROLL) * factor).roundToInt()
    }

    /** Pide el foco para recibir el giro del bisel. */
    fun focusForRotary(view: View) {
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.requestFocus()
    }

    fun keepScreenOn(activity: Activity) {
        activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

/** ScrollView que se mueve con el bisel. */
class RotaryScrollView(context: Context) : ScrollView(context) {
    init {
        isVerticalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_NEVER
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val delta = Ui.rotaryDelta(this, event) ?: return super.onGenericMotionEvent(event)
        smoothScrollBy(0, delta)
        return true
    }
}

/** ListView que se mueve con el bisel. */
class RotaryListView(context: Context) : ListView(context) {
    init {
        divider = null
        dividerHeight = 0
        selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = true
        clipToPadding = false
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val delta = Ui.rotaryDelta(this, event) ?: return super.onGenericMotionEvent(event)
        smoothScrollBy(delta, 0)
        return true
    }
}
