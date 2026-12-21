package mx.jorge.cornucopia

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast

/**
 * INGRESAR AL CATÁLOGO desde el widget: ventanita flotante con la etiqueta ya generada y
 * NOMBRE, PESO y FOTO. Para guardar basta el nombre o la foto (lo demás se edita luego).
 */
class WidgetIntakeActivity : Activity() {
    private lateinit var read: ScanCode.Read
    private lateinit var id: String
    private lateinit var name: EditText
    private lateinit var weight: EditText
    private lateinit var photo: ImageView
    private lateinit var photoButton: Button
    private var pendingPhoto: Uri? = null
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val payload = intent.getStringExtra(WidgetState.EXTRA_PAYLOAD)
        val kind = runCatching { BarcodeKind.valueOf(intent.getStringExtra(WidgetState.EXTRA_KIND) ?: "") }.getOrNull()
        if (payload == null || kind == null) {
            finish()
            return
        }
        read = ScanCode.Read(kind, payload)
        id = savedInstanceState?.getString("id") ?: CatalogStore(this).newId("scan")
        pendingPhoto = savedInstanceState?.getString("pendingPhoto")?.let(Uri::parse)

        val card = WidgetPopup.frame(this, scroll = true) { cancel() }
        val title = WidgetPopup.text(this, "Ingresar producto", Neu.TEXT, 19f, bold = true)
        title.gravity = Gravity.CENTER_HORIZONTAL
        card.addView(title, WidgetPopup.matchWrap())
        val status = WidgetPopup.text(this, "Código nuevo: $payload", Neu.OK, 13f, bold = true)
        status.setPadding(0, WidgetUi.dp(this, 10f), 0, WidgetUi.dp(this, 8f))
        card.addView(status)

        runCatching { WidgetUi.label(read, WidgetUi.dp(this, 320f)) }.onSuccess { bitmap ->
            val label = ImageView(this)
            label.setImageBitmap(bitmap)
            label.adjustViewBounds = true
            label.background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = WidgetUi.dp(this@WidgetIntakeActivity, 14f).toFloat() }
            val pad = WidgetUi.dp(this, 10f)
            label.setPadding(pad, pad, pad, pad)
            label.contentDescription = "CÓDIGO $payload"
            card.addView(label, WidgetPopup.matchWrap(4f, this))
        }

        name = WidgetPopup.field(this, "Nombre del producto", savedInstanceState?.getString("name") ?: "")
        name.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        card.addView(name, WidgetPopup.matchWrap(10f, this))

        val weightRow = LinearLayout(this)
        weightRow.orientation = LinearLayout.HORIZONTAL
        weightRow.gravity = Gravity.CENTER_VERTICAL
        weight = WidgetPopup.field(this, "Peso", savedInstanceState?.getString("weight") ?: "")
        weight.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        weightRow.addView(weight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val kg = WidgetPopup.text(this, "KG", Neu.TEXT, 15f, bold = true)
        kg.setPadding(WidgetUi.dp(this, 12f), 0, WidgetUi.dp(this, 6f), 0)
        weightRow.addView(kg)
        card.addView(weightRow, WidgetPopup.matchWrap(4f, this))

        photo = ImageView(this)
        photo.setOnClickListener { takePhoto() }
        val photoParams = LinearLayout.LayoutParams(WidgetUi.dp(this, 96f), WidgetUi.dp(this, 116f))
        photoParams.gravity = Gravity.CENTER_HORIZONTAL
        photoParams.topMargin = WidgetUi.dp(this, 10f)
        card.addView(photo, photoParams)
        photoButton = WidgetPopup.button(this, "Tomar foto", accent = false) { takePhoto() }
        card.addView(photoButton, WidgetPopup.matchWrap(6f, this))
        showPhoto()

        card.addView(WidgetPopup.button(this, "Guardar", accent = true) { save() }, WidgetPopup.matchWrap(4f, this))
        card.addView(WidgetPopup.button(this, "Cancelar", accent = false) { cancel() }, WidgetPopup.matchWrap())
    }

    private fun showPhoto() {
        val size = WidgetUi.dp(this, 116f)
        if (ProductPhotos.has(this, id)) {
            photo.setImageBitmap(WidgetUi.thumbnail(this, id, size))
            photo.contentDescription = "FOTO DEL PRODUCTO"
            photoButton.text = "CAMBIAR FOTO"
        } else {
            photo.setImageDrawable(ProductPhotos.placeholder(this))
            photo.contentDescription = "SIN FOTO"
            photoButton.text = "TOMAR FOTO"
        }
    }

    private fun takePhoto() {
        try {
            val values = ContentValues()
            values.put(MediaStore.Images.Media.DISPLAY_NAME, "PRODUCTO_" + System.currentTimeMillis() + ".jpg")
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Cornucopia/Productos")
            pendingPhoto = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            val capture = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, pendingPhoto)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            @Suppress("DEPRECATION")
            startActivityForResult(capture, REQUEST_PHOTO)
        } catch (error: Exception) {
            toast("NO SE PUDO ABRIR LA CÁMARA.")
        }
    }

    @Deprecated("Cámara del sistema")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PHOTO) return
        val source = pendingPhoto ?: return
        pendingPhoto = null
        if (resultCode != RESULT_OK) {
            runCatching { contentResolver.delete(source, null, null) }
            return
        }
        toast("GUARDANDO FOTO…")
        Thread {
            val ok = runCatching { ProductPhotos.saveFrom(this, id, source) }.isSuccess
            // La foto ya quedó dentro de la app: no se deja copia en la galería.
            runCatching { contentResolver.delete(source, null, null) }
            runOnUiThread {
                if (!ok) toast("NO SE PUDO GUARDAR LA FOTO.")
                if (!isFinishing) showPhoto()
            }
        }.start()
    }

    private fun save() {
        val productName = name.text.toString().trim().uppercase()
        if (productName.isEmpty() && !ProductPhotos.has(this, id)) {
            AlertDialog.Builder(this)
                .setTitle("FALTA NOMBRE O FOTO")
                .setMessage("PARA GUARDAR ESCRIBE EL NOMBRE O TOMA LA FOTO DEL PRODUCTO. LO DEMÁS SE PUEDE COMPLETAR DESPUÉS.")
                .setPositiveButton("ACEPTAR", null)
                .show()
            return
        }
        val store = CatalogStore(this)
        val existing = ScanCode.findInCatalog(store, read.payload)
        if (existing == null) {
            store.saveScanned(CatalogStore.ScannedItem(id, productName, read.payload, read.kind.name,
                weight.text.toString().trim(), ""))
        }
        done = true
        WidgetState.clearScan(this)
        CatalogBackup.markChanged(this)
        CatalogWidget.refresh(this)
        toast(if (existing == null) "GUARDADO: " + productName.ifEmpty { "SIN NOMBRE" }
              else "YA EXISTE: " + CatalogList.name(existing))
        finish()
    }

    /** CANCELAR o tocar fuera: no se guarda nada (ni la foto) y el widget sigue con el código. */
    private fun cancel() {
        if (!done && ScanCode.findInCatalog(CatalogStore(this), read.payload)?.id != id) {
            if (ProductPhotos.has(this, id)) ProductPhotos.delete(this, id)
        }
        done = true
        finish()
    }

    @Deprecated("Atrás")
    override fun onBackPressed() = cancel()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::name.isInitialized) return
        outState.putString("id", id)
        outState.putString("name", name.text.toString())
        outState.putString("weight", weight.text.toString())
        pendingPhoto?.let { outState.putString("pendingPhoto", it.toString()) }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val REQUEST_PHOTO = 41
    }
}
