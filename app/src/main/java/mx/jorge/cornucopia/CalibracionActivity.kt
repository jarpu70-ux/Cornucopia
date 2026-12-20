package mx.jorge.cornucopia

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CalibracionActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var printJob: Job? = null
    private lateinit var history: History

    private lateinit var codeField: EditText
    private lateinit var lengthsField: EditText
    private lateinit var reductionsField: EditText
    private lateinit var offsetsField: EditText
    private lateinit var headerText: TextView
    private lateinit var recipeText: TextView
    private val labelButtons = LinkedHashMap<Int, Button>()
    private val symButtons = LinkedHashMap<Symbology, Button>()
    private var symbology = Symbology.CODE128
    /** Código de prueba guardado por familia, para no perderlo al cambiar de selector. */
    private val codes = HashMap<Symbology, String>()
    private var formReady = false
    private lateinit var heightField: EditText
    private lateinit var numberHeightField: EditText
    private val densityBoxes = ArrayList<CheckBox>()
    private lateinit var ditherBox: CheckBox
    private lateinit var numberBox: CheckBox
    private lateinit var paramsBox: CheckBox
    private lateinit var countText: TextView
    private lateinit var preview: ImageView
    private lateinit var printButton: Button
    private lateinit var statusText: TextView
    private lateinit var historyList: LinearLayout
    private lateinit var logText: TextView
    private val logLines = ArrayList<String>()

    // Neumórfico índigo (ver Neu).
    private val brown = Neu.INDIGO
    private val brownDark = Neu.TEXT
    private val cream = Neu.BG
    private val ink = Neu.TEXT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        history = History(this)
        window.statusBarColor = Neu.BG
        window.navigationBarColor = Neu.BG
        // Misma banda inferior que el resto de la app.
        setContentView(NavBar.wrap(this, buildUi(), NavBar.Tab.CALIBRATION) { tab -> goTo(tab) })
        restoreForm()
        refreshHeader()
        refreshPreview()
        refreshHistory()
    }

    override fun onPause() {
        super.onPause()
        if (formReady) saveForm()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ interfaz

    /** Botón de la banda: abre esa sección en la pantalla principal. */
    /** Lector Steren: el código leído se muestra en la pantalla principal (ventana emergente). */
    private val scannerInput = ScannerInput { code ->
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCAN, code)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        scannerInput.handle(event) || super.dispatchKeyEvent(event)

    private fun goTo(tab: NavBar.Tab) {
        if (tab == NavBar.Tab.CALIBRATION || tab == NavBar.Tab.NONE) return
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_NAV, tab.name)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
            setBackgroundColor(cream)
        }

        root.addView(TextView(this).apply {
            text = "CORNUCOPIA"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(brownDark)
        })
        headerText = TextView(this).apply {
            textSize = 13f
            setTextColor(ink)
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(headerText)

        // Selectores: largo de etiqueta y familia de código.
        root.addView(label("ETIQUETA"))
        root.addView(selectorRow(
            listOf(PrintSettings.LABEL_AUTO to "AUTO", 40 to "40 MM", 50 to "50 MM"), labelButtons
        ) { mode ->
            PrintSettings.setLabelMode(this, mode)
            onSelectorChanged()
        })
        root.addView(label("CÓDIGO A CALIBRAR"))
        root.addView(selectorRow(
            listOf(Symbology.CODE128 to "CODE 128", Symbology.EAN to "EAN-13"), symButtons
        ) { sym ->
            codes[symbology] = codeField.text.toString()
            symbology = sym
            codeField.setText(codes[sym] ?: defaultCode(sym))
            onSelectorChanged()
        })

        recipeText = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(brownDark)
            background = rounded(Color.parseColor("#323356"), Color.parseColor("#3D3E66"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(recipeText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        codeField = field(root, "CÓDIGO", InputType.TYPE_CLASS_NUMBER, defaultCode(Symbology.CODE128))

        root.addView(label("DENSIDADES"))
        val densities = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (d in 1..5) {
            val box = CheckBox(this).apply {
                text = d.toString()
                textSize = 16f
                setTextColor(ink)
                setOnCheckedChangeListener { _, _ -> refreshPreview() }
            }
            densityBoxes.add(box)
            densities.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(densities)

        lengthsField = field(
            root, "LARGO DE BARRAS (MM) · VARIOS CON COMA",
            InputType.TYPE_CLASS_TEXT, "47", "Ej. 46, 47, 48"
        )
        reductionsField = field(
            root, "REDUCCIÓN DE BARRAS (MM) · VARIOS CON COMA",
            InputType.TYPE_CLASS_TEXT, "0", "Ej. 0, 0.05, 0.1  (negativo = engrosar)"
        )
        offsetsField = field(
            root, "CORRIMIENTO (MM) · VARIOS CON COMA",
            InputType.TYPE_CLASS_TEXT, "0", "Ej. 0, 0.5, 1  (positivo = a la derecha, negativo = a la izquierda)"
        )
        heightField = field(root, "ALTO DE BARRAS (MM)", decimalInput(), "6")
        numberHeightField = field(root, "ALTO DEL NÚMERO (MM)", decimalInput(), "1")

        ditherBox = check(root, "Bordes aserrados (dithering)", true)
        numberBox = check(root, "Imprimir número debajo", true)
        paramsBox = check(root, "Imprimir parámetros en la etiqueta (#, D, L, R)", true)

        countText = TextView(this).apply {
            textSize = 14f
            setTextColor(ink)
            setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(countText)

        root.addView(label("VISTA PREVIA (PRIMERA ETIQUETA, TAMAÑO DE PUNTOS REAL × 3)"))
        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        root.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        printButton = button("IMPRIMIR", brown) { onPrintClicked() }
        root.addView(printButton, buttonParams(top = 16))

        root.addView(TextView(this).apply {
            text = "Cuando una prueba lea bien, deja un solo valor en largo, reducción y corrimiento, " +
                "marca una sola densidad y toca APLICAR: el botón IMPRIMIR de los productos usará esa receta " +
                "para esta impresora, este largo de etiqueta y este código."
            textSize = 13f
            setTextColor(ink)
            setPadding(0, dp(12), 0, dp(4))
        })
        val recipeButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recipeButtons.addView(button("APLICAR A IMPRIMIR", Neu.INDIGO) { applyRecipe() },
            LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(6) })
        recipeButtons.addView(button("RESTABLECER", Color.parseColor("#8A6A52")) { confirmResetRecipe() },
            LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(6) })
        root.addView(recipeButtons)

        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(ink)
            setPadding(0, dp(8), 0, dp(8))
            text = "Antes de imprimir, desconecta la impresora de la app NIIMBOT."
        }
        root.addView(statusText)

        root.addView(label("REGISTRO DE CONEXIÓN (MANTÉN PRESIONADO PARA COPIAR)"))
        logText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(ink)
            setTextIsSelectable(true)
            background = rounded(Color.parseColor("#28293F"), Color.parseColor("#22233A"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            text = "—"
        }
        root.addView(logText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val historyHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, dp(4))
        }
        historyHeader.addView(TextView(this).apply {
            text = "HISTORIAL"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(brownDark)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        historyHeader.addView(button("BORRAR", Color.parseColor("#8A6A52")) { confirmClearHistory() })
        root.addView(historyHeader)

        root.addView(TextView(this).apply {
            text = "Escanea cada etiqueta y marca si el lector la leyó. El # impreso coincide con el de esta lista."
            textSize = 13f
            setTextColor(ink)
        })

        historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(historyList)

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = refreshPreview()
        }
        listOf(codeField, lengthsField, reductionsField, offsetsField, heightField, numberHeightField)
            .forEach { it.addTextChangedListener(watcher) }

        return ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(cream)
            addView(root)
        }
    }

    private fun <T> selectorRow(options: List<Pair<T, String>>, store: MutableMap<T, Button>, onPick: (T) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { i, (value, text) ->
            val b = button(text, brown) { onPick(value) }
            b.textSize = 13f
            store[value] = b
            row.addView(b, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                if (i > 0) leftMargin = dp(4)
                if (i < options.size - 1) rightMargin = dp(4)
            })
        }
        return row
    }

    private fun paintSelectors() {
        val mode = PrintSettings.labelMode(this)
        labelButtons.forEach { (value, b) -> b.background = selectorBg(value == mode) }
        symButtons.forEach { (value, b) -> b.background = selectorBg(value == symbology) }
        labelButtons.forEach { (value, b) -> b.setTextColor(if (value == mode) Color.WHITE else Neu.TEXT) }
        symButtons.forEach { (value, b) -> b.setTextColor(if (value == symbology) Color.WHITE else Neu.TEXT) }
    }

    private fun selectorBg(active: Boolean) =
        if (active) rounded(Neu.INDIGO, Color.parseColor("#5850CC"))
        else rounded(Color.parseColor("#35365C"), Color.parseColor("#3D3E66"))

    private fun defaultCode(sym: Symbology) =
        if (sym == Symbology.EAN) "0201088030402" else "2503524008490007320"

    private fun currentPrinter() = PrintSettings.printer(this)
    private fun currentLabelMm() = PrintSettings.effectiveLabelMm(this)

    /** Al cambiar etiqueta o código: carga en los campos la receta de esa combinación. */
    private fun onSelectorChanged() {
        loadRecipeIntoFields()
        refreshHeader()
        refreshPreview()
    }

    private fun loadRecipeIntoFields() {
        val r = Recipes.get(this, currentPrinter(), currentLabelMm(), symbology)
        lengthsField.setText(LabelParams.trim(r.lengthMm))
        reductionsField.setText(LabelParams.trim(r.reductionMm))
        offsetsField.setText(LabelParams.trim(r.offsetMm))
        densityBoxes.forEachIndexed { i, box -> box.isChecked = i + 1 == r.density }
    }

    private fun refreshHeader() {
        val printer = currentPrinter()
        val mode = PrintSettings.labelMode(this)
        val labelMm = currentLabelMm()
        val labelText = if (mode == PrintSettings.LABEL_AUTO) {
            if (PrintSettings.detectedLabelMm(this) != null) "$labelMm mm (detectada por el chip)"
            else "$labelMm mm (aún sin detectar; se detecta al imprimir)"
        } else "$labelMm mm (fija)"
        headerText.text = "Calibración de impresión directa · ${printer.displayName}\nEtiqueta: $labelText"
        val r = Recipes.get(this, printer, labelMm, symbology)
        val origin = if (Recipes.isCustom(this, printer, labelMm, symbology)) "ajustada" else "de fábrica"
        recipeText.text = "IMPRIMIR USA: ${printer.name} · $labelMm MM · ${symbology.label}\n→ ${r.describe()} ($origin)"
        paintSelectors()
    }

    private fun applyRecipe() {
        try {
            val lengths = parseList(lengthsField, "largo de barras")
            val reductions = parseList(reductionsField, "reducción de barras")
            val offsets = parseList(offsetsField, "corrimiento")
            val densities = densityBoxes.mapIndexedNotNull { i, box -> if (box.isChecked) i + 1 else null }
            require(lengths.size == 1 && reductions.size == 1 && offsets.size == 1) {
                "Para APLICAR deja un solo valor en largo, reducción y corrimiento."
            }
            require(densities.size == 1) { "Para APLICAR marca una sola densidad." }
            val printer = currentPrinter()
            val labelMm = currentLabelMm()
            val recipe = Recipe(lengths[0], reductions[0], offsets[0], densities[0])
            // Valida que quepa antes de guardar.
            LabelRenderer.renderLandscape(
                buildJobs(1).first().copy(
                    barsLengthMm = recipe.lengthMm, reductionMm = recipe.reductionMm,
                    offsetMm = recipe.offsetMm, density = recipe.density,
                )
            ).recycle()
            Recipes.save(this, printer, labelMm, symbology, recipe)
            refreshHeader()
            statusText.text = "Listo: IMPRIMIR usará ${recipe.describe()} con ${printer.name}, etiqueta de $labelMm mm y ${symbology.label}."
        } catch (e: Exception) {
            statusText.text = e.message ?: "Revisa los valores."
        }
    }

    private fun confirmResetRecipe() {
        val printer = currentPrinter()
        val labelMm = currentLabelMm()
        val factory = Recipes.factory(printer, labelMm, symbology)
        AlertDialog.Builder(this)
            .setTitle("RESTABLECER")
            .setMessage("¿Regresar la receta de ${printer.name} · $labelMm mm · ${symbology.label} a la de fábrica (${factory.describe()})?")
            .setPositiveButton("RESTABLECER") { _, _ ->
                Recipes.reset(this, printer, labelMm, symbology)
                onSelectorChanged()
                statusText.text = "Receta restablecida: ${Recipes.get(this, printer, labelMm, symbology).describe()}."
            }
            .setNegativeButton("CANCELAR", null)
            .show()
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Neu.LAVENDER)
        setPadding(0, dp(10), 0, dp(2))
    }

    private fun field(parent: LinearLayout, title: String, type: Int, value: String, hint: String? = null): EditText {
        parent.addView(label(title))
        val edit = EditText(this).apply {
            inputType = type
            setText(value)
            this.hint = hint
            textSize = 17f
            setTextColor(ink)
            setHintTextColor(Neu.HINT)
            setSingleLine(true)
            background = rounded(Color.parseColor("#28293F"), Color.parseColor("#22233A"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        parent.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return edit
    }

    private fun check(parent: LinearLayout, text: String, checked: Boolean): CheckBox {
        val box = CheckBox(this).apply {
            this.text = text
            isChecked = checked
            textSize = 15f
            setTextColor(ink)
            setOnCheckedChangeListener { _, _ -> refreshPreview() }
        }
        parent.addView(box)
        return box
    }

    private fun button(text: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        // Índigo = acción; marrón claro de antes = tecla de goma oscura; verde/rojo se quedan.
        val dark = color == Color.parseColor("#8A6A52")
        setTextColor(if (dark) Neu.TEXT else Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        background = if (dark) rounded(Color.parseColor("#35365C"), Color.parseColor("#3D3E66"))
            else rounded(color, color)
        stateListAnimator = null
        setPadding(dp(16), dp(8), dp(16), dp(8))
        setOnClickListener { onClick() }
    }

    private fun buttonParams(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
    ).apply { topMargin = dp(top) }

    private fun rounded(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(10).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun decimalInput() = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL

    private fun dp(value: Int) = Math.round(value * resources.displayMetrics.density)

    // ------------------------------------------------------------------ trabajos

    /** Todas las combinaciones pedidas: largo × reducción × densidad. */
    private fun buildJobs(firstId: Int): List<LabelParams> {
        var code = codeField.text.toString().trim()
        require(code.isNotEmpty() && code.all { it in '0'..'9' }) { "El código debe tener solo dígitos." }
        var eanSpec: DirectLabels.Spec? = null
        if (symbology == Symbology.EAN) {
            require(code.length == 12 || code.length == 13) { "El EAN-13 lleva 12 o 13 cifras." }
            if (code.length == 12) code = Ean13Codec.appendCheckDigit(code)
            eanSpec = DirectLabels.forBarcode(code, code, BarcodeKind.EAN13, false)
        }
        val auto = PrintSettings.labelMode(this) == PrintSettings.LABEL_AUTO
        val labelMm = currentLabelMm().toDouble()
        val densities = densityBoxes.mapIndexedNotNull { i, box -> if (box.isChecked) i + 1 else null }
        require(densities.isNotEmpty()) { "Elige al menos una densidad." }
        val lengths = parseList(lengthsField, "largo de barras")
        val reductions = parseList(reductionsField, "reducción de barras")
        val offsets = parseList(offsetsField, "corrimiento")
        val height = parseOne(heightField, "alto de barras")
        val numberHeight = parseOne(numberHeightField, "alto del número")

        val jobs = ArrayList<LabelParams>()
        var id = firstId
        for (length in lengths) for (reduction in reductions) for (offset in offsets) for (density in densities) {
            jobs.add(
                LabelParams(
                    id = id++, payload = code, density = density,
                    barsLengthMm = length, barsHeightMm = height, reductionMm = reduction,
                    dither = ditherBox.isChecked, showNumber = numberBox.isChecked,
                    numberHeightMm = numberHeight, showParams = paramsBox.isChecked,
                    offsetMm = offset,
                    printer = PrintSettings.printer(this),
                    labelMm = labelMm,
                    autoLabel = auto,
                    symbology = symbology,
                    widths = eanSpec?.widths,
                    text = eanSpec?.text,
                )
            )
        }
        require(jobs.size <= MAX_JOBS) { "Son ${jobs.size} etiquetas; el máximo por tanda es $MAX_JOBS." }
        return jobs
    }

    private fun parseList(field: EditText, name: String): List<Double> {
        val values = field.text.toString().split(',', ';', ' ')
            .map { it.trim() }.filter { it.isNotEmpty() }
            .map { it.toDoubleOrNull() ?: throw IllegalArgumentException("Valor inválido en $name: \"$it\".") }
        require(values.isNotEmpty()) { "Escribe al menos un valor de $name." }
        return values.distinct()
    }

    private fun parseOne(field: EditText, name: String): Double =
        field.text.toString().trim().toDoubleOrNull() ?: throw IllegalArgumentException("Valor inválido en $name.")

    private fun refreshPreview() {
        if (!::historyList.isInitialized) return
        try {
            val jobs = buildJobs(history.nextId())
            jobs.forEach { LabelRenderer.renderLandscape(it).recycle() } // valida todas
            val first = LabelRenderer.renderLandscape(jobs.first())
            val scaled = Bitmap.createScaledBitmap(first, first.width * 3, first.height * 3, false)
            first.recycle()
            preview.setImageBitmap(scaled)
            countText.text = if (jobs.size == 1) "Se imprimirá 1 etiqueta." else "Se imprimirán ${jobs.size} etiquetas."
            countText.setTextColor(ink)
            printButton.isEnabled = printJob?.isActive != true
        } catch (e: Exception) {
            preview.setImageDrawable(null)
            countText.text = e.message ?: "Revisa los valores."
            countText.setTextColor(Neu.BAD)
            printButton.isEnabled = false
        }
    }

    // ------------------------------------------------------------------ impresión

    private fun onPrintClicked() {
        val missing = requiredPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_BLUETOOTH)
            return
        }
        startPrinting()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_BLUETOOTH) return
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startPrinting()
        } else {
            statusText.text = "Sin el permiso de Dispositivos cercanos no se puede hablar con la impresora."
        }
    }

    private fun requiredPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun startPrinting() {
        if (printJob?.isActive == true) return
        val jobs = try {
            val probe = buildJobs(history.nextId())
            buildJobs(history.reserveIds(probe.size))
        } catch (e: Exception) {
            statusText.text = e.message
            return
        }
        saveForm()
        logLines.clear()
        log("Cornucopia ${appVersion()} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        log("Permisos: " + requiredPermissions().joinToString { it.substringAfterLast('.') + "=" + (checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED) })
        printButton.isEnabled = false
        printJob = scope.launch {
            var printed = 0
            try {
                PrintSession(this@CalibracionActivity, scope).printAll(jobs, object : PrintSession.Listener {
                    override fun onStatus(message: String) {
                        statusText.text = message
                        log(message)
                    }

                    override fun onLog(line: String) = log(line)

                    override fun onPrinted(params: LabelParams) {
                        printed++
                        history.add(
                            HistoryEntry(params.id, System.currentTimeMillis(), params.summary(), params.payload, null)
                        )
                        refreshHistory()
                    }
                })
                statusText.text = "Listo: se imprimieron $printed de ${jobs.size}. Escanéalas y marca el resultado abajo."
            } catch (e: Exception) {
                statusText.text = "Se imprimieron $printed de ${jobs.size}. " + PrintSession.friendlyMessage(e)
                log("ERROR " + PrintSession.technicalDetail(e))
            } finally {
                printButton.isEnabled = true
                refreshHeader()
                refreshPreview()
            }
        }
    }

    private fun log(line: String) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runOnUiThread { log(line) }; return
        }
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        logLines.add("$time $line")
        while (logLines.size > 60) logLines.removeAt(0)
        logText.text = logLines.joinToString("\n")
    }

    private fun appVersion(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull() ?: "?"

    // ------------------------------------------------------------------ historial

    private fun refreshHistory() {
        historyList.removeAllViews()
        val entries = history.all()
        if (entries.isEmpty()) {
            historyList.addView(TextView(this).apply {
                text = "Todavía no hay pruebas."
                setTextColor(ink)
                setPadding(0, dp(8), 0, 0)
            })
            return
        }
        val format = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        for (entry in entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = rounded(
                    when (entry.reads) {
                        true -> Color.parseColor("#2F4A43")
                        false -> Color.parseColor("#4D2F3E")
                        null -> Color.parseColor("#323356")
                    },
                    Color.parseColor("#3D3E66")
                )
            }
            row.addView(TextView(this).apply {
                text = entry.summary
                textSize = 16f
                typeface = Typeface.MONOSPACE
                setTextColor(ink)
            })
            row.addView(TextView(this).apply {
                text = "${entry.payload} · ${format.format(Date(entry.time))}"
                textSize = 12f
                setTextColor(Neu.MUTED)
            })
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            val readsButton = button(if (entry.reads == true) "✓ LEE" else "LEE", Color.parseColor("#3E7D3A")) {
                history.setReads(entry.id, if (entry.reads == true) null else true); refreshHistory()
            }
            val failsButton = button(if (entry.reads == false) "✗ NO LEE" else "NO LEE", Color.parseColor("#A0281E")) {
                history.setReads(entry.id, if (entry.reads == false) null else false); refreshHistory()
            }
            buttons.addView(readsButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) })
            buttons.addView(failsButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(6) })
            row.addView(buttons)
            historyList.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) })
        }
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("Borrar historial")
            .setMessage("¿Borrar todas las pruebas guardadas? La numeración sigue donde iba.")
            .setPositiveButton("BORRAR") { _, _ -> history.clear(); refreshHistory() }
            .setNegativeButton("CANCELAR", null)
            .show()
    }

    // ------------------------------------------------------------------ formulario

    private fun saveForm() {
        getSharedPreferences(FORM_PREFS, MODE_PRIVATE).edit()
            .putString("code", codeField.text.toString())
            .putString("lengths", lengthsField.text.toString())
            .putString("reductions", reductionsField.text.toString())
            .putString("offsets", offsetsField.text.toString())
            .putString("height", heightField.text.toString())
            .putString("numberHeight", numberHeightField.text.toString())
            .putString("densities", densityBoxes.mapIndexedNotNull { i, b -> if (b.isChecked) i + 1 else null }.joinToString(","))
            .putBoolean("dither", ditherBox.isChecked)
            .putBoolean("number", numberBox.isChecked)
            .putBoolean("params", paramsBox.isChecked)
            .apply()
        codes[symbology] = codeField.text.toString()
        getSharedPreferences(FORM_PREFS, MODE_PRIVATE).edit()
            .putString("sym", symbology.name)
            .putString("code_CODE128", codes[Symbology.CODE128])
            .putString("code_EAN", codes[Symbology.EAN])
            .apply()
    }

    private fun restoreForm() {
        val p = getSharedPreferences(FORM_PREFS, MODE_PRIVATE)
        symbology = runCatching { Symbology.valueOf(p.getString("sym", "CODE128")!!) }.getOrDefault(Symbology.CODE128)
        p.getString("code_CODE128", null)?.let { codes[Symbology.CODE128] = it }
        p.getString("code_EAN", null)?.let { codes[Symbology.EAN] = it }
        codeField.setText(codes[symbology] ?: p.getString("code", null) ?: defaultCode(symbology))
        p.getString("lengths", null)?.let { lengthsField.setText(it) }
        p.getString("reductions", null)?.let { reductionsField.setText(it) }
        p.getString("offsets", null)?.let { offsetsField.setText(it) }
        p.getString("height", null)?.let { heightField.setText(it) }
        p.getString("numberHeight", null)?.let { numberHeightField.setText(it) }
        val densities = (p.getString("densities", null) ?: "1,2,3").split(',').mapNotNull { it.toIntOrNull() }
        densityBoxes.forEachIndexed { i, box -> box.isChecked = (i + 1) in densities }
        ditherBox.isChecked = p.getBoolean("dither", true)
        numberBox.isChecked = p.getBoolean("number", true)
        paramsBox.isChecked = p.getBoolean("params", true)
        formReady = true
    }

    private companion object {
        const val REQUEST_BLUETOOTH = 41
        const val MAX_JOBS = 30
        const val FORM_PREFS = "cornucopia_form"
    }
}
