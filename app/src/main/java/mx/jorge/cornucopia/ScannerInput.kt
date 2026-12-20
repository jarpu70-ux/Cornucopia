package mx.jorge.cornucopia

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent

/**
 * Lector de códigos como el Steren COM-599: su receptor USB se presenta como un teclado y
 * "teclea" el código seguido de Enter. Aquí se reconocen esas teclas (vienen de un teclado
 * físico externo, no del teclado en pantalla), se juntan y se entrega el código completo.
 *
 * Las teclas del lector nunca llegan a la pantalla: así los números no se meten en el campo
 * que tenga el cursor (por ejemplo el nombre del producto).
 */
class ScannerInput(private val listener: (String) -> Unit) {

    private val buffer = StringBuilder()
    private val handler = Handler(Looper.getMainLooper())
    private val flush = Runnable { finish() }

    /** Qué teclas vienen del lector. Se puede cambiar en las pruebas. */
    var isScannerEvent: (KeyEvent) -> Boolean = ::fromExternalKeyboard

    /** true si la tecla era del lector (ya se usó y no debe llegar a la pantalla). */
    fun handle(event: KeyEvent): Boolean {
        if (!isScannerEvent(event)) return false
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_TAB) {
            if (event.action == KeyEvent.ACTION_DOWN) finish()
            return true
        }
        if (KeyEvent.isModifierKey(code) || code == KeyEvent.KEYCODE_NUM_LOCK || code == KeyEvent.KEYCODE_CAPS_LOCK) {
            return true
        }
        val char = charOf(event)
        if (char == null) return false // ESC, flechas, volumen…: siguen su camino normal.
        if (event.action == KeyEvent.ACTION_DOWN) {
            buffer.append(char)
            handler.removeCallbacks(flush)
            // Si el lector no manda Enter, el código se entrega al dejar de llegar teclas.
            handler.postDelayed(flush, IDLE_MS)
        }
        return true
    }

    /** Entrega lo que se haya juntado (Enter del lector o pausa). */
    fun finish() {
        handler.removeCallbacks(flush)
        val text = buffer.toString().trim()
        buffer.setLength(0)
        if (text.isNotEmpty()) listener(text)
    }

    private fun charOf(event: KeyEvent): Char? {
        val code = event.keyCode
        if (code in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) {
            return '0' + (code - KeyEvent.KEYCODE_NUMPAD_0)
        }
        // Las cifras (lo que más manda el lector) no dependen de la distribución del teclado.
        if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 && !event.isShiftPressed) {
            return '0' + (code - KeyEvent.KEYCODE_0)
        }
        val unicode = event.getUnicodeChar(event.metaState)
        if (unicode == 0 || unicode and KeyCharacterMap.COMBINING_ACCENT != 0) return null
        val c = unicode.toChar()
        return if (Character.isISOControl(c)) null else c
    }

    companion object {
        const val IDLE_MS = 400L

        /** Teclado físico externo (USB o inalámbrico); el teclado en pantalla no cuenta. */
        @JvmStatic
        fun fromExternalKeyboard(event: KeyEvent): Boolean {
            val id = event.deviceId
            if (id == KeyCharacterMap.VIRTUAL_KEYBOARD) return false
            val device = InputDevice.getDevice(id) ?: return false
            if (device.isVirtual) return false
            if (device.sources and InputDevice.SOURCE_KEYBOARD != InputDevice.SOURCE_KEYBOARD) return false
            return device.isExternal
        }
    }
}
