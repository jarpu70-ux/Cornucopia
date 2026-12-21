package mx.jorge.cornucopia

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Botón de escaneo del widget: abre directo la cámara (sin pantalla propia) y deja el código
 * leído en el widget, que muestra su PNG y sus opciones.
 */
class WidgetScanActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        val scanner = try {
            GmsBarcodeScanning.getClient(this, GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A,
                    Barcode.FORMAT_UPC_E, Barcode.FORMAT_CODE_128)
                .build())
        } catch (error: RuntimeException) {
            toast("EL ESCÁNER NO ESTÁ DISPONIBLE EN ESTE TELÉFONO.")
            backToHome()
            return
        }
        try {
            scanner.startScan()
                .addOnSuccessListener { barcode -> deliver(ScanCode.fromCamera(barcode.format, barcode.rawValue)) }
                .addOnCanceledListener { backToHome() }
                .addOnFailureListener { error ->
                    toast("NO SE PUDO ESCANEAR: " + (error.message ?: "").uppercase())
                    backToHome()
                }
        } catch (error: RuntimeException) {
            toast("NO SE PUDO ABRIR LA CÁMARA.")
            backToHome()
        }
    }

    /** El widget pasa a mostrar el código leído. */
    fun deliver(read: ScanCode.Read?) {
        if (read == null) {
            toast("FORMATO NO COMPATIBLE.")
        } else {
            WidgetState.setScan(this, read)
            CatalogWidget.refresh(this)
        }
        backToHome()
    }

    /**
     * La cámara de Google se abre dentro de la tarea de Cornucopia y al terminar dejaba la app
     * al frente. Se vuelve a la pantalla de inicio, donde el widget ya muestra el PNG.
     */
    private fun backToHome() {
        runCatching {
            startActivity(Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
