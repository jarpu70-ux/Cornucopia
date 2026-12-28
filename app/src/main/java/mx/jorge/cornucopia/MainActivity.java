package mx.jorge.cornucopia;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import java.io.OutputStream;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private enum Origin { HOME, T1, T12, T13, T2, T3 }

    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private CatalogStore catalog;
    private GmsBarcodeScanner scanner;
    private Uri lastSavedImage;
    private Runnable currentBackAction;
    /** Lector Steren (teclado USB): junta sus teclas y entrega el código leído. */
    final ScannerInput scannerInput = new ScannerInput(text -> {
        onScannerRead(text);
        return kotlin.Unit.INSTANCE;
    });
    /** Pantalla que recibe las lecturas del lector (INGRESAR PRODUCTO); null = ventana emergente. */
    private Consumer<ScanCode.Read> scanTarget;
    private AlertDialog scanPopup;
    /** Código leído en CALIBRACIÓN que se muestra aquí. */
    static final String EXTRA_SCAN = "mx.jorge.cornucopia.SCAN";
    private DirectPrinter directPrinter;
    private Runnable pendingAfterPermission;
    private static final int REQUEST_BLUETOOTH = 41;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            pendingPhoto = savedInstanceState.getParcelable("pendingPhoto");
            photoProductId = savedInstanceState.getString("photoProductId");
            restoreIntake(savedInstanceState);
        }
        catalog = new CatalogStore(this);
        // Respaldos automáticos a las 4:00 PM y 00:00 (y ponerse al día si se pasó alguno).
        BackupScheduler.schedule(this);
        background.execute(() -> BackupScheduler.catchUp(getApplicationContext()));
        directPrinter = new DirectPrinter(this);
        GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                        Barcode.FORMAT_EAN_13,
                        Barcode.FORMAT_EAN_8,
                        Barcode.FORMAT_UPC_A,
                        Barcode.FORMAT_UPC_E,
                        Barcode.FORMAT_CODE_128)
                .enableAutoZoom()
                .build();
        try {
            scanner = GmsBarcodeScanning.getClient(this, options);
        } catch (RuntimeException error) {
            scanner = null; // Teléfono sin servicios de Google: el resto de la app sigue.
        }
        showHome();
        if (savedInstanceState == null) handleLaunchIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
    }

    /** Botón REPETIR ÚLTIMA del widget, o un botón de la banda tocado en CALIBRACIÓN. */
    private void handleLaunchIntent(Intent intent) {
        if (intent == null) return;
        if (handleWidgetIntent(intent)) return;
        String scan = intent.getStringExtra(EXTRA_SCAN);
        if (scan != null) {
            intent.removeExtra(EXTRA_SCAN);
            onScannerRead(scan);
            return;
        }
        String nav = intent.getStringExtra(EXTRA_NAV);
        if (nav != null) {
            intent.removeExtra(EXTRA_NAV);
            try {
                onNavSelected(NavBar.Tab.valueOf(nav));
            } catch (IllegalArgumentException ignored) {
                showHome();
            }
            return;
        }
        if (!CornucopiaWidget.ACTION_REPEAT_LAST.equals(intent.getAction())) return;
        intent.setAction(null);
        if (directPrinter.isBusy()) {
            toast("Ya hay una impresión en curso.");
            return;
        }
        repeatLastPrint();
    }

    @Override
    protected void onResume() {
        super.onResume();
        CornucopiaWidget.updateAll(this);
        // Al volver (por ejemplo de CALIBRACIÓN) el estado pudo cambiar.
        if (currentBackAction == null) showHome();
        // 1.29: si hay reloj, que tenga el Catálogo al día (solo se manda si cambió).
        // 1.30: también las secciones T; cada cambio en el catálogo se manda solo.
        WatchLink.listenCatalog(this);
        WatchLink.catalogChanged(this);
        maybeAskBackgroundForWatch();
    }

    /**
     * 1.29: una sola vez, cuando ya se conectó el reloj. Sin ahorro de batería, Android deja
     * que Cornucopia imprima lo que pide el reloj aunque la app esté cerrada.
     */
    private void maybeAskBackgroundForWatch() {
        if (!WatchLink.watchSeen(this) || WatchLink.backgroundAsked(this)) return;
        android.os.PowerManager power = getSystemService(android.os.PowerManager.class);
        if (power == null || power.isIgnoringBatteryOptimizations(getPackageName())) return;
        WatchLink.setBackgroundAsked(this);
        dialogBuilder()
                .setTitle("RELOJ CONECTADO")
                .setMessage("PARA IMPRIMIR DESDE EL RELOJ AUNQUE CORNUCOPIA ESTÉ CERRADA, "
                        + "PERMITE QUE FUNCIONE EN SEGUNDO PLANO (BATERÍA: SIN RESTRICCIONES).")
                .setPositiveButton("PERMITIR", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        try {
                            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        } catch (Exception ignored) {
                            toast("Abre Ajustes › Apps › Cornucopia › Batería › Sin restricciones.");
                        }
                    }
                })
                .setNegativeButton("AHORA NO", null)
                .show();
    }

    @Override
    protected void onDestroy() {
        background.shutdownNow();
        directPrinter.release();
        super.onDestroy();
    }

    /**
     * Botones del widget del Catálogo: abrir la ficha de un producto, abrir lo que coincide con
     * un código escaneado o agregarlo a una sección (formulario con las cifras repartidas).
     */
    private boolean handleWidgetIntent(Intent intent) {
        String action = intent.getAction();
        if (WidgetState.ACTION_OPEN_PRODUCT.equals(action)) {
            intent.setAction(null);
            CatalogStore.ScannedItem item = catalog.findScanned(intent.getStringExtra(WidgetState.EXTRA_PRODUCT_ID));
            if (item != null) showScannedProduct(item);
            else toast("El producto ya no está en el catálogo.");
            return true;
        }
        if (WidgetState.ACTION_OPEN_MATCH.equals(action)) {
            intent.setAction(null);
            WidgetState.clearScan(this);
            CatalogWidget.refresh(this);
            String section = intent.getStringExtra(WidgetState.EXTRA_SECTION);
            String id = intent.getStringExtra(WidgetState.EXTRA_PRODUCT_ID);
            if (section != null && id != null) openMatch(new ScanCode.Match(section, id, ""));
            return true;
        }
        if (WidgetState.ACTION_ADD_SCANNED.equals(action)) {
            intent.setAction(null);
            WidgetState.clearScan(this);
            CatalogWidget.refresh(this);
            String section = intent.getStringExtra(WidgetState.EXTRA_SECTION);
            String payload = intent.getStringExtra(WidgetState.EXTRA_PAYLOAD);
            String kind = intent.getStringExtra(WidgetState.EXTRA_KIND);
            if (section == null || payload == null || kind == null) return true;
            try {
                addScannedRead(section, new ScanCode.Read(BarcodeKind.valueOf(kind), payload));
            } catch (IllegalArgumentException error) {
                showAlert("No se pudo agregar", message(error));
            }
            return true;
        }
        return false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        // El widget del Catálogo refleja lo que cambió en la app.
        CatalogWidget.refresh(this);
    }

    /** Las teclas del lector Steren no llegan a la pantalla: se juntan y se entrega el código. */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (scannerInput.handle(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (currentBackAction != null) currentBackAction.run();
        else super.onBackPressed();
    }

    private void showHome() {
        currentBackAction = null;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(32));
        content.setBackgroundColor(Neu.BG);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo_nautilus);
        logo.setAdjustViewBounds(true);
        logo.setContentDescription("CORNUCOPIA");
        // Encabezado: logo al centro y la lupa (búsqueda general) en la esquina superior derecha.
        android.widget.FrameLayout header = new android.widget.FrameLayout(this);
        header.addView(logo, new android.widget.FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER_HORIZONTAL));
        android.widget.ImageButton searchButton = new android.widget.ImageButton(this);
        searchButton.setImageResource(R.drawable.ic_search);
        searchButton.setColorFilter(Neu.TEXT);
        searchButton.setScaleType(ImageView.ScaleType.FIT_CENTER);
        searchButton.setPadding(dp(10), dp(10), dp(10), dp(10));
        // Sin relieve ni borde: solo la lupa, con un destello suave al tocarla.
        searchButton.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, null));
        searchButton.setContentDescription("BUSCAR");
        searchButton.setOnClickListener(v -> showGlobalSearch());
        header.addView(searchButton, new android.widget.FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END));
        LinearLayout.LayoutParams headerParams = matchWrap();
        headerParams.setMargins(0, 0, 0, dp(6));
        content.addView(header, headerParams);

        TextView title = new TextView(this);
        title.setText("CORNUCOPIA");
        title.setTextSize(28f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(.08f);
        title.setTextColor(Neu.TEXT);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setPadding(0, 0, 0, dp(4));
        content.addView(title, matchWrap());

        TextView intro = body("Genera, guarda e imprime tus códigos.");
        intro.setTextColor(Neu.MUTED);
        intro.setGravity(Gravity.CENTER);
        content.addView(intro);

        addPrinterStatusCard(content);

        // HISTORIAL (antes REPETIR ÚLTIMA IMPRESIÓN): ahí está la última etiqueta para repetirla.
        PrintLog.Request last = PrintLog.lastRequest(this);
        Button history = primaryButton(last == null ? "Historial" : "Historial\nÚltima: " + lastLabel(last));
        history.setTextSize(13f);
        history.setMaxLines(2);
        android.graphics.drawable.Drawable clock = getDrawable(R.drawable.ic_clock).mutate();
        clock.setTint(Color.WHITE);
        clock.setBounds(0, 0, dp(22), dp(22));
        // Texto centrado: un espacio invisible del mismo tamaño que el reloj del otro lado.
        android.graphics.drawable.ColorDrawable balance = new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT);
        balance.setBounds(0, 0, dp(22), dp(22));
        history.setCompoundDrawablesRelative(clock, null, balance, null);
        history.setCompoundDrawablePadding(dp(12));
        history.setGravity(Gravity.CENTER);
        history.setOnClickListener(v -> showHistory());
        content.addView(history);

        // Cuatro botones de metal liso, sin nombre, del tamaño de los rectángulos de antes:
        // T1 (carpeta con T1, T1.2 y T1.3), T2, T3 y Catálogo.
        View t1 = metalButton(R.drawable.home_metal_plata, R.drawable.home_t1, "T1", v -> showT1Folder());
        View t2 = metalButton(R.drawable.home_metal_azul, R.drawable.home_t2, "T2", v -> showT2Products(catalog.getT2()));
        View t3 = metalButton(R.drawable.home_metal_plata, R.drawable.home_t3, "T3", v -> showT3Products(catalog.getT3()));
        View scannedCatalog = metalButton(R.drawable.home_metal_plata, R.drawable.home_catalogo, "CATÁLOGO", v -> showScannedCatalog());
        addMetalRow(content, t1, t2);
        addMetalRow(content, t3, scannedCatalog);
        navTab = NavBar.Tab.HOME;
        setScreen(content);
    }

    /** Alto visible de los botones de metal: el mismo de los rectángulos de antes (70dp menos la sombra). */
    static final int METAL_HEIGHT_DP = 56;

    /** Botón rectangular de metal liso: fondo de metal y el dibujo encima sin deformarse. */
    private View metalButton(int metalRes, int imageRes, String label, View.OnClickListener action) {
        android.widget.ImageButton button = new android.widget.ImageButton(this);
        final float radius = dp(15);
        button.setBackground(roundedMetal(metalRes, radius));
        button.setImageResource(imageRes);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(label);
        // Esquinas redondeadas, sombra con la forma del botón y destello al tocarlo.
        button.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        button.setClipToOutline(true);
        button.setElevation(dp(6));
        android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
        mask.setCornerRadius(radius);
        mask.setColor(Color.WHITE);
        button.setForeground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x40000000), null, mask));
        button.setOnClickListener(action);
        return button;
    }

    private final android.util.SparseArray<android.graphics.Bitmap> metalBitmaps = new android.util.SparseArray<>();

    /** Fondo de metal estirado al tamaño del botón, con las esquinas redondeadas dibujadas (no solo recortadas). */
    private android.graphics.drawable.Drawable roundedMetal(int res, final float radius) {
        android.graphics.Bitmap cached = metalBitmaps.get(res);
        if (cached == null) {
            cached = android.graphics.BitmapFactory.decodeResource(getResources(), res);
            metalBitmaps.put(res, cached);
        }
        final android.graphics.Bitmap bmp = cached;
        final android.graphics.BitmapShader shader = new android.graphics.BitmapShader(bmp,
                android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
        final android.graphics.Paint paint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        paint.setShader(shader);
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Matrix matrix = new android.graphics.Matrix();
            private final android.graphics.RectF rect = new android.graphics.RectF();

            @Override
            public void draw(android.graphics.Canvas canvas) {
                android.graphics.Rect b = getBounds();
                if (b.isEmpty()) return;
                matrix.setScale(b.width() / (float) bmp.getWidth(), b.height() / (float) bmp.getHeight());
                matrix.postTranslate(b.left, b.top);
                shader.setLocalMatrix(matrix);
                rect.set(b);
                canvas.drawRoundRect(rect, radius, radius, paint);
            }

            @Override
            public void getOutline(android.graphics.Outline outline) {
                outline.setRoundRect(getBounds(), radius);
            }

            @Override
            public void setAlpha(int alpha) { paint.setAlpha(alpha); }

            @Override
            public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); }

            @Override
            public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    /** Dos botones por fila, alineados con las orillas visibles de los demás botones. */
    private void addMetalRow(LinearLayout content, View left, View right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        int m = Neu.marginPx(this);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, dp(METAL_HEIGHT_DP), 1f);
        l.setMargins(m, 0, m, 0);
        LinearLayout.LayoutParams r = new LinearLayout.LayoutParams(0, dp(METAL_HEIGHT_DP), 1f);
        r.setMargins(m, 0, m, 0);
        row.addView(left, l);
        row.addView(right, r);
        LinearLayout.LayoutParams rowParams = matchWrap();
        rowParams.setMargins(0, dp(14), 0, 0);
        content.addView(row, rowParams);
    }

    /** Carpeta T1: abre T1, T1.2 o T1.3. */
    private void showT1Folder() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));
        AlertDialog folder = dialogBuilder()
                .setTitle("T1")
                .setView(box)
                .setNegativeButton("CERRAR", null)
                .create();
        Button t1 = primaryButton("T1\nCODE 128");
        t1.setOnClickListener(v -> { folder.dismiss(); showT1Products(catalog.getT1()); });
        Button t12 = primaryButton("T1.2\nCODE 128");
        t12.setOnClickListener(v -> { folder.dismiss(); showT12Products(catalog.getT12()); });
        Button t13 = primaryButton("T1.3\nCODE 128");
        t13.setOnClickListener(v -> { folder.dismiss(); showT13Products(catalog.getT13()); });
        for (Button b : new Button[]{t1, t12, t13}) {
            tile(b, R.drawable.ic_barcode);
            b.setMaxLines(2);
            b.setTextSize(13f);
            b.setMinHeight(dp(70));
            box.addView(b, matchWrap());
        }
        folder.show();
    }

    /** Botón del inicio: tecla de goma con su ícono en un pozo hundido. */
    private void tile(Button b, int iconRes) {
        b.setBackground(Neu.button(this, false, 20f));
        b.setTextColor(Neu.TEXT);
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(Neu.iconWell(this, iconRes), null, null, null);
        b.setCompoundDrawablePadding(dp(10));
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    }

    // ------------------------------------------------------------ historial y repetir

    private String lastLabel(PrintLog.Request r) {
        String name = r.name == null || r.name.trim().isEmpty() ? r.displayCode : r.name;
        return upper(name) + " · " + r.densitiesText();
    }

    /** Abre el diálogo de impresión con el último producto (con vista previa). */
    private void repeatLastPrint() {
        PrintLog.Request last = PrintLog.lastRequest(this);
        if (last == null) {
            toast("Todavía no hay una impresión para repetir.");
            return;
        }
        showPrintDialog(last.name, last.payload, last.displayCode, last.kind, last.t12, last.original, last.startB,
                upper(last.name.isEmpty() ? last.displayCode : last.name), last.densities, null);
    }

    private void showHistory() {
        currentBackAction = this::showHome;
        LinearLayout content = screen("Historial");
        List<PrintLog.Entry> entries = PrintLog.entries(this);
        if (entries.isEmpty()) {
            content.addView(body("Todavía no hay impresiones directas registradas."));
        } else {
            content.addView(body("Últimas " + entries.size() + " impresiones. Toca una para volver a imprimirla."));
            for (PrintLog.Entry entry : entries) {
                String mark = entry.ok ? "✓ " : "✗ ";
                Button item = entry.ok ? primaryButton(mark + entry.title()) : secondaryButton(mark + entry.title());
                item.setTextSize(13f);
                content.addView(item);
                TextView details = body(upper(entry.details));
                details.setTextSize(11f);
                details.setTextColor(entry.ok ? Neu.MUTED : Neu.WARN);
                details.setPadding(dp(6), 0, dp(6), dp(6));
                content.addView(details);
                PrintLog.Request r = entry.request;
                if (r == null) {
                    item.setEnabled(false);
                } else {
                    item.setOnClickListener(v -> showPrintDialog(r.name, r.payload, r.displayCode, r.kind,
                            r.t12, r.original, r.startB, upper(r.name.isEmpty() ? r.displayCode : r.name), r.densities, null));
                }
            }
            Button clear = secondaryButton("Borrar historial");
            clear.setOnClickListener(v -> dialogBuilder()
                    .setTitle("BORRAR HISTORIAL")
                    .setMessage("SE BORRA LA LISTA DE IMPRESIONES. LOS PRODUCTOS NO SE TOCAN.")
                    .setPositiveButton("BORRAR", (d, w) -> {
                        PrintLog.clear(this);
                        showHistory();
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show());
            content.addView(clear);
        }
        setScreen(content);
    }

    // ------------------------------------------------------------ respaldo del catálogo

    private static final int REQUEST_EXPORT = 51;
    private static final int REQUEST_IMPORT = 52;
    private static final int REQUEST_IMAGE_ADD = 53;
    private static final int REQUEST_IMAGE_VERIFY = 54;
    private static final int REQUEST_PHOTO_VERIFY = 55;
    private android.net.Uri pendingPhoto;
    private static final int REQUEST_PHOTO_DETAILS = 56;
    private static final int REQUEST_PRODUCT_PHOTO_CAMERA = 57;
    private static final int REQUEST_PRODUCT_PHOTO_PICK = 58;
    /** Producto del Catálogo al que se le está poniendo foto. */
    private String photoProductId;
    /** Barras medidas del último código agregado desde una imagen (para DETALLES). */
    private List<Integer> scannedSymbols;
    private String scannedSymbolsPayload;
    /** Código cuyo armado se está midiendo con una foto. */
    private BarcodeKind detailsKind;
    private String detailsPayload;

    // ------------------------------------------------------------ códigos desde imágenes

    private void pickImage(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(Intent.createChooser(intent, "ELIGE UNA IMAGEN"), requestCode);
    }

    private void chooseVerifySource() {
        dialogBuilder()
                .setTitle("VERIFICAR CALIDAD")
                .setMessage("Toma una foto cercana, derecha y bien enfocada de la etiqueta. "
                        + "Si la pones sobre un fondo oscuro, también se mide su tamaño.")
                .setPositiveButton("TOMAR FOTO", (d, w) -> takeVerifyPhoto())
                .setNeutralButton("ELEGIR IMAGEN", (d, w) -> pickImage(REQUEST_IMAGE_VERIFY))
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void takeVerifyPhoto() {
        takePhoto(REQUEST_PHOTO_VERIFY, "VERIFICAR_");
    }

    private void takePhoto(int requestCode, String prefix) {
        takePhoto(requestCode, prefix, "Pictures/Cornucopia/Verificar");
    }

    private void takePhoto(int requestCode, String prefix, String folder) {
        try {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, prefix + System.currentTimeMillis() + ".jpg");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, folder);
            pendingPhoto = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, pendingPhoto);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, requestCode);
        } catch (Exception error) {
            showAlert("No se pudo abrir la cámara", message(error));
        }
    }

    private void handleImage(android.net.Uri uri, boolean verify) {
        toast("Buscando el código en la imagen…");
        runAsync(() -> {
            android.graphics.Bitmap bitmap = BarcodeImage.load(this, uri);
            BarcodeImage.Decoded decoded = BarcodeImage.decode(bitmap);
            if (decoded == null) return null;
            // También al agregar: se miden las barras para saber el armado (DETALLES).
            return new Object[]{decoded, BarcodeImage.verify(this, decoded)};
        }, result -> {
            if (result == null) {
                showAlert("No se encontró un código",
                        "No se pudo leer ningún CODE 128, EAN-13, EAN-8 o UPC en la imagen. "
                                + "Prueba con una imagen más nítida o más cercana.");
                return;
            }
            BarcodeImage.Decoded decoded = (BarcodeImage.Decoded) result[0];
            BarcodeImage.Report report = (BarcodeImage.Report) result[1];
            if (verify) showVerifyReport(decoded, report);
            else {
                scannedSymbols = report.symbols;
                scannedSymbolsPayload = decoded.text;
                addDecoded(decoded);
            }
        });
    }

    private void addDecoded(BarcodeImage.Decoded decoded) {
        try {
            if (decoded.kind == BarcodeKind.EAN13) Ean13Codec.validate(decoded.text);
            else ZxingBarcodeRenderer.render(decoded.kind, decoded.text);
            continueScannedCode(decoded.kind, decoded.text);
        } catch (Exception error) {
            showAlert("Código no válido", message(error));
        }
    }

    private void showVerifyReport(BarcodeImage.Decoded decoded, BarcodeImage.Report report) {
        currentBackAction = this::showHome;
        LinearLayout content = screen("Verificación");

        ImageView image = new ImageView(this);
        image.setImageBitmap(report.preview);
        image.setAdjustViewBounds(true);
        content.addView(image, matchWrap());

        TextView verdict = body(report.verdict);
        verdict.setTextSize(18f);
        verdict.setTypeface(Typeface.DEFAULT_BOLD);
        verdict.setTextColor(levelColor(report.verdictLevel));
        verdict.setPadding(0, dp(12), 0, dp(8));
        content.addView(verdict);

        for (BarcodeImage.Line line : report.lines) {
            String mark;
            switch (line.level) {
                case OK: mark = "✓ "; break;
                case WARN: mark = "⚠ "; break;
                case BAD: mark = "✗ "; break;
                default: mark = "• ";
            }
            TextView item = body(mark + line.text);
            item.setTextSize(13f);
            item.setTextColor(levelColor(line.level));
            item.setPadding(0, dp(3), 0, dp(3));
            content.addView(item);
        }

        Button add = primaryButton("Agregar al catálogo");
        add.setOnClickListener(v -> addDecoded(decoded));
        content.addView(add);

        Button again = accentButton("Verificar otra");
        again.setOnClickListener(v -> chooseVerifySource());
        content.addView(again);

        setScreen(content);
    }

    /** Ventana DETALLES de un código escaneado. */
    private void showCodeDetails(BarcodeKind kind, String payload, List<Integer> symbols) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(6), dp(22), dp(4));
        for (CodeDetails.Line line : CodeDetails.analyze(kind, payload, symbols, catalog)) {
            TextView t = body(line.text);
            t.setTextSize(13f);
            t.setTextColor(levelColor(line.level));
            t.setPadding(0, dp(6), 0, dp(6));
            box.addView(t);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog.Builder builder = dialogBuilder()
                .setTitle("DETALLES")
                .setView(scroll)
                .setNegativeButton("CERRAR", null);
        if (kind == BarcodeKind.CODE128 && symbols == null) {
            builder.setPositiveButton("VER ARMADO CON FOTO", (d, w) -> {
                detailsKind = kind;
                detailsPayload = payload;
                takePhoto(REQUEST_PHOTO_DETAILS, "ARMADO_");
            });
        }
        builder.show();
    }

    /** Mide las barras en la foto y vuelve a mostrar DETALLES con el armado real. */
    private void measureDetailsPhoto(android.net.Uri photo) {
        final BarcodeKind kind = detailsKind;
        final String payload = detailsPayload;
        toast("Midiendo las barras…");
        runAsync(() -> {
            android.graphics.Bitmap bitmap = BarcodeImage.load(this, photo);
            BarcodeImage.Decoded decoded = BarcodeImage.decode(bitmap);
            if (decoded == null) return null;
            return new Object[]{decoded, BarcodeImage.verify(this, decoded)};
        }, result -> {
            getContentResolver().delete(photo, null, null);
            if (result == null) {
                showAlert("No se encontró el código", "Toma la foto más cerca, derecha y bien enfocada.");
                return;
            }
            BarcodeImage.Decoded decoded = (BarcodeImage.Decoded) result[0];
            BarcodeImage.Report report = (BarcodeImage.Report) result[1];
            if (!payload.equals(decoded.text)) {
                showAlert("Es otro código", "La foto tiene " + decoded.text + ", no " + payload + ".");
                return;
            }
            if (report.symbols == null) {
                showAlert("No se pudieron medir las barras",
                        "Se leyó el código, pero no se distinguió cada barra. Prueba con más luz y más cerca.");
                return;
            }
            scannedSymbols = report.symbols;
            scannedSymbolsPayload = payload;
            showCodeDetails(kind, payload, report.symbols);
        });
    }

    private int levelColor(BarcodeImage.Level level) {
        switch (level) {
            case OK: return Neu.OK;
            case WARN: return Neu.WARN;
            case BAD: return Neu.BAD;
            default: return Neu.TEXT;
        }
    }

    private void showBackup() {
        currentBackAction = this::showHome;
        LinearLayout content = screen("Respaldo");
        navTab = NavBar.Tab.BACKUP;
        content.addView(body("Todo el catálogo (T1, T1.2, T1.3, T2, T3, Catálogo con sus fotos y Papelera) se guarda en un archivo; cada producto lleva su ubicación para volver a su sección al importar. "
                + "Úsalo para no perder tus productos si desinstalas la app o cambias de teléfono."));

        TextView auto = body(CatalogBackup.lastAutoBackupText(this));
        auto.setTextSize(12f);
        auto.setTypeface(Typeface.DEFAULT_BOLD);
        auto.setTextColor(Neu.MUTED);
        content.addView(auto);
        content.addView(body("La app guarda sola una copia a las 4:00 PM y a las 12:00 AM en Descargas/Cornucopia, si el catálogo cambió (aunque la app esté cerrada). Antes de importar guarda una copia de seguridad."));

        Button save = primaryButton("Guardar respaldo en…");
        save.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, CatalogBackup.suggestedFileName());
            startActivityForResult(intent, REQUEST_EXPORT);
        });
        content.addView(save);

        Button load = accentButton("Importar respaldo");
        load.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQUEST_IMPORT);
        });
        content.addView(load);

        setScreen(content);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PHOTO_DETAILS) {
            android.net.Uri photo = pendingPhoto;
            pendingPhoto = null;
            if (resultCode == RESULT_OK && photo != null && detailsPayload != null) measureDetailsPhoto(photo);
            else if (photo != null) getContentResolver().delete(photo, null, null);
            return;
        }
        if (requestCode == REQUEST_PRODUCT_PHOTO_CAMERA) {
            android.net.Uri photo = pendingPhoto;
            pendingPhoto = null;
            if (resultCode == RESULT_OK && photo != null && photoProductId != null) {
                saveProductPhoto(photoProductId, photo, true);
            } else if (photo != null) {
                getContentResolver().delete(photo, null, null);
            }
            return;
        }
        if (requestCode == REQUEST_PRODUCT_PHOTO_PICK) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null && photoProductId != null) {
                saveProductPhoto(photoProductId, data.getData(), false);
            }
            return;
        }
        if (requestCode == REQUEST_PHOTO_VERIFY) {
            android.net.Uri photo = pendingPhoto;
            pendingPhoto = null;
            if (resultCode == RESULT_OK && photo != null) handleImage(photo, true);
            else if (photo != null) getContentResolver().delete(photo, null, null);
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQUEST_IMAGE_ADD) {
            handleImage(data.getData(), false);
            return;
        }
        if (requestCode == REQUEST_IMAGE_VERIFY) {
            handleImage(data.getData(), true);
            return;
        }
        android.net.Uri uri = data.getData();
        if (requestCode == REQUEST_EXPORT) {
            try {
                CatalogBackup.writeTo(this, uri);
                toast("Respaldo guardado.");
            } catch (Exception error) {
                showAlert("No se pudo guardar el respaldo", message(error));
            }
        } else if (requestCode == REQUEST_IMPORT) {
            final CatalogBackup.Parsed parsed;
            try {
                parsed = CatalogBackup.read(this, uri);
            } catch (Exception error) {
                showAlert("No se pudo leer el respaldo", message(error));
                return;
            }
            dialogBuilder()
                    .setTitle("IMPORTAR RESPALDO")
                    .setMessage(upper(parsed.summary()) + "\n\nCOMBINAR agrega solo lo que te falte. "
                            + "REEMPLAZAR deja el catálogo igual al respaldo. "
                            + "Antes de cambiar nada se guarda una copia de lo actual en Descargas/Cornucopia.")
                    .setPositiveButton("COMBINAR", (d, w) -> finishImport(parsed, false))
                    .setNeutralButton("REEMPLAZAR", (d, w) -> dialogBuilder()
                            .setTitle("¿REEMPLAZAR TODO?")
                            .setMessage("El catálogo actual quedará igual al respaldo.")
                            .setPositiveButton("REEMPLAZAR", (d2, w2) -> finishImport(parsed, true))
                            .setNegativeButton("CANCELAR", null)
                            .show())
                    .setNegativeButton("CANCELAR", null)
                    .show();
        }
    }

    private void finishImport(CatalogBackup.Parsed parsed, boolean replace) {
        try {
            CatalogBackup.ImportResult result = CatalogBackup.importWithConflicts(this, parsed, replace);
            showHome();
            if (result.conflicts.isEmpty()) {
                showImportSummary(replace, result.changed, 0);
            } else {
                askReplace(result.changed, result.conflicts);
            }
        } catch (Exception error) {
            showAlert("No se pudo importar", message(error));
        }
    }

    /** COMBINAR: productos con el mismo nombre y otros valores. SÍ, NO o REVISAR (uno por uno). */
    private void askReplace(int added, List<CatalogBackup.Conflict> conflicts) {
        StringBuilder list = new StringBuilder();
        int shown = Math.min(conflicts.size(), 8);
        for (int i = 0; i < shown; i++) list.append("• ").append(conflicts.get(i).getLabel()).append('\n');
        if (conflicts.size() > shown) list.append("… Y ").append(conflicts.size() - shown).append(" MÁS\n");
        String intro = conflicts.size() == 1
                ? "1 PRODUCTO DEL RESPALDO YA EXISTE CON EL MISMO NOMBRE PERO OTROS VALORES:"
                : conflicts.size() + " PRODUCTOS DEL RESPALDO YA EXISTEN CON EL MISMO NOMBRE PERO OTROS VALORES:";
        dialogBuilder()
                .setTitle("¿SUSTITUIR?")
                .setMessage(intro + "\n\n" + list
                        + "\nSÍ: TOMAN LOS VALORES DEL RESPALDO.\nNO: SE QUEDAN COMO LOS TIENES.\nREVISAR: UNO POR UNO.")
                .setCancelable(false)
                .setPositiveButton("SÍ", (d, w) -> {
                    int replaced = 0;
                    for (CatalogBackup.Conflict c : conflicts) if (CatalogBackup.replaceWith(this, c)) replaced++;
                    showImportSummary(false, added, replaced);
                })
                .setNegativeButton("NO", (d, w) -> showImportSummary(false, added, 0))
                .setNeutralButton("REVISAR", (d, w) -> reviewConflict(conflicts, 0, added, 0))
                .show();
    }

    private void reviewConflict(List<CatalogBackup.Conflict> conflicts, int index, int added, int replaced) {
        if (index >= conflicts.size()) {
            showImportSummary(false, added, replaced);
            return;
        }
        CatalogBackup.Conflict c = conflicts.get(index);
        dialogBuilder()
                .setTitle("¿SUSTITUIR? (" + (index + 1) + " DE " + conflicts.size() + ")")
                .setMessage(c.getLabel() + "\n\nTUYO:\n" + c.getMineText() + "\n\nDEL RESPALDO:\n" + c.getIncomingText())
                .setCancelable(false)
                .setPositiveButton("SÍ", (d, w) -> reviewConflict(conflicts, index + 1, added,
                        replaced + (CatalogBackup.replaceWith(this, c) ? 1 : 0)))
                .setNegativeButton("NO", (d, w) -> reviewConflict(conflicts, index + 1, added, replaced))
                .show();
    }

    private void showImportSummary(boolean replace, int added, int replaced) {
        showHome();
        String text;
        if (replace) {
            text = "El catálogo quedó igual al respaldo.";
        } else if (added == 0 && replaced == 0) {
            text = "No había productos nuevos: ya tenías todo.";
        } else {
            text = (added == 1 ? "Se agregó 1 producto." : "Se agregaron " + added + " productos.")
                    + (replaced == 0 ? "" : replaced == 1 ? " Se sustituyó 1." : " Se sustituyeron " + replaced + ".");
        }
        showAlert("Respaldo importado", text);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingPhoto != null) outState.putParcelable("pendingPhoto", pendingPhoto);
        if (photoProductId != null) outState.putString("photoProductId", photoProductId);
        writeIntakeState(outState);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Si se sale de la app con un producto abierto, sus campos quedan guardados.
        if (editorAutoSave != null) editorAutoSave.run();
    }

    // ------------------------------------------------------------ editores: DESHACER y guardar al salir

    /** Guardado pendiente del producto abierto; se ejecuta al salir de su pantalla. */
    private Runnable editorAutoSave;

    /** Guarda el producto abierto (si lo hay) antes de cambiar de pantalla. */
    private void flushEditor() {
        Runnable pending = editorAutoSave;
        editorAutoSave = null;
        if (pending != null) pending.run();
    }

    private static JSONObject jsonOf(String... keysAndValues) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < keysAndValues.length; i += 2) o.put(keysAndValues[i], keysAndValues[i + 1]);
        } catch (Exception ignored) {}
        return o;
    }

    /** Campos de un producto ya existente abiertos en su editor. */
    private final class ProductForm {
        final String section;
        final String id;
        final JSONObject factory;
        final Consumer<JSONObject> saver;
        final java.util.LinkedHashMap<String, EditText> fields = new java.util.LinkedHashMap<>();
        JSONObject saved;

        ProductForm(String section, String id, JSONObject factory, Consumer<JSONObject> saver) {
            this.section = section;
            this.id = id;
            this.factory = factory;
            this.saver = saver;
        }

        ProductForm field(String key, EditText view) {
            fields.put(key, view);
            return this;
        }

        JSONObject read() {
            JSONObject o = new JSONObject();
            try {
                for (java.util.Map.Entry<String, EditText> e : fields.entrySet()) {
                    String text = e.getValue().getText().toString().trim();
                    o.put(e.getKey(), "name".equals(e.getKey()) ? upper(text) : text);
                }
            } catch (Exception ignored) {}
            return o;
        }

        void write(JSONObject values) {
            for (java.util.Map.Entry<String, EditText> e : fields.entrySet()) {
                if (values.has(e.getKey())) e.getValue().setText(values.optString(e.getKey()));
            }
        }

        /** Al abrir: los valores guardados cuentan como "anteriores" si aún no hay. */
        ProductForm start() {
            saved = read();
            ProductHistory.ensureGenerated(MainActivity.this, section, id, saved);
            return this;
        }

        /** Guarda lo que tengan los campos (si cambió). Sin nombre, conserva el anterior. */
        void saveIfChanged() {
            JSONObject now = read();
            if (now.optString("name").isEmpty()) {
                try { now.put("name", saved.optString("name")); } catch (Exception ignored) {}
            }
            if (now.toString().equals(saved.toString())) return;
            saver.accept(now);
            saved = now;
        }

        /** Tras GUARDAR Y GENERAR: estos son los nuevos "valores anteriores". */
        void generated(JSONObject values) {
            saved = values;
            ProductHistory.setGenerated(MainActivity.this, section, id, values);
        }

        String describe(JSONObject values) {
            List<String> parts = new ArrayList<>();
            for (String key : fields.keySet()) {
                if ("name".equals(key)) continue;
                String v = values.optString(key);
                parts.add(v.isEmpty() ? "—" : v);
            }
            return upper(values.optString("name")) + "\n" + String.join(" · ", parts);
        }
    }

    /** DESHACER: valores anteriores (último GUARDAR Y GENERAR) o valores originales. */
    private void showUndo(ProductForm form) {
        JSONObject previous = ProductHistory.generated(this, form.section, form.id);
        if (previous == null) previous = form.saved;
        JSONObject original = form.factory;
        String source = "DE FÁBRICA";
        if (original == null) {
            original = ProductHistory.fromLastBackup(this, form.section, form.id);
            source = "DEL ÚLTIMO RESPALDO";
        }
        if (original == null) {
            original = previous;
            source = "SIN RESPALDO: IGUALES A LOS ANTERIORES";
        }
        final JSONObject prev = previous;
        final JSONObject orig = original;
        final String origSource = source;
        String[] items = {
                "VALORES ANTERIORES\n" + form.describe(prev),
                "VALORES ORIGINALES (" + origSource + ")\n" + form.describe(orig),
        };
        dialogBuilder()
                .setTitle("DESHACER")
                .setItems(items, (d, which) -> {
                    form.write(which == 0 ? prev : orig);
                    toast(which == 0 ? "Valores anteriores recuperados." : "Valores originales recuperados.");
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void showT1Products(List<CatalogStore.T1Item> products) {
        currentBackAction = this::showHome;
        LinearLayout content = screen("T1 · CODE 128");
        content.addView(body("Selecciona un producto. Para ordenarlo, mantenlo presionado y arrástralo. Para enviarlo a la papelera, mantenlo inmóvil durante dos segundos."));
        LinearLayout productList = verticalProductList();
        EditText filter = addListFilter(content, productList);
        for (CatalogStore.T1Item product : products) {
            Button button = primaryButton(product.name);
            button.setTag(product.id);
            button.setTag(R.id.search_text, product.name + " " + product.code + " " + product.weight);
            bindProductButton(button,
                    () -> showT1Editor(product),
                    () -> confirmMoveToTrash(product.name,
                            () -> catalog.moveT1ToTrash(product.id),
                            () -> showT1Products(catalog.getT1())),
                    true);
            productList.addView(button);
        }
        enableProductDrop(productList, "T1");
        content.addView(productList);
        Button add = accentButton("Agregar otro código");
        add.setOnClickListener(v -> showT1Editor(null));
        content.addView(add);
        setScreen(content);
    }

    // ------------------------------------------------------------ T1.3

    private void showT13Products(List<CatalogStore.T1Item> products) {
        currentBackAction = this::showHome;
        LinearLayout content = screen("T1.3 · CODE 128");
        content.addView(body(products.isEmpty()
                ? "Todavía no hay productos. Agrega el primero con el botón de abajo."
                : "Selecciona un producto. Para ordenarlo, mantenlo presionado y arrástralo. Para enviarlo a la papelera, mantenlo inmóvil durante dos segundos."));
        LinearLayout productList = verticalProductList();
        if (!products.isEmpty()) addListFilter(content, productList);
        for (CatalogStore.T1Item product : products) {
            Button button = primaryButton(product.name);
            button.setTag(product.id);
            button.setTag(R.id.search_text, product.name + " " + product.code + " " + product.weight);
            bindProductButton(button,
                    () -> showT13Editor(product),
                    () -> confirmMoveToTrash(product.name,
                            () -> catalog.moveT13ToTrash(product.id),
                            () -> showT13Products(catalog.getT13())),
                    true);
            productList.addView(button);
        }
        enableProductDrop(productList, "T1.3");
        content.addView(productList);
        Button add = accentButton("Agregar otro código");
        add.setOnClickListener(v -> showT13Editor(null));
        content.addView(add);
        setScreen(content);
    }

    private void showT13Editor(CatalogStore.T1Item product) {
        showT13Editor(product, null);
    }

    /** draft: cifras de un código leído ya repartidas en los campos (producto nuevo, sin guardar). */
    private void showT13Editor(CatalogStore.T1Item product, CatalogStore.T1Item draft) {
        currentBackAction = () -> { flushEditor(); showT13Products(catalog.getT13()); };
        boolean isNew = product == null;
        LinearLayout content = screen(isNew ? "T1.3 · Código nuevo" : "T1.3 · " + product.name);
        content.addView(body("Mismos campos que T1: 7, 6 y 5 cifras. El último dígito es el verificador GS1 de las etiquetas NO PLU."));

        EditText name = textField(isNew ? "" : product.name);
        name.setHint("NOMBRE DEL PRODUCTO");
        EditText code = numericField("Código · 7 dígitos", isNew ? (draft == null ? "" : draft.code) : product.code);
        EditText price = numericField("Precio · 6 dígitos", isNew ? (draft == null ? "" : draft.price) : product.price);
        EditText weight = numericField("Peso kg · 5 dígitos", isNew ? (draft == null ? "" : draft.weight) : product.weight);
        content.addView(name);
        content.addView(code);
        content.addView(price);
        content.addView(weight);

        // Dígito verificador: solo lectura, se calcula mientras escribes.
        EditText verifier = textField("");
        verifier.setEnabled(false);
        verifier.setFocusable(false);
        verifier.setTextColor(Neu.TEXT);
        verifier.setBackground(Neu.field(this));
        content.addView(verifier);
        // Código completo (19 dígitos), como en T2 y T3.
        EditText fullCode = readOnlyField();
        content.addView(fullCode);
        Runnable updateVerifier = () -> {
            try {
                String full = FormulaEngine.calculateT13(code.getText().toString().trim(),
                        price.getText().toString().trim(), weight.getText().toString().trim());
                verifier.setText("DÍGITO VERIFICADOR: " + full.charAt(full.length() - 1));
                fullCode.setText(full);
            } catch (Exception incomplete) {
                verifier.setText("DÍGITO VERIFICADOR: —");
                fullCode.setText("CÓDIGO: —");
            }
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { updateVerifier.run(); }
        };
        code.addTextChangedListener(watcher);
        price.addTextChangedListener(watcher);
        weight.addTextChangedListener(watcher);
        updateVerifier.run();

        final ProductForm form = isNew ? null : new ProductForm("T1.3", product.id, null,
                values -> catalog.saveT13(new CatalogStore.T1Item(product.id, values.optString("name"),
                        values.optString("code"), values.optString("price"), values.optString("weight"))))
                .field("name", name).field("code", code).field("price", price).field("weight", weight).start();
        if (form != null) {
            Button undo = secondaryButton("Deshacer");
            undo.setOnClickListener(v -> showUndo(form));
            content.addView(undo);
        }

        Button save = primaryButton("Guardar y generar");
        save.setOnClickListener(v -> {
            String productName = requireName(name.getText().toString());
            if (productName == null) return;
            String b = code.getText().toString().trim();
            String c = price.getText().toString().trim();
            String d = weight.getText().toString().trim();
            try {
                String finalCode = FormulaEngine.calculateT13(b, c, d);
                String id = isNew ? catalog.newId("t13") : product.id;
                CatalogStore.T1Item savedProduct = new CatalogStore.T1Item(id, productName, b, c, d);
                catalog.saveT13(savedProduct);
                JSONObject values = jsonOf("name", productName, "code", b, "price", c, "weight", d);
                if (form != null) form.generated(values);
                else ProductHistory.setGenerated(this, "T1.3", id, values);
                editorAutoSave = null;
                showCodeReview(productName, finalCode, BarcodeKind.CODE128, Origin.T13, true,
                        () -> showT13Editor(savedProduct));
            } catch (IllegalArgumentException error) {
                showAlert("Revisa las cifras", error.getMessage());
            }
        });
        content.addView(save);

        setScreen(content);
        if (form != null) editorAutoSave = form::saveIfChanged;
    }

    // ------------------------------------------------------------ T3

    private void showT3Products(List<CatalogStore.T3Item> products) {
        currentBackAction = this::showHome;
        LinearLayout content = screen("T3 · CODE 128");
        content.addView(body(products.isEmpty()
                ? "Todavía no hay productos. Agrega el primero con el botón de abajo."
                : "Selecciona un producto. Para ordenarlo, mantenlo presionado y arrástralo. Para enviarlo a la papelera, mantenlo inmóvil durante dos segundos."));
        LinearLayout productList = verticalProductList();
        if (!products.isEmpty()) addListFilter(content, productList);
        for (CatalogStore.T3Item product : products) {
            Button button = primaryButton(product.name);
            button.setTag(product.id);
            button.setTag(R.id.search_text, product.name + " " + product.code);
            bindProductButton(button,
                    () -> showT3Editor(product),
                    () -> confirmMoveToTrash(product.name,
                            () -> catalog.moveT3ToTrash(product.id),
                            () -> showT3Products(catalog.getT3())),
                    true);
            productList.addView(button);
        }
        enableProductDrop(productList, "T3");
        content.addView(productList);
        Button add = accentButton("Agregar otro código");
        add.setOnClickListener(v -> showT3Editor(null));
        content.addView(add);
        setScreen(content);
    }

    private void showT3Editor(CatalogStore.T3Item product) {
        showT3Editor(product, null);
    }

    /** draft: cifras de un código leído ya repartidas en los campos (producto nuevo, sin guardar). */
    private void showT3Editor(CatalogStore.T3Item product, CatalogStore.T3Item draft) {
        currentBackAction = () -> { flushEditor(); showT3Products(catalog.getT3()); };
        boolean isNew = product == null;
        LinearLayout content = screen(isNew ? "T3 · Código nuevo" : "T3 · " + product.name);
        content.addView(body("El código lleva 8 cifras. Precio × peso se redondea a centésimas y forma las 6 posiciones del importe."));

        EditText name = textField(isNew ? "" : product.name);
        name.setHint("NOMBRE DEL PRODUCTO");
        EditText code = numericField("Código · 8 dígitos", isNew ? (draft == null ? "" : draft.code) : product.code);
        EditText price = decimalField("Precio", isNew ? (draft == null ? "" : draft.price) : product.price);
        EditText weight = decimalField("Peso", isNew ? (draft == null ? "" : draft.weight) : product.weight);
        content.addView(name);
        content.addView(code);
        content.addView(price);
        content.addView(weight);

        // Campos 4 y 5: solo lectura, se calculan mientras escribes.
        EditText amount = readOnlyField();
        EditText full = readOnlyField();
        content.addView(amount);
        content.addView(full);
        Runnable update = () -> {
            String priceText = price.getText().toString().trim();
            String weightText = weight.getText().toString().trim();
            try {
                FormulaEngine.T3Result partial = FormulaEngine.calculateT3("00000000", priceText, weightText);
                amount.setText("IMPORTE: " + partial.amountDigits);
            } catch (Exception incomplete) {
                amount.setText(priceText.isEmpty() || weightText.isEmpty() ? "IMPORTE: ——————" : "IMPORTE: NO CABE");
            }
            try {
                FormulaEngine.T3Result result = FormulaEngine.calculateT3(
                        code.getText().toString(), priceText, weightText);
                full.setText(result.finalCode);
            } catch (Exception incomplete) {
                full.setText("CÓDIGO: —");
            }
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { update.run(); }
        };
        code.addTextChangedListener(watcher);
        price.addTextChangedListener(watcher);
        weight.addTextChangedListener(watcher);
        update.run();

        final ProductForm form = isNew ? null : new ProductForm("T3", product.id, null,
                values -> catalog.saveT3(new CatalogStore.T3Item(product.id, values.optString("name"),
                        values.optString("code"), values.optString("price"), values.optString("weight"))))
                .field("name", name).field("code", code).field("price", price).field("weight", weight).start();
        if (form != null) {
            Button undo = secondaryButton("Deshacer");
            undo.setOnClickListener(v -> showUndo(form));
            content.addView(undo);
        }

        Button save = primaryButton("Guardar y generar");
        save.setOnClickListener(v -> {
            String productName = requireName(name.getText().toString());
            if (productName == null) return;
            String c = code.getText().toString().trim();
            String p = price.getText().toString().trim();
            String w = weight.getText().toString().trim();
            try {
                String finalCode = FormulaEngine.calculateT3(c, p, w).finalCode;
                String id = isNew ? catalog.newId("t3") : product.id;
                CatalogStore.T3Item savedProduct = new CatalogStore.T3Item(id, productName, c, p, w);
                catalog.saveT3(savedProduct);
                JSONObject values = jsonOf("name", productName, "code", c, "price", p, "weight", w);
                if (form != null) form.generated(values);
                else ProductHistory.setGenerated(this, "T3", id, values);
                editorAutoSave = null;
                showCodeReview(productName, finalCode, BarcodeKind.CODE128, Origin.T3, true,
                        () -> showT3Editor(savedProduct));
            } catch (IllegalArgumentException error) {
                showAlert("Revisa las cifras", error.getMessage());
            }
        });
        content.addView(save);

        setScreen(content);
        if (form != null) editorAutoSave = form::saveIfChanged;
    }

    /** Campo gris de solo lectura (resultados calculados). */
    private EditText readOnlyField() {
        EditText field = textField("");
        field.setEnabled(false);
        field.setFocusable(false);
        field.setTextColor(Neu.LAVENDER);
        field.setBackground(Neu.field(this));
        return field;
    }

    private void showT1Editor(CatalogStore.T1Item product) {
        showT1Editor(product, null);
    }

    /** draft: cifras de un código leído ya repartidas en los campos (producto nuevo, sin guardar). */
    private void showT1Editor(CatalogStore.T1Item product, CatalogStore.T1Item draft) {
        currentBackAction = () -> { flushEditor(); showT1Products(catalog.getT1()); };
        boolean isNew = product == null;
        LinearLayout content = screen(isNew ? "T1 · Código nuevo" : "T1 · " + product.name);
        content.addView(body("Los campos deben contener 7, 6 y 5 cifras. Los ceros iniciales se conservarán."));

        EditText name = textField(isNew ? "" : product.name);
        name.setHint("NOMBRE DEL PRODUCTO");
        EditText code = numericField("Código · 7 dígitos", isNew ? (draft == null ? "" : draft.code) : product.code);
        EditText price = numericField("Precio · 6 dígitos", isNew ? (draft == null ? "" : draft.price) : product.price);
        EditText weight = numericField("Peso kg · 5 dígitos", isNew ? (draft == null ? "" : draft.weight) : product.weight);
        content.addView(name);
        content.addView(code);
        content.addView(price);
        content.addView(weight);

        // Dígito verificador: solo lectura, se calcula mientras escribes.
        EditText verifier = textField("");
        verifier.setEnabled(false);
        verifier.setFocusable(false);
        verifier.setTextColor(Neu.TEXT);
        verifier.setBackground(Neu.field(this));
        content.addView(verifier);
        Runnable updateVerifier = () -> {
            try {
                String full = FormulaEngine.calculateT1(code.getText().toString().trim(),
                        price.getText().toString().trim(), weight.getText().toString().trim());
                verifier.setText("DÍGITO VERIFICADOR: " + full.charAt(full.length() - 1));
            } catch (Exception incomplete) {
                verifier.setText("DÍGITO VERIFICADOR: —");
            }
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { updateVerifier.run(); }
        };
        code.addTextChangedListener(watcher);
        price.addTextChangedListener(watcher);
        weight.addTextChangedListener(watcher);
        updateVerifier.run();

        CatalogStore.T1Item factoryT1 = isNew ? null : catalog.getOriginalT1(product.id);
        final ProductForm form = isNew ? null : new ProductForm("T1", product.id,
                factoryT1 == null ? null : jsonOf("name", factoryT1.name, "code", factoryT1.code,
                        "price", factoryT1.price, "weight", factoryT1.weight),
                values -> catalog.saveT1(new CatalogStore.T1Item(product.id, values.optString("name"),
                        values.optString("code"), values.optString("price"), values.optString("weight"))))
                .field("name", name).field("code", code).field("price", price).field("weight", weight).start();
        if (form != null) {
            Button undo = secondaryButton("Deshacer");
            undo.setOnClickListener(v -> showUndo(form));
            content.addView(undo);
        }

        Button save = primaryButton("Guardar y generar");
        save.setOnClickListener(v -> {
            String productName = requireName(name.getText().toString());
            if (productName == null) return;
            String b = code.getText().toString().trim();
            String c = price.getText().toString().trim();
            String d = weight.getText().toString().trim();
            try {
                String finalCode = FormulaEngine.calculateT1(b, c, d);
                String id = isNew ? catalog.newId("t1") : product.id;
                CatalogStore.T1Item savedProduct = new CatalogStore.T1Item(id, productName, b, c, d);
                catalog.saveT1(savedProduct);
                JSONObject values = jsonOf("name", productName, "code", b, "price", c, "weight", d);
                if (form != null) form.generated(values);
                else ProductHistory.setGenerated(this, "T1", id, values);
                editorAutoSave = null;
                showCodeReview(productName, finalCode, BarcodeKind.CODE128, Origin.T1, true,
                        () -> showT1Editor(savedProduct));
            } catch (IllegalArgumentException error) {
                showAlert("Revisa las cifras", error.getMessage());
            }
        });
        content.addView(save);

        setScreen(content);
        if (form != null) editorAutoSave = form::saveIfChanged;
    }

    private void showT12Products(List<CatalogStore.T12Item> products) {
        currentBackAction = this::showHome;
        LinearLayout content = screen("T1.2 · CODE 128");
        content.addView(body("Selecciona un producto. Para ordenarlo, mantenlo presionado y arrástralo. Para enviarlo a la papelera, mantenlo inmóvil durante dos segundos."));
        LinearLayout productList = verticalProductList();
        EditText filter = addListFilter(content, productList);
        for (CatalogStore.T12Item product : products) {
            Button button = primaryButton(product.name);
            button.setTag(product.id);
            button.setTag(R.id.search_text, product.name + " " + product.first + " " + product.second + " " + product.third + " " + product.measure);
            bindProductButton(button,
                    () -> showT12Editor(product),
                    () -> confirmMoveToTrash(product.name,
                            () -> catalog.moveT12ToTrash(product.id),
                            () -> showT12Products(catalog.getT12())),
                    true);
            productList.addView(button);
        }
        enableProductDrop(productList, "T1.2");
        content.addView(productList);
        Button add = accentButton("Agregar otro código");
        add.setOnClickListener(v -> showT12Editor(null));
        content.addView(add);
        setScreen(content);
    }

    private void showT12Editor(CatalogStore.T12Item product) {
        showT12Editor(product, null);
    }

    /** draft: cifras de un código leído ya repartidas en los campos (producto nuevo, sin guardar). */
    private void showT12Editor(CatalogStore.T12Item product, CatalogStore.T12Item draft) {
        currentBackAction = () -> { flushEditor(); showT12Products(catalog.getT12()); };
        boolean isNew = product == null;
        LinearLayout content = screen(isNew ? "T1.2 · Código nuevo" : "T1.2 · " + product.name);
        content.addView(body("El verificador se calcula automáticamente sobre las cinco cifras del cuarto campo con los factores 5+, 2−, 5−, 5+ y 2−. No puede editarse manualmente."));

        EditText name = textField(isNew ? "" : product.name);
        name.setHint("NOMBRE DEL PRODUCTO");
        EditText first = numericField("Primer campo · 7 dígitos", isNew ? (draft == null ? "" : draft.first) : product.first);
        EditText second = numericField("Segundo campo · 5 dígitos", isNew ? (draft == null ? "" : draft.second) : product.second);
        EditText third = numericField("Tercer campo · 1 dígito", isNew ? (draft == null ? "" : draft.third) : product.third);
        EditText measure = numericField("Cuarto campo · 5 dígitos", isNew ? (draft == null ? "" : draft.measure) : product.measure);
        EditText verifier = numericField("Verificador automático", "");
        verifier.setEnabled(false);
        verifier.setTextColor(Neu.TEXT);
        EditText suffix = caseSensitiveTextField(isNew ? (draft == null ? "" : draft.suffix) : product.suffix);
        suffix.setHint("SUFIJO · 1 CARÁCTER");
        content.addView(name);
        content.addView(first);
        content.addView(second);
        content.addView(third);
        content.addView(measure);
        content.addView(verifier);
        content.addView(suffix);

        measure.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                updateT12Verifier(measure, verifier);
            }
        });
        updateT12Verifier(measure, verifier);

        CatalogStore.T12Item factoryT12 = isNew ? null : catalog.getOriginalT12(product.id);
        final ProductForm form = isNew ? null : new ProductForm("T1.2", product.id,
                factoryT12 == null ? null : jsonOf("name", factoryT12.name, "first", factoryT12.first,
                        "second", factoryT12.second, "third", factoryT12.third,
                        "measure", factoryT12.measure, "suffix", factoryT12.suffix),
                values -> catalog.saveT12(new CatalogStore.T12Item(product.id, values.optString("name"),
                        values.optString("first"), values.optString("second"), values.optString("third"),
                        values.optString("measure"), values.optString("suffix"))))
                .field("name", name).field("first", first).field("second", second).field("third", third)
                .field("measure", measure).field("suffix", suffix).start();
        if (form != null) {
            Button undo = secondaryButton("Deshacer");
            undo.setOnClickListener(v -> showUndo(form));
            content.addView(undo);
        }

        Button save = primaryButton("Guardar y generar");
        save.setOnClickListener(v -> {
            String productName = requireName(name.getText().toString());
            if (productName == null) return;
            String a = first.getText().toString().trim();
            String b = second.getText().toString().trim();
            String c = third.getText().toString().trim();
            String d = measure.getText().toString().trim();
            String e = suffix.getText().toString().trim();
            try {
                FormulaEngine.T12Result result = FormulaEngine.calculateT12(a, b, c, d, e);
                verifier.setText(result.verifier);
                String id = isNew ? catalog.newId("t12") : product.id;
                CatalogStore.T12Item savedProduct = new CatalogStore.T12Item(
                        id, productName, a, b, c, d, e);
                catalog.saveT12(savedProduct);
                JSONObject values = jsonOf("name", productName, "first", a, "second", b, "third", c,
                        "measure", d, "suffix", e);
                if (form != null) form.generated(values);
                else ProductHistory.setGenerated(this, "T1.2", id, values);
                editorAutoSave = null;
                showCodeReview(productName, result.barcodePayload, result.finalCode,
                        BarcodeKind.CODE128, Origin.T12, true,
                        () -> showT12Editor(savedProduct));
            } catch (IllegalArgumentException error) {
                showAlert("Revisa las cifras", error.getMessage());
            }
        });
        content.addView(save);

        setScreen(content);
        if (form != null) editorAutoSave = form::saveIfChanged;
    }

    private void updateT12Verifier(EditText measure, EditText verifier) {
        String value = measure.getText().toString().trim();
        if (!value.matches("[0-9]{5}")) {
            verifier.setText("");
            return;
        }
        verifier.setText(String.valueOf(FormulaEngine.calculateFiveDigitPriceCheck(value)));
    }

    private void showT2Products(List<CatalogStore.T2Item> products) {
        currentBackAction = this::showHome;
        LinearLayout content = screen("T2 · EAN-13");
        content.addView(body("Selecciona un producto. Para ordenarlo, mantenlo presionado y arrástralo. Para enviarlo a la papelera, mantenlo inmóvil durante dos segundos."));
        LinearLayout productList = verticalProductList();
        EditText filter = addListFilter(content, productList);
        for (CatalogStore.T2Item product : products) {
            Button button = primaryButton(product.name);
            button.setTag(product.id);
            button.setTag(R.id.search_text, product.name + " " + product.quantity + " " + product.unitPrice + " " + product.productCode);
            bindProductButton(button,
                    () -> showT2Editor(product),
                    () -> confirmMoveToTrash(product.name,
                            () -> catalog.moveT2ToTrash(product.id),
                            () -> showT2Products(catalog.getT2())),
                    true);
            productList.addView(button);
        }
        enableProductDrop(productList, "T2");
        content.addView(productList);
        Button add = accentButton("Agregar otro código");
        add.setOnClickListener(v -> showT2Editor(null));
        content.addView(add);
        setScreen(content);
    }

    private LinearLayout verticalProductList() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, dp(4));
        return list;
    }

    private void bindProductButton(Button button, Runnable clickAction, Runnable holdAction,
                                   boolean draggable) {
        button.setOnClickListener(v -> clickAction.run());
        final boolean[] holding = {false};
        final boolean[] dragging = {false};
        final float[] start = new float[2];
        final long[] pressedAt = new long[1];
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        final Runnable twoSecondHold = () -> {
            if (!holding[0] || dragging[0]) return;
            holding[0] = false;
            button.setPressed(false);
            holdAction.run();
        };

        button.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    holding[0] = true;
                    dragging[0] = false;
                    start[0] = event.getX();
                    start[1] = event.getY();
                    pressedAt[0] = SystemClock.uptimeMillis();
                    v.setPressed(true);
                    v.postDelayed(twoSecondHold, 2000L);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - start[0];
                    float dy = event.getY() - start[1];
                    boolean moved = dx * dx + dy * dy > slop * slop;
                    if (draggable && moved && !dragging[0]
                            && SystemClock.uptimeMillis() - pressedAt[0] >= 350L) {
                        holding[0] = false;
                        dragging[0] = true;
                        v.removeCallbacks(twoSecondHold);
                        v.setPressed(false);
                        v.setAlpha(.45f);
                        ClipData data = ClipData.newPlainText("PRODUCT_ID", String.valueOf(v.getTag()));
                        v.startDragAndDrop(data, new View.DragShadowBuilder(v), v, 0);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    v.removeCallbacks(twoSecondHold);
                    v.setPressed(false);
                    if (holding[0] && !dragging[0]) v.performClick();
                    holding[0] = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(twoSecondHold);
                    v.setPressed(false);
                    holding[0] = false;
                    if (!dragging[0]) v.setAlpha(1f);
                    return true;
                default:
                    return true;
            }
        });
    }

    private void enableProductDrop(LinearLayout list, String section) {
        list.setOnDragListener((target, event) -> {
            View dragged = event.getLocalState() instanceof View ? (View) event.getLocalState() : null;
            if (dragged == null) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_STARTED:
                    return dragged.getParent() == list;
                case DragEvent.ACTION_DRAG_LOCATION:
                    int current = list.indexOfChild(dragged);
                    int desired = list.getChildCount();
                    for (int i = 0; i < list.getChildCount(); i++) {
                        View child = list.getChildAt(i);
                        if (child == dragged) continue;
                        if (event.getY() < child.getTop() + child.getHeight() / 2f) {
                            desired = i;
                            break;
                        }
                    }
                    if (desired != current && current >= 0) {
                        if (desired > current) desired--;
                        list.removeView(dragged);
                        desired = Math.max(0, Math.min(desired, list.getChildCount()));
                        list.addView(dragged, desired);
                    }
                    return true;
                case DragEvent.ACTION_DROP:
                    persistProductOrder(list, section);
                    return true;
                case DragEvent.ACTION_DRAG_ENDED:
                    dragged.setAlpha(1f);
                    return true;
                default:
                    return true;
            }
        });
    }

    private void persistProductOrder(LinearLayout list, String section) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++) {
            Object tag = list.getChildAt(i).getTag();
            if (tag != null) ids.add(String.valueOf(tag));
        }
        if ("T1".equals(section)) catalog.reorderT1(ids);
        else if ("T3".equals(section)) catalog.reorderT3(ids);
        else if ("T1.3".equals(section)) catalog.reorderT13(ids);
        else if ("T1.2".equals(section)) catalog.reorderT12(ids);
        else catalog.reorderT2(ids);
        toast("ORDEN GUARDADO.");
    }

    private void showT2Editor(CatalogStore.T2Item product) {
        showT2Editor(product, null);
    }

    /** draft: cifras de un código leído ya repartidas en los campos (producto nuevo, sin guardar). */
    private void showT2Editor(CatalogStore.T2Item product, CatalogStore.T2Item draft) {
        currentBackAction = () -> { flushEditor(); showT2Products(catalog.getT2()); };
        boolean isNew = product == null;
        LinearLayout content = screen(isNew ? "T2 · Código nuevo" : "T2 · " + product.name);
        content.addView(body(isNew
                ? "Escribe los valores. El tercer campo admite de 1 a 4 dígitos sin contar el punto decimal. El resultado se convertirá a cinco cifras y se añadirá el verificador."
                : "El primer y segundo campo deben conservar sus cifras. El tercer campo admite de 1 a 4 dígitos sin contar el punto decimal."));

        EditText name = textField(isNew ? "" : product.name);
        name.setHint("NOMBRE DEL PRODUCTO");
        EditText first = numericField("Primer campo · código de 7 dígitos", isNew ? (draft == null ? "" : draft.productCode) : product.productCode);
        EditText second = decimalField("Segundo campo", isNew ? (draft == null ? "" : draft.quantity) : product.quantity);
        EditText third = decimalField("Tercer campo", isNew ? (draft == null ? "" : draft.unitPrice) : product.unitPrice);
        content.addView(name);
        content.addView(first);
        content.addView(second);
        content.addView(third);

        // Como en T3: importe y código completo de solo lectura, calculados al escribir.
        EditText amount = readOnlyField();
        EditText full = readOnlyField();
        content.addView(amount);
        content.addView(full);
        Runnable update = () -> {
            String b = second.getText().toString().trim();
            String c = third.getText().toString().trim();
            try {
                amount.setText("IMPORTE: " + FormulaEngine.calculateT2(b, c, "0000000").amountDigits);
            } catch (Exception incomplete) {
                amount.setText(b.isEmpty() || c.isEmpty() ? "IMPORTE: —————" : "IMPORTE: NO VÁLIDO");
            }
            try {
                full.setText(FormulaEngine.calculateT2(b, c, first.getText().toString().trim()).finalCode);
            } catch (Exception incomplete) {
                full.setText("CÓDIGO: —");
            }
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { update.run(); }
        };
        first.addTextChangedListener(watcher);
        second.addTextChangedListener(watcher);
        third.addTextChangedListener(watcher);
        update.run();

        CatalogStore.T2Item factoryT2 = isNew ? null : catalog.getOriginalT2(product.id);
        final ProductForm form = isNew ? null : new ProductForm("T2", product.id,
                factoryT2 == null ? null : jsonOf("name", factoryT2.name, "productCode", factoryT2.productCode,
                        "quantity", factoryT2.quantity, "unitPrice", factoryT2.unitPrice),
                values -> catalog.saveT2(new CatalogStore.T2Item(product.id, values.optString("name"),
                        values.optString("quantity"), values.optString("unitPrice"), values.optString("productCode"))))
                .field("name", name).field("productCode", first).field("quantity", second)
                .field("unitPrice", third).start();
        if (form != null) {
            Button undo = secondaryButton("Deshacer");
            undo.setOnClickListener(v -> showUndo(form));
            content.addView(undo);
        }

        Button save = primaryButton("Guardar y generar");
        save.setOnClickListener(v -> {
            String productName = requireName(name.getText().toString());
            if (productName == null) return;
            String d = first.getText().toString().trim();
            String b = second.getText().toString().trim();
            String c = third.getText().toString().trim();
            try {
                FormulaEngine.T2Result result = FormulaEngine.calculateT2(b, c, d);
                if (!isNew) {
                    requireSameDigitCount(b, product.quantity, "Segundo campo");
                    requireSameDigitCount(d, product.productCode, "Primer campo");
                }
                String id = isNew ? catalog.newId("t2") : product.id;
                CatalogStore.T2Item savedProduct = new CatalogStore.T2Item(id, productName, b, c, d);
                catalog.saveT2(savedProduct);
                JSONObject values = jsonOf("name", productName, "productCode", d, "quantity", b, "unitPrice", c);
                if (form != null) form.generated(values);
                else ProductHistory.setGenerated(this, "T2", id, values);
                editorAutoSave = null;
                showCodeReview(productName, result.finalCode, BarcodeKind.EAN13, Origin.T2, true,
                        () -> showT2Editor(savedProduct));
            } catch (IllegalArgumentException error) {
                showAlert("Revisa las cifras", error.getMessage());
            }
        });
        content.addView(save);

        setScreen(content);
        if (form != null) editorAutoSave = form::saveIfChanged;
    }

    private void showCodeReview(String productName, String finalCode, BarcodeKind kind,
                                Origin origin, boolean saved, Runnable editAction) {
        showCodeReview(productName, finalCode, finalCode, kind, origin, saved, editAction);
    }

    private void showCodeReview(String productName, String barcodePayload, String displayCode,
                                BarcodeKind kind, Origin origin, boolean saved, Runnable editAction) {
        currentBackAction = () -> {
            if (origin == Origin.T1) showT1Products(catalog.getT1());
            else if (origin == Origin.T12) showT12Products(catalog.getT12());
            else if (origin == Origin.T2) showT2Products(catalog.getT2());
            else if (origin == Origin.T3) showT3Products(catalog.getT3());
            else if (origin == Origin.T13) showT13Products(catalog.getT13());
            else showHome();
        };
        LinearLayout content = screen("Revisar " + kind.label);
        content.addView(body(saved
                ? "Los datos se guardaron en el teléfono."
                : "Lectura correcta. Se conservará el formato detectado: " + kind.label + "."));

        EditText code = origin == Origin.T12
                ? caseSensitiveTextField(displayCode)
                : textField(displayCode);
        code.setEnabled(false);
        code.setTextColor(Neu.TEXT);
        code.setTextSize(16f);
        code.setGravity(Gravity.CENTER);
        content.addView(code);

        Button ok = primaryButton("Generar imagen");
        ok.setOnClickListener(v -> showBarcode(
                productName, barcodePayload, displayCode, kind, origin, editAction));
        content.addView(ok);

        setScreen(content);
    }

    private void showBarcode(String productName, String payload, String displayCode,
                             BarcodeKind kind, Origin origin, Runnable editAction) {
        currentBackAction = editAction != null ? editAction : this::showHome;
        Bitmap bitmap;
        try {
            bitmap = renderBarcode(payload, displayCode, kind, origin);
        } catch (Exception error) {
            showAlert("No se pudo generar", message(error));
            return;
        }

        LinearLayout content = screen(kind.label);
        TextView verified = body("Verificación correcta");
        String verifiedText = "VERIFICACIÓN CORRECTA: LA IMAGEN REPRESENTA EXACTAMENTE "
                + displayCode + ".";
        // Código escaneado: con qué producto de la app coincide, dónde está y si tiene la
        // estructura y fórmula de T1, T1.2, T1.3 o T3.
        final List<String> tSections = origin == Origin.HOME ? productSectionsFor(kind, payload) : new ArrayList<>();
        if (origin == Origin.HOME) {
            try {
                boolean found = !CodeDetails.locate(kind, payload, catalog).isEmpty();
                if (found || tSections.isEmpty()) verifiedText += "\n" + upper(CodeDetails.matchSummary(kind, payload, catalog));
                if (!tSections.isEmpty()) {
                    verifiedText += "\nTIENE LA ESTRUCTURA Y FÓRMULA DE " + String.join(" Y ", tSections) + ".";
                }
            } catch (Exception ignored) {
                // Si algo falla al buscar, la pantalla se muestra igual.
            }
        }
        // Si cuadra con una sección T, se agrega como producto de esa sección (sin campos aquí).
        final boolean asProduct = !tSections.isEmpty();
        verified.setText(verifiedText);
        verified.setTextColor(Neu.OK);
        content.addView(verified);

        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setAdjustViewBounds(true);
        image.setBackground(labelBackground());
        image.setPadding(dp(8), dp(12), dp(8), dp(12));
        content.addView(image, matchWrap());

        // T1/T1.2/T2: el nombre del archivo ya viene con el del producto (se puede cambiar).
        final EditText name;
        if (asProduct) {
            name = null;
        } else {
            name = textField(origin == Origin.HOME || productName == null ? "" : productName);
            name.setHint(origin == Origin.HOME ? "NOMBRE DEL PRODUCTO" : "NOMBRE DEL ARCHIVO");
            content.addView(name);
        }
        final EditText[] catalogFields = origin == Origin.HOME && !asProduct
                ? addWeightPriceFields(content, "", "")
                : null;
        final EditText catalogWeight = catalogFields == null ? null : catalogFields[0];
        final EditText catalogPrice = catalogFields == null ? null : catalogFields[1];

        Button save = origin == Origin.HOME ? secondaryButton("Guardar en galería") : primaryButton("Guardar en galería");
        Button view = secondaryButton("Ver en galería");
        view.setEnabled(false);
        save.setOnClickListener(v -> {
            // Sin campo de nombre (código de una sección T): la imagen se llama como el código.
            String requested = sanitizeFilename(name == null ? displayCode : name.getText().toString());
            if (requested.isEmpty()) {
                showAlert("Falta el nombre", "Escribe el nombre de la imagen.");
                return;
            }
            save.setEnabled(false);
            runAsync(() -> saveToGallery(bitmap, requested), uri -> {
                lastSavedImage = uri;
                view.setEnabled(true);
                save.setText("GUARDADO");
                toast("Imagen guardada en Pictures/Cornucopia.");
            });
        });
        view.setOnClickListener(v -> openLastImage());

        Button direct = primaryButton("Imprimir");
        direct.setOnClickListener(v -> showPrintDialog(productName == null ? "" : productName,
                payload, displayCode, kind, origin == Origin.T12, origin == Origin.T3 || origin == Origin.T13,
                origin == Origin.T1,
                upper(displayCode), null, null));

        if (origin == Origin.HOME) {
            // Código escaneado: AGREGAR A … / AGREGAR AL CATÁLOGO, DETALLES, IMPRIMIR,
            // GUARDAR EN GALERÍA y VER EN GALERÍA.
            if (asProduct) {
                for (String section : tSections) {
                    Button add = primaryButton("Agregar a " + section);
                    add.setOnClickListener(v -> addScannedToSection(section, payload));
                    content.addView(add);
                }
            } else {
                Button addToCatalog = primaryButton("Agregar al catálogo");
                addToCatalog.setOnClickListener(v -> {
                    String enteredName = requireName(name.getText().toString());
                    if (enteredName == null) return;
                    String enteredWeight = catalogWeight.getText().toString().trim();
                    String enteredPrice = catalogPrice.getText().toString().trim();
                    CatalogStore.ScannedItem item = new CatalogStore.ScannedItem(
                            catalog.newId("scan"), enteredName, payload, kind.name(), enteredWeight, enteredPrice);
                    catalog.saveScanned(item);
                    addToCatalog.setEnabled(false);
                    addToCatalog.setText("AGREGADO AL CATÁLOGO");
                    toast("PRODUCTO AGREGADO AL CATÁLOGO.");
                });
                content.addView(addToCatalog);
            }

            // Qué contiene y si cuadra con T1, T1.2, T2 o T3 (y su armado, si se midió).
            Button details = accentButton("Detalles");
            details.setOnClickListener(v -> showCodeDetails(kind, payload,
                    payload.equals(scannedSymbolsPayload) ? scannedSymbols : null));
            content.addView(details);
            content.addView(direct);
            content.addView(save);
            content.addView(view);
        } else {
            content.addView(direct);
            content.addView(save);
            content.addView(view);
            if (editAction != null) {
                Button cancel = secondaryButton("Cancelar");
                cancel.setOnClickListener(v -> editAction.run());
                content.addView(cancel);
            }
        }
        setScreen(content);
    }

    /** Secciones (T1, T1.2, T1.3, T3) cuya estructura y fórmula cumple un CODE 128 escaneado. */
    private List<String> productSectionsFor(BarcodeKind kind, String payload) {
        List<String> out = new ArrayList<>();
        if (kind != BarcodeKind.CODE128) return out;
        for (String section : CodeDetails.formulas(kind, payload)) {
            if (!"T2".equals(section)) out.add(section);
        }
        return out;
    }

    /**
     * AGREGAR A T1 / T1.2 / T1.3 / T3: crea el producto repartiendo las cifras del código en
     * sus campos y abre su pantalla para ponerle nombre. T3: el importe queda como precio y
     * el peso en 1 (precio × peso = importe). T1.2: el sufijo no viene en las barras.
     */
    private void addScannedToSection(String section, String payload) {
        try {
            switch (section) {
                case "T1": {
                    CatalogStore.T1Item item = new CatalogStore.T1Item(catalog.newId("t1"), payload.substring(0, 7),
                            payload.substring(0, 7), payload.substring(7, 13), payload.substring(13, 18));
                    catalog.saveT1(item);
                    ProductHistory.setGenerated(this, "T1", item.id, jsonOf("name", item.name, "code", item.code,
                            "price", item.price, "weight", item.weight));
                    toast("Agregado a T1. Escribe su nombre.");
                    showT1Editor(item);
                    return;
                }
                case "T1.3": {
                    CatalogStore.T1Item item = new CatalogStore.T1Item(catalog.newId("t13"), payload.substring(0, 7),
                            payload.substring(0, 7), payload.substring(7, 13), payload.substring(13, 18));
                    catalog.saveT13(item);
                    ProductHistory.setGenerated(this, "T1.3", item.id, jsonOf("name", item.name, "code", item.code,
                            "price", item.price, "weight", item.weight));
                    toast("Agregado a T1.3. Escribe su nombre.");
                    showT13Editor(item);
                    return;
                }
                case "T1.2": {
                    CatalogStore.T12Item item = new CatalogStore.T12Item(catalog.newId("t12"), payload.substring(0, 7),
                            payload.substring(0, 7), payload.substring(7, 12), payload.substring(12, 13),
                            payload.substring(13, 18), "");
                    catalog.saveT12(item);
                    ProductHistory.setGenerated(this, "T1.2", item.id, jsonOf("name", item.name, "first", item.first,
                            "second", item.second, "third", item.third, "measure", item.measure, "suffix", ""));
                    toast("Agregado a T1.2. Escribe su nombre y el sufijo.");
                    showT12Editor(item);
                    return;
                }
                case "T3": {
                    int cents = Integer.parseInt(payload.substring(8, 14));
                    String price = String.format(java.util.Locale.US, "%d.%02d", cents / 100, cents % 100);
                    CatalogStore.T3Item item = new CatalogStore.T3Item(catalog.newId("t3"), payload.substring(0, 8),
                            payload.substring(0, 8), price, "1");
                    catalog.saveT3(item);
                    ProductHistory.setGenerated(this, "T3", item.id, jsonOf("name", item.name, "code", item.code,
                            "price", price, "weight", "1"));
                    toast("Agregado a T3 (precio = importe, peso 1). Escribe su nombre.");
                    showT3Editor(item);
                    return;
                }
                default:
                    toast("Sección no reconocida.");
            }
        } catch (RuntimeException error) {
            showAlert("No se pudo agregar", message(error));
        }
    }

    /** Tarjeta compacta: una línea con impresora · batería · rollo · etiqueta. */
    private void addPrinterStatusCard(LinearLayout content) {
        // Aviso naranja de rollo por terminarse (menos de 15 etiquetas).
        if (PrinterStatusStore.rollIsLow(this)) {
            int left = PrinterStatusStore.remaining(this);
            TextView low = body(left == 0 ? "⚠ ROLLO TERMINADO · CÁMBIALO ANTES DE IMPRIMIR"
                    : "⚠ QUEDAN " + left + " ETIQUETAS · TEN UN ROLLO NUEVO A LA MANO");
            low.setTextSize(13f);
            low.setTypeface(Typeface.DEFAULT_BOLD);
            low.setTextColor(Neu.WARN);
            low.setGravity(Gravity.CENTER);
            low.setBackground(Neu.card(this, 18f, 12f));
            LinearLayout.LayoutParams lowParams = matchWrap();
            lowParams.setMargins(0, dp(8), 0, 0);
            content.addView(low, lowParams);
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Neu.card(this));
        LinearLayout.LayoutParams cardParams = matchWrap();
        cardParams.setMargins(0, dp(8), 0, dp(6));
        content.addView(card, cardParams);

        TextView status = body(PrinterStatusStore.compactLine(this));
        status.setTextSize(14f);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setTextColor(Neu.TEXT);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, 0, 0, 0);
        status.setOnClickListener(v -> showAlert("Impresora", PrinterStatusStore.describe(this)));
        card.addView(status);

        double fraction = PrinterStatusStore.rollFraction(this);
        if (fraction >= 0) {
            android.widget.ProgressBar bar = new android.widget.ProgressBar(
                    this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress((int) Math.round(fraction * 100));
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(
                    PrinterStatusStore.rollIsLow(this) ? Neu.WARN : Neu.INDIGO));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Neu.TRACK));
            LinearLayout.LayoutParams barParams = matchWrap();
            barParams.setMargins(0, dp(4), 0, 0);
            card.addView(bar, barParams);
        }

        String updated = PrinterStatusStore.updatedText(this);
        TextView when = body(updated.isEmpty() ? "TOCA ACTUALIZAR CON LA IMPRESORA ENCENDIDA" : updated
                + (PrinterLink.isOpen() ? " · CONECTADA" : ""));
        when.setTextSize(11f);
        when.setGravity(Gravity.CENTER);
        when.setTextColor(Neu.MUTED);
        when.setPadding(0, dp(2), 0, 0);
        card.addView(when);

        // Enseñar el tamaño del rollo: inline si no se reconoció; si sí, opción para corregir.
        if (PrinterStatusStore.canTeachRoll(this)) {
            if (!PrinterStatusStore.rollRecognized(this)) {
                TextView ask = body("¿De qué tamaño es este rollo? La app lo recordará.");
                ask.setTextSize(12f);
                ask.setTypeface(Typeface.DEFAULT_BOLD);
                ask.setTextColor(Neu.WARN);
                ask.setPadding(0, dp(8), 0, 0);
                card.addView(ask);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.addView(teachButton(40), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(teachButton(50), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                card.addView(row, matchWrap());
            } else {
                Button fix = secondaryButton("¿Tamaño equivocado?");
                fix.setTextSize(11f);
                fix.setOnClickListener(v -> dialogBuilder()
                        .setTitle("TAMAÑO DE ESTE ROLLO")
                        .setItems(new String[]{"40 MM (12×40)", "50 MM (14×50)"}, (d, which) -> {
                            PrinterStatusStore.teachRoll(this, which == 0 ? 40 : 50);
                            showHome();
                        })
                        .setNegativeButton("CANCELAR", null)
                        .show());
                card.addView(fix);
            }
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(actions, matchWrap());

        Button refresh = secondaryButton("Actualizar");
        refresh.setTextSize(12f);
        refresh.setMinHeight(dp(56));
        refresh.setOnClickListener(v -> withBluetoothPermission(() -> {
            refresh.setEnabled(false);
            refresh.setText("CONECTANDO…");
            directPrinter.refreshStatus(error -> {
                if (currentBackAction == null) showHome();
                if (error != null) showAlert("No se pudo leer la impresora", error);
            });
        }));
        actions.addView(refresh, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (PrinterLink.isOpen()) {
            // La conexión se queda abierta 3 min tras imprimir; esto la suelta para la app NIIMBOT.
            Button free = secondaryButton("Soltar");
            free.setTextSize(12f);
            free.setMinHeight(dp(56));
            free.setOnClickListener(v -> {
                PrinterLink.release();
                toast("Impresora liberada.");
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (currentBackAction == null) showHome();
                }, 400);
            });
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            fp.setMargins(dp(8), 0, 0, 0);
            actions.addView(free, fp);
        }
    }

    private Button teachButton(int mm) {
        Button button = accentButton("Es de " + mm + " mm");
        button.setTextSize(13f);
        button.setOnClickListener(v -> {
            PrinterStatusStore.teachRoll(this, mm);
            toast("Rollo guardado: " + mm + " mm.");
            showHome();
        });
        return button;
    }

    private void showScannedCatalog() {
        currentBackAction = this::showHome;
        LinearLayout content = screen("Catálogo");
        List<CatalogStore.ScannedItem> items = sortedByWeight(catalog.getScanned());
        if (items.isEmpty()) {
            content.addView(body("Todavía no hay productos. Usa + para ingresar el primero con el lector Steren o con la cámara."));
        }
        {
            TextView searchLabel = body("Buscar por nombre o por peso (± 20)");
            searchLabel.setTextSize(12f);
            searchLabel.setTypeface(Typeface.DEFAULT_BOLD);
            searchLabel.setTextColor(Neu.MUTED);
            searchLabel.setPadding(0, 0, 0, dp(6));
            content.addView(searchLabel);

            // Buscador y, a su derecha, + para INGRESAR PRODUCTO.
            LinearLayout searchRow = new LinearLayout(this);
            searchRow.setOrientation(LinearLayout.HORIZONTAL);
            searchRow.setGravity(Gravity.CENTER_VERTICAL);
            searchRow.setClipChildren(false);
            EditText search = textField("");
            search.setHint("NOMBRE O PESO");
            LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            searchParams.setMargins(0, 0, dp(6), 0);
            searchRow.addView(search, searchParams);
            Button addProduct = primaryButton("+");
            addProduct.setTextSize(26f);
            addProduct.setPadding(0, 0, 0, dp(2));
            addProduct.setContentDescription("INGRESAR PRODUCTO");
            addProduct.setOnClickListener(v -> showIntake());
            searchRow.addView(addProduct, new LinearLayout.LayoutParams(dp(70), dp(70)));
            LinearLayout.LayoutParams rowParams = matchWrap();
            rowParams.setMargins(0, 0, 0, dp(6));
            content.addView(searchRow, rowParams);

            LinearLayout results = new LinearLayout(this);
            results.setOrientation(LinearLayout.VERTICAL);
            content.addView(results, matchWrap());

            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    refreshSearchResults(results, items, s.toString());
                }
            });

            TextView listLabel = body("Todos los productos · peso de menor a mayor");
            listLabel.setTextSize(12f);
            listLabel.setTypeface(Typeface.DEFAULT_BOLD);
            listLabel.setTextColor(Neu.MUTED);
            listLabel.setPadding(0, dp(10), 0, dp(4));
            if (!items.isEmpty()) content.addView(listLabel);

            for (CatalogStore.ScannedItem item : items) {
                Button product = primaryButton(catalogLabel(item));
                product.setTag(item.id);
                bindProductButton(product,
                        () -> showScannedProduct(item),
                        () -> confirmMoveToTrash(item.name,
                                () -> catalog.moveScannedToTrash(item.id),
                                this::showScannedCatalog),
                        false);
                content.addView(withThumbnail(item, product));
            }
        }
        setScreen(content);
    }

    /**
     * Número: productos dentro de ± 20 de peso (el más cercano primero) y además los que
     * tengan ese número en el nombre. Texto: productos cuyo nombre o código contenga todas
     * las palabras, sin importar acentos.
     */
    private void refreshSearchResults(LinearLayout results, List<CatalogStore.ScannedItem> items,
                                      String query) {
        results.removeAllViews();
        if (Search.normalize(query).isEmpty()) return;
        final boolean numeric = Search.parseNumber(query) != null;
        List<CatalogStore.ScannedItem> byWeight = new ArrayList<>();
        List<CatalogStore.ScannedItem> byName = new ArrayList<>();
        for (CatalogStore.ScannedItem item : items) {
            if (numeric && Search.weightDiff(query, item.weight) != null) byWeight.add(item);
            else if (Search.matchesText(query, item.name, item.payload)) byName.add(item);
        }
        Collections.sort(byWeight, (x, y) -> Double.compare(
                Math.abs(Search.weightDiff(query, x.weight)), Math.abs(Search.weightDiff(query, y.weight))));
        if (byWeight.isEmpty() && byName.isEmpty()) {
            TextView none = body(numeric ? "Sin productos dentro de ± 20 ni con ese número."
                    : "Ningún producto con ese nombre.");
            none.setTextColor(Neu.MUTED);
            results.addView(none);
            return;
        }
        for (CatalogStore.ScannedItem item : byWeight) {
            double diff = Search.weightDiff(query, item.weight);
            String sign = diff > 0 ? "+" : diff < 0 ? "−" : "±";
            Button result = accentButton(catalogLabel(item) + "   (" + sign + formatNumber(Math.abs(diff)) + ")" + priceSuffix(item));
            result.setOnClickListener(v -> showScannedProduct(item));
            results.addView(withThumbnail(item, result));
        }
        for (CatalogStore.ScannedItem item : byName) {
            Button result = accentButton(catalogLabel(item) + priceSuffix(item));
            result.setOnClickListener(v -> showScannedProduct(item));
            results.addView(withThumbnail(item, result));
        }
    }

    // ------------------------------------------------------------ búsqueda general (lupa)

    /** Lo último que se escribió en la búsqueda general (se conserva al volver). */
    private String globalQuery = "";
    private static final int GLOBAL_SEARCH_LIMIT = 100;

    private void showGlobalSearch() {
        currentBackAction = this::showHome;
        LinearLayout content = screen("Buscar");
        TextView help = body("Escribe letras o números: busca en el nombre y en todos los números del producto (campos, verificador, importe y código completo).");
        help.setTextColor(Neu.MUTED);
        content.addView(help);

        EditText field = textField(globalQuery);
        field.setHint("NOMBRE O NÚMERO");
        field.setSingleLine(true);
        content.addView(field);

        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        content.addView(results, matchWrap());

        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                globalQuery = s.toString();
                refreshGlobalResults(results, globalQuery);
            }
        });

        setScreen(content);
        refreshGlobalResults(results, globalQuery);

        field.setSelection(field.getText().length());
        field.requestFocus();
        field.post(() -> {
            android.view.inputmethod.InputMethodManager keyboard =
                    getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard != null) keyboard.showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void refreshGlobalResults(LinearLayout results, String query) {
        results.removeAllViews();
        if (Search.normalize(query).isEmpty()) return;
        List<GlobalSearch.Hit> hits = GlobalSearch.find(catalog, query);
        TextView count = body(hits.isEmpty() ? "Ningún producto coincide."
                : hits.size() == 1 ? "1 coincidencia"
                : hits.size() > GLOBAL_SEARCH_LIMIT
                ? hits.size() + " coincidencias · se muestran " + GLOBAL_SEARCH_LIMIT + "; escribe más para afinar"
                : hits.size() + " coincidencias");
        count.setTextSize(12f);
        count.setTypeface(Typeface.DEFAULT_BOLD);
        count.setTextColor(Neu.MUTED);
        count.setPadding(0, dp(4), 0, dp(4));
        results.addView(count);
        for (int i = 0; i < hits.size() && i < GLOBAL_SEARCH_LIMIT; i++) {
            GlobalSearch.Hit hit = hits.get(i);
            Button result = accentButton(hit.getLabel());
            result.setOnClickListener(v -> openSearchHit(hit));
            results.addView(result);
        }
    }

    /** Abre el producto encontrado; el botón atrás del teléfono regresa a la búsqueda. */
    private void openSearchHit(GlobalSearch.Hit hit) {
        boolean opened = false;
        switch (hit.section) {
            case "T1":
                for (CatalogStore.T1Item p : catalog.getT1()) if (p.id.equals(hit.id)) { showT1Editor(p); opened = true; break; }
                break;
            case "T1.2":
                for (CatalogStore.T12Item p : catalog.getT12()) if (p.id.equals(hit.id)) { showT12Editor(p); opened = true; break; }
                break;
            case "T1.3":
                for (CatalogStore.T1Item p : catalog.getT13()) if (p.id.equals(hit.id)) { showT13Editor(p); opened = true; break; }
                break;
            case "T2":
                for (CatalogStore.T2Item p : catalog.getT2()) if (p.id.equals(hit.id)) { showT2Editor(p); opened = true; break; }
                break;
            case "T3":
                for (CatalogStore.T3Item p : catalog.getT3()) if (p.id.equals(hit.id)) { showT3Editor(p); opened = true; break; }
                break;
            default:
                for (CatalogStore.ScannedItem p : catalog.getScanned()) if (p.id.equals(hit.id)) { showScannedProduct(p); opened = true; break; }
                break;
        }
        if (!opened) {
            toast("El producto ya no existe.");
            showGlobalSearch();
            return;
        }
        currentBackAction = () -> { flushEditor(); showGlobalSearch(); };
    }

    /** Campo BUSCAR que oculta los productos de [list] que no coinciden. */
    private EditText addListFilter(LinearLayout content, LinearLayout list) {
        EditText field = textField("");
        field.setHint("BUSCAR POR NOMBRE O CÓDIGO");
        content.addView(field);
        TextView none = body("Ningún producto coincide.");
        none.setTextColor(Neu.MUTED);
        none.setVisibility(View.GONE);
        content.addView(none);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String query = s.toString();
                int shown = 0;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    Object text = child.getTag(R.id.search_text);
                    boolean match = Search.matchesText(query, text == null ? "" : text.toString());
                    child.setVisibility(match ? View.VISIBLE : View.GONE);
                    if (match) shown++;
                }
                none.setVisibility(shown == 0 && list.getChildCount() > 0 ? View.VISIBLE : View.GONE);
            }
        });
        return field;
    }

    private List<CatalogStore.ScannedItem> sortedByWeight(List<CatalogStore.ScannedItem> items) {
        List<CatalogStore.ScannedItem> sorted = new ArrayList<>(items);
        // Orden estable: los productos sin peso van al principio (con guion), en su orden original.
        Collections.sort(sorted, (x, y) -> {
            Double a = parseWeight(x.weight);
            Double b = parseWeight(y.weight);
            if (a == null && b == null) return 0;
            if (a == null) return -1;
            if (b == null) return 1;
            return Double.compare(a, b);
        });
        return sorted;
    }

    /** " · ~$23.50" si el producto tiene precio; vacío si no. */
    private String priceSuffix(CatalogStore.ScannedItem item) {
        return item.price == null || item.price.trim().isEmpty() ? "" : " · ~$" + item.price.trim();
    }

    private String catalogLabel(CatalogStore.ScannedItem item) {
        String name = displayName(item.name);
        return item.weight.trim().isEmpty() ? name + " · -" : name + " · " + item.weight + " KG";
    }

    /** Productos guardados solo con foto: «SIN NOMBRE» hasta que se les ponga. */
    private String displayName(String name) {
        return name == null || name.trim().isEmpty() ? "SIN NOMBRE" : name.trim();
    }

    private Double parseWeight(String value) {
        if (value == null) return null;
        String clean = value.trim().replace(',', '.');
        if (clean.isEmpty()) return null;
        try {
            return Double.parseDouble(clean);
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private String formatNumber(double value) {
        if (value == Math.rint(value)) return String.valueOf((long) value);
        String text = String.format(Locale.US, "%.3f", value);
        while (text.endsWith("0")) text = text.substring(0, text.length() - 1);
        if (text.endsWith(".")) text = text.substring(0, text.length() - 1);
        return text;
    }

    private void showTrash() {
        currentBackAction = this::showHome;
        LinearLayout content = screen("Papelera");
        navTab = NavBar.Tab.TRASH;
        List<CatalogStore.TrashItem> items = catalog.getTrash();
        if (items.isEmpty()) {
            content.addView(body("LA PAPELERA ESTÁ VACÍA."));
        } else {
            content.addView(body("MANTÉN PRESIONADO UN PRODUCTO DURANTE DOS SEGUNDOS PARA RESTABLECERLO O ELIMINARLO DEFINITIVAMENTE."));
            for (CatalogStore.TrashItem item : items) {
                Button product = primaryButton(item.name + " · " + item.section);
                product.setTag(item.trashId);
                bindProductButton(product,
                        () -> toast("MANTÉN PRESIONADO DOS SEGUNDOS."),
                        () -> confirmTrashAction(item),
                        false);
                content.addView(product);
            }
        }
        setScreen(content);
    }

    private void confirmMoveToTrash(String productName, Runnable deleteAction, Runnable refreshAction) {
        AlertDialog dialog = dialogBuilder()
                .setTitle("ELIMINAR PRODUCTO?")
                .setMessage(upper(productName))
                .setNegativeButton("NO", null)
                .setPositiveButton("SÍ", (ignored, which) -> {
                    deleteAction.run();
                    toast("PRODUCTO ENVIADO A LA PAPELERA.");
                    refreshAction.run();
                })
                .create();
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
    }

    private void confirmTrashAction(CatalogStore.TrashItem item) {
        AlertDialog dialog = dialogBuilder()
                .setTitle("RESTABLECER")
                .setMessage(upper(item.name + " · " + item.section))
                .setPositiveButton("SÍ", (ignored, which) -> {
                    catalog.restoreTrash(item.trashId);
                    toast("PRODUCTO RESTABLECIDO.");
                    showTrash();
                })
                .setNegativeButton("ELIMINAR", (ignored, which) -> {
                    catalog.deleteTrashForever(item.trashId);
                    toast("PRODUCTO ELIMINADO DEFINITIVAMENTE.");
                    showTrash();
                })
                .create();
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
    }

    private void showScannedProduct(CatalogStore.ScannedItem item) {
        currentBackAction = this::showScannedCatalog;
        final BarcodeKind kind;
        final Bitmap bitmap;
        try {
            kind = BarcodeKind.valueOf(item.kind);
            bitmap = renderBarcode(item.payload, item.payload, kind, Origin.HOME);
        } catch (Exception error) {
            showAlert("No se pudo abrir el producto", message(error));
            return;
        }

        // El encabezado es el nombre del producto.
        String title = displayName(item.name);
        LinearLayout content = screen(title);

        // Foto del producto (≈3.3 × 4 cm); si no tiene, el recuadro de «falta foto».
        content.addView(productPhotoView(item));

        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setAdjustViewBounds(true);
        image.setBackground(labelBackground());
        image.setPadding(dp(8), dp(12), dp(8), dp(12));
        content.addView(image, matchWrap());

        EditText productName = textField(item.name);
        productName.setHint("NOMBRE DEL PRODUCTO");
        content.addView(productName);

        EditText[] weightPrice = addWeightPriceFields(content, item.weight, item.price);
        EditText weight = weightPrice[0];
        EditText price = weightPrice[1];

        // DESHACER y guardar al salir, como en los productos de T1, T1.2, T1.3, T2 y T3.
        // Valores anteriores = los del último ACTUALIZAR; originales = los del último respaldo.
        final ProductForm form = new ProductForm("CATÁLOGO", item.id, null,
                values -> catalog.saveScanned(new CatalogStore.ScannedItem(item.id, values.optString("name"),
                        item.payload, item.kind, values.optString("weight"), values.optString("price"))))
                .field("name", productName).field("weight", weight).field("price", price).start();

        // Orden (1.28): Imprimir, Detalles, Actualizar, Guardar en galería, Deshacer.
        // La foto se toma o cambia tocando su recuadro (arriba).
        // 1. Imprimir: impresión directa, sin guardar ni nombrar.
        Button direct = primaryButton("Imprimir");
        direct.setOnClickListener(v -> {
            String weightValue = keepWeight(item, weight, price);
            String subtitle = weightValue.isEmpty()
                    ? upper(item.name)
                    : upper(item.name) + " · " + weightValue + " KG";
            showPrintDialog(item.name, item.payload, item.payload, kind, false, false, false, subtitle, null,
                    galleryName(item.name, weightValue));
        });
        content.addView(direct);

        // 2. Detalles: qué contiene y si cuadra con T1, T1.2, T1.3, T2 o T3.
        Button details = accentButton("Detalles");
        details.setOnClickListener(v -> showCodeDetails(kind, item.payload, null));
        content.addView(details);

        // 3. Actualizar: guarda nombre, peso y precio solo en Cornucopia (sin crear imagen en la galería).
        Button update = primaryButton("Actualizar");
        update.setOnClickListener(v -> {
            String newName = requireName(productName.getText().toString());
            if (newName == null) return;
            String newWeight = weight.getText().toString().trim();
            String newPrice = price.getText().toString().trim();
            CatalogStore.ScannedItem current = catalog.findScanned(item.id);
            CatalogStore.ScannedItem base = current != null ? current : item;
            JSONObject values = jsonOf("name", newName, "weight", newWeight, "price", newPrice);
            if (newName.equals(base.name) && newWeight.equals(base.weight) && newPrice.equals(base.price)) {
                form.generated(values);
                toast("No hay cambios.");
                return;
            }
            CatalogStore.ScannedItem updated = new CatalogStore.ScannedItem(
                    item.id, newName, item.payload, item.kind, newWeight, newPrice);
            catalog.saveScanned(updated);
            form.generated(values);
            editorAutoSave = null;
            toast("Producto actualizado.");
            showScannedProduct(updated);
        });
        content.addView(update);

        // 4. Guardar en galería: NOMBRE-PESO.png (sin peso: NOMBRE.png).
        final Uri[] savedHere = {null};
        Button saveToGallery = secondaryButton("Guardar en galería");
        saveToGallery.setOnClickListener(v -> {
            String weightValue = keepWeight(item, weight, price);
            saveToGallery.setEnabled(false);
            runAsync(() -> saveToGallery(bitmap, galleryName(item.name, weightValue)), uri -> {
                lastSavedImage = uri;
                savedHere[0] = uri;
                saveToGallery.setText("GUARDADO EN GALERÍA");
                toast("Imagen guardada en Pictures/Cornucopia.");
            });
        });
        content.addView(saveToGallery);

        // 5. Deshacer: valores anteriores o valores originales.
        Button undo = secondaryButton("Deshacer");
        undo.setOnClickListener(v -> showUndo(form));
        content.addView(undo);
        setScreen(content);
        editorAutoSave = form::saveIfChanged;
    }

    /** La imagen NOMBRE-PESO.png que Cornucopia guardó en Pictures/Cornucopia, o null. */
    private Uri findGalleryImage(String fileName) {
        String[] projection = {MediaStore.Images.Media._ID};
        String where = MediaStore.Images.Media.DISPLAY_NAME + "=? AND " + MediaStore.Images.Media.RELATIVE_PATH + "=?";
        try (android.database.Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection, where, new String[]{fileName, "Pictures/Cornucopia/"},
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c != null && c.moveToFirst()) {
                return android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
            }
        } catch (RuntimeException ignored) {
            // Sin acceso a la galería: se trata como si no hubiera imagen.
        }
        return null;
    }

    /** Fila del Catálogo: vista previa de la foto a la izquierda y el botón del producto. */
    private View withThumbnail(CatalogStore.ScannedItem item, Button button) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView thumb = new ImageView(this);
        thumb.setImageDrawable(ProductPhotos.placeholder(this));
        thumb.setScaleType(ImageView.ScaleType.FIT_XY);
        thumb.setContentDescription("FOTO DE " + upper(item.name));
        final float radius = dp(10);
        thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        thumb.setClipToOutline(true);
        thumb.setOnClickListener(v -> showScannedProduct(item));
        LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(dp(50), dp(60));
        thumbParams.setMargins(0, 0, dp(4), 0);
        row.addView(thumb, thumbParams);
        row.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (ProductPhotos.has(this, item.id)) {
            final int size = dp(120);
            background.execute(() -> {
                Bitmap small = ProductPhotos.thumbnail(this, item.id, size);
                if (small != null) main.post(() -> {
                    thumb.setImageBitmap(small);
                    thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                });
            });
        }
        return row;
    }

    /** Recuadro de ≈3.3 × 4 cm con la foto del producto, centrado. Tocarlo abre las opciones. */
    private View productPhotoView(CatalogStore.ScannedItem item) {
        int width = Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_MM, 33f, getResources().getDisplayMetrics()));
        int height = Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_MM, 40f, getResources().getDisplayMetrics()));
        ImageView photo = new ImageView(this);
        Bitmap saved = ProductPhotos.load(this, item.id);
        if (saved != null) {
            photo.setImageBitmap(saved);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photo.setContentDescription("FOTO DE " + upper(item.name));
        } else {
            photo.setImageDrawable(ProductPhotos.placeholder(this));
            photo.setScaleType(ImageView.ScaleType.FIT_XY);
            photo.setContentDescription("SIN FOTO");
        }
        final float radius = dp(14);
        photo.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        photo.setClipToOutline(true);
        photo.setOnClickListener(v -> chooseProductPhoto(item));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.setMargins(0, 0, 0, dp(14));
        photo.setLayoutParams(params);
        return photo;
    }

    private void chooseProductPhoto(CatalogStore.ScannedItem item) {
        boolean hasPhoto = ProductPhotos.has(this, item.id);
        AlertDialog.Builder builder = dialogBuilder()
                .setTitle("FOTO DEL PRODUCTO")
                .setMessage(hasPhoto
                        ? "Puedes cambiar la foto o quitarla."
                        : "Toma una foto del producto o elige una de la galería.")
                .setPositiveButton("TOMAR FOTO", (d, w) -> {
                    photoProductId = item.id;
                    takePhoto(REQUEST_PRODUCT_PHOTO_CAMERA, "PRODUCTO_", "Pictures/Cornucopia/Productos");
                })
                .setNeutralButton("ELEGIR IMAGEN", (d, w) -> {
                    photoProductId = item.id;
                    pickImage(REQUEST_PRODUCT_PHOTO_PICK);
                });
        if (hasPhoto) {
            builder.setNegativeButton("QUITAR FOTO", (d, w) -> dialogBuilder()
                    .setTitle("¿QUITAR LA FOTO?")
                    .setMessage("El producto se queda; solo se quita su foto.")
                    .setPositiveButton("QUITAR", (d2, w2) -> {
                        ProductPhotos.delete(this, item.id);
                        CatalogBackup.markChanged(this);
                        reopenScanned(item.id);
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show());
        } else {
            builder.setNegativeButton("CANCELAR", null);
        }
        builder.show();
    }

    /** Copia la foto (reducida) a la app y vuelve a mostrar el producto. */
    private void saveProductPhoto(String productId, android.net.Uri source, boolean deleteSource) {
        photoProductId = null;
        toast("Guardando foto…");
        runAsync(() -> {
            try {
                ProductPhotos.saveFrom(this, productId, source);
            } finally {
                // La foto de la cámara ya quedó dentro de la app: no se deja copia en la galería.
                if (deleteSource) {
                    try { getContentResolver().delete(source, null, null); } catch (Exception ignored) {}
                }
            }
            return Boolean.TRUE;
        }, ok -> {
            CatalogBackup.markChanged(this);
            if (intake != null && productId.equals(intake.id)) showIntakeForm();
            else reopenScanned(productId);
        });
    }

    private void reopenScanned(String productId) {
        for (CatalogStore.ScannedItem candidate : catalog.getScanned()) {
            if (candidate.id.equals(productId)) {
                showScannedProduct(candidate);
                return;
            }
        }
        showScannedCatalog();
    }

    /** Guarda en el catálogo el peso escrito (si cambió) y lo devuelve. */
    /** Guarda el peso y el precio escritos (si cambiaron) y regresa el peso. */
    private String keepWeight(CatalogStore.ScannedItem item, EditText field, EditText priceField) {
        String value = field.getText().toString().trim();
        String priceValue = priceField.getText().toString().trim();
        if (!value.equals(item.weight) || !priceValue.equals(item.price)) {
            catalog.saveScanned(new CatalogStore.ScannedItem(
                    item.id, item.name, item.payload, item.kind, value, priceValue));
        }
        return value;
    }

    private String galleryName(String name, String weight) {
        String base = upper(name == null ? "" : name.trim());
        if (base.isEmpty()) base = "CORNUCOPIA";
        return sanitizeFilename(weight == null || weight.isEmpty() ? base : base + "-" + weight);
    }

    // ------------------------------------------------------------ impresión directa

    /**
     * Ventana con la vista previa real de la etiqueta (largo y centrado con la impresora,
     * el rollo y la receta actuales) y los botones D1, D2 y D1 & 2. Si [repeatDensities]
     * no es null, añade un botón REPETIR con esas densidades.
     */
    private void showPrintDialog(String name, String payload, String displayCode, BarcodeKind kind,
                                 boolean t12, boolean original, boolean startB, String subtitle, int[] repeatDensities,
                                 String niimbotName) {
        final DirectLabels.Spec spec;
        final Bitmap preview;
        final String recipe;
        try {
            spec = DirectLabels.forBarcode(payload, displayCode, kind, t12, original, startB);
            directPrinter.check(spec);
            preview = directPrinter.preview(spec, Recipes.suggestedDensity(this, kind == BarcodeKind.CODE128));
            recipe = directPrinter.previewText(spec);
        } catch (Exception error) {
            showAlert("No se puede imprimir directo", message(error));
            return;
        }
        final PrintLog.Request base = new PrintLog.Request(name == null ? "" : name, payload,
                displayCode, kind, t12, new int[]{1}, original, startB);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(6), dp(20), dp(4));

        TextView info = body(subtitle);
        info.setTextSize(13f);
        info.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(info);

        ImageView image = new ImageView(this);
        image.setImageBitmap(preview);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("VISTA PREVIA DE LA ETIQUETA");
        LinearLayout.LayoutParams imageParams = matchWrap();
        imageParams.setMargins(0, dp(6), 0, dp(4));
        box.addView(image, imageParams);

        TextView recipeText = body(recipe + "\nASÍ SALDRÁ: LA ORILLA OSCURA ES EL BORDE DE LA ETIQUETA.");
        recipeText.setTextSize(11f);
        recipeText.setTextColor(Neu.MUTED);
        box.addView(recipeText);
        if (!PrinterStatusStore.hasData(this)) {
            TextView warn = body("SIN DATOS DE LA IMPRESORA: LA VISTA PREVIA SUPONE "
                    + PrintSettings.printer(this).getDisplayName().toUpperCase(Locale.ROOT)
                    + " Y ETIQUETA DE " + PrintSettings.effectiveLabelMm(this) + " MM.");
            warn.setTextSize(11f);
            warn.setTextColor(Neu.WARN);
            box.addView(warn);
        }
        if (PrinterStatusStore.rollIsLow(this)) {
            int left = PrinterStatusStore.remaining(this);
            TextView warn = body(left == 0 ? "⚠ EL ROLLO ESTÁ TERMINADO SEGÚN EL CHIP."
                    : "⚠ QUEDAN " + left + " ETIQUETAS EN EL ROLLO.");
            warn.setTextSize(12f);
            warn.setTypeface(Typeface.DEFAULT_BOLD);
            warn.setTextColor(Neu.WARN);
            box.addView(warn);
        }

        AlertDialog dialog = dialogBuilder()
                .setTitle("IMPRIMIR")
                .setView(box)
                .setNegativeButton("CANCELAR", null)
                .create();
        dialog.setCanceledOnTouchOutside(true);

        if (repeatDensities != null && repeatDensities.length > 0) {
            Button again = densityButton("REPETIR", dialog, spec, repeatDensities, base,
                    primaryButton("REPETIR · " + new PrintLog.Request("", "", "", kind, t12, repeatDensities).densitiesText()));
            again.setLayoutParams(matchWrap());
            box.addView(again);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(row, matchWrap());

        // Densidad sugerida: la de la receta (impresora × etiqueta × código).
        boolean recommendD2 = Recipes.suggestedDensity(this, kind == BarcodeKind.CODE128) == 2;
        boolean quiet = repeatDensities != null;
        // La sugerida va en índigo (salvo cuando REPETIR ya es la tecla índigo).
        row.addView(densityButton("D1", dialog, spec, new int[]{1}, base,
                recommendD2 ? secondaryButton("D1")
                        : quiet ? accentButton("D1\nSUGERIDA") : primaryButton("D1\nSUGERIDA")));
        row.addView(densityButton("D2", dialog, spec, new int[]{2}, base,
                !recommendD2 ? secondaryButton("D2")
                        : quiet ? accentButton("D2\nSUGERIDA") : primaryButton("D2\nSUGERIDA")));
        row.addView(densityButton("D1 & 2", dialog, spec, new int[]{1, 2}, base, secondaryButton("D1 & 2")));

        // Imprimir con la app oficial NIIMBOT (guarda el PNG y la abre).
        Button niimbot = accentButton("Imprimir en NIIMBOT");
        niimbot.setLayoutParams(matchWrap());
        niimbot.setOnClickListener(v -> {
            dialog.dismiss();
            Origin origin = original ? Origin.T3 : t12 ? Origin.T12 : startB ? Origin.T1 : Origin.HOME;
            try {
                Bitmap png = renderBarcode(payload, displayCode, kind, origin);
                requestNiimbotAutomation(png, null, niimbotName != null && !niimbotName.isEmpty()
                        ? niimbotName : "CORNUCOPIA_NIIMBOT_" + System.currentTimeMillis());
            } catch (Exception error) {
                showAlert("No se pudo generar", message(error));
            }
        });
        box.addView(niimbot);
        dialog.show();
    }

    private Button densityButton(String label, AlertDialog dialog, DirectLabels.Spec spec,
                                 int[] densities, PrintLog.Request base, Button button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(0, dp(2), 0, dp(2));
        button.setLayoutParams(params);
        button.setMinHeight(dp(74));
        boolean twoLines = button.getText().toString().contains("\n");
        button.setTextSize(twoLines ? 13f : (label.length() > 2 ? 14f : 17f));
        button.setMaxLines(2);
        int m = Neu.marginPx(this);
        button.setPadding(m + dp(2), m + dp(8), m + dp(2), m + dp(8));
        final PrintLog.Request request = new PrintLog.Request(base.name, base.payload, base.displayCode,
                base.kind, base.t12, densities.clone(), base.original, base.startB);
        button.setOnClickListener(v -> {
            dialog.dismiss();
            withBluetoothPermission(() -> startDirectPrint(spec, densities, request));
        });
        return button;
    }

    private void startDirectPrint(DirectLabels.Spec spec, int[] densities, PrintLog.Request request) {
        if (directPrinter.isBusy()) {
            toast("Ya hay una impresión en curso.");
            return;
        }
        TextView status = body("Conectando con la impresora NIIMBOT…");
        status.setPadding(dp(22), dp(12), dp(22), dp(4));
        AlertDialog progress = dialogBuilder()
                .setTitle("IMPRIMIENDO")
                .setView(status)
                .setCancelable(false)
                .create();
        progress.show();
        directPrinter.print(spec, densities, new DirectPrinter.Callback() {
            @Override
            public void onStatus(String message) {
                status.setText(upper(message));
            }

            @Override
            public void onDone(int printed, int total) {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                toast(printed == 1 ? "Listo: 1 etiqueta impresa." : "Listo: " + printed + " etiquetas impresas.");
                if (currentBackAction == null) showHome();
                if (PrinterStatusStore.rollIsLow(MainActivity.this)) {
                    int left = PrinterStatusStore.remaining(MainActivity.this);
                    toast(left == 0 ? "Rollo terminado." : "Quedan " + left + " etiquetas en el rollo.");
                }
            }

            @Override
            public void onError(String message, int printed, int total) {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                showAlert("No se pudo imprimir",
                        "Se imprimieron " + printed + " de " + total + ". " + message);
            }
        }, request);
    }

    private void withBluetoothPermission(Runnable action) {
        List<String> missing = new ArrayList<>();
        for (String permission : bluetoothPermissions()) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) missing.add(permission);
        }
        if (missing.isEmpty()) {
            action.run();
            return;
        }
        pendingAfterPermission = action;
        requestPermissions(missing.toArray(new String[0]), REQUEST_BLUETOOTH);
    }

    private String[] bluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_BLUETOOTH) return;
        Runnable action = pendingAfterPermission;
        pendingAfterPermission = null;
        boolean granted = grantResults.length > 0;
        for (int result : grantResults) granted &= result == PackageManager.PERMISSION_GRANTED;
        if (granted && action != null) {
            action.run();
        } else {
            showAlert("Falta un permiso",
                    "Sin el permiso de Dispositivos cercanos no se puede hablar con la impresora.");
        }
    }

    private Bitmap renderBarcode(String payload, String displayCode, BarcodeKind kind,
                                 Origin origin) throws Exception {
        if (kind == BarcodeKind.EAN13) {
            Ean13Codec.validate(payload);
            return Ean13Renderer.render(payload);
        }
        if (kind == BarcodeKind.CODE128 && (origin == Origin.T3 || origin == Origin.T13)) {
            // Mismo patrón que las etiquetas originales de T3: Start C, 7 pares, Code B y
            // el último dígito (igual que T1.2). La impresión directa usa el CODE 128 normal.
            Code128Codec.Encoded encoded = Code128Codec.encodeT12Digits(payload);
            String verified = Code128Codec.decodeAndValidate(encoded.symbols);
            if (!payload.equals(verified)) throw new IllegalStateException("El contenido verificado no coincide.");
            return BarcodeRenderer.renderT12(payload, payload);
        }
        if (kind == BarcodeKind.CODE128 && origin == Origin.T12) {
            Code128Codec.Encoded encoded = Code128Codec.encodeT12Digits(payload);
            String verified = Code128Codec.decodeAndValidate(encoded.symbols);
            if (!payload.equals(verified)) throw new IllegalStateException("El contenido verificado no coincide.");
            return BarcodeRenderer.renderT12(payload, displayCode);
        }
        if (kind == BarcodeKind.CODE128 && origin == Origin.T1) {
            // Igual que las etiquetas "PLU:": START B → 1 dígito → CODE C → 9 pares.
            Code128Codec.Encoded encoded = Code128Codec.encodeStartB(payload);
            String verified = Code128Codec.decodeAndValidate(encoded.symbols);
            if (!payload.equals(verified)) throw new IllegalStateException("El contenido verificado no coincide.");
            return BarcodeRenderer.renderStartB(payload);
        }
        return ZxingBarcodeRenderer.render(kind, payload);
    }

    private void requestNiimbotAutomation(Bitmap bitmap, Button button, String automaticName) {
        // La app NIIMBOT necesita la impresora: se suelta la conexión que Cornucopia mantiene.
        PrinterLink.release();
        if (getPackageManager().getLaunchIntentForPackage(NiimbotAutomationService.NIIMBOT_PACKAGE) == null) {
            showAlert("NIIMBOT no está instalada", "Instala o habilita la aplicación oficial NIIMBOT para continuar.");
            return;
        }
        if (!isAutomationServiceEnabled()) {
            dialogBuilder()
                    .setTitle("ACTIVA LA AUTOMATIZACIÓN")
                    .setMessage("ANDROID REQUIERE ACTIVAR UNA VEZ EL SERVICIO “CORNUCOPIA · AUTOMATIZACIÓN NIIMBOT”. " +
                            "EN ACCESIBILIDAD, SELECCIÓNALO Y PERMITE SU USO. DESPUÉS VUELVE A CORNUCOPIA Y PULSA NUEVAMENTE IMPRIMIR.")
                    .setNegativeButton("CANCELAR", null)
                    .setPositiveButton("ABRIR ACCESIBILIDAD", (dialog, which) -> {
                        try {
                            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                        } catch (Exception error) {
                            showAlert("No se pudieron abrir los ajustes", message(error));
                        }
                    })
                    .show();
            return;
        }

        // button puede ser null (desde la ventana IMPRIMIR, que ya se cerró).
        final String original = button == null ? "" : button.getText().toString();
        if (button != null) {
            button.setEnabled(false);
            button.setText("PREPARANDO PNG PARA NIIMBOT…");
        } else {
            toast("Preparando PNG para NIIMBOT…");
        }
        runAsync(() -> saveToGallery(bitmap, automaticName), uri -> {
            lastSavedImage = uri;
            NiimbotAutomationService.arm(this);
            Intent launch = getPackageManager().getLaunchIntentForPackage(NiimbotAutomationService.NIIMBOT_PACKAGE);
            if (launch == null) {
                NiimbotAutomationService.cancel(this);
                if (button != null) {
                    button.setText(original);
                    button.setEnabled(true);
                }
                showAlert("No se pudo abrir NIIMBOT", "La aplicación oficial NIIMBOT no está disponible.");
                return;
            }
            if (button != null) {
                button.setText(original);
                button.setEnabled(true);
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(launch);
        });
    }

    private boolean isAutomationServiceEnabled() {
        String expected = new ComponentName(this, NiimbotAutomationService.class).flattenToString();
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) return false;
        for (String component : enabled.split(":")) {
            if (expected.equalsIgnoreCase(component)) return true;
        }
        return false;
    }

    private void scanBarcode() {
        if (scanner == null) {
            showAlert("Escáner no disponible", "El escáner no está disponible en este dispositivo.");
            return;
        }
        scanner.startScan()
                .addOnSuccessListener(barcode -> {
                    String value = barcode.getRawValue();
                    BarcodeKind kind = kindFromFormat(barcode.getFormat());
                    if (value == null || value.isEmpty() || kind == null) {
                        showAlert("Formato no compatible", "No se pudo reconocer un formato admitido.");
                        return;
                    }
                    try {
                        if (kind == BarcodeKind.EAN13) Ean13Codec.validate(value);
                        else ZxingBarcodeRenderer.render(kind, value);
                        scannedSymbols = null; // la cámara no entrega las barras
                        scannedSymbolsPayload = null;
                        continueScannedCode(kind, value);
                    } catch (Exception error) {
                        showAlert("Código no válido", message(error));
                    }
                })
                .addOnCanceledListener(() -> toast("Escaneo cancelado."))
                .addOnFailureListener(error -> showAlert("No se pudo escanear", message(error)));
    }

    private void continueScannedCode(BarcodeKind kind, String value) {
        CatalogStore.ScannedItem existing = catalog.findScannedByPayload(value);
        if (existing == null) {
            showCodeReview(kind.label + " escaneado", value, kind, Origin.HOME, false, null);
            return;
        }
        dialogBuilder()
                .setTitle("CÓDIGO YA REGISTRADO")
                .setMessage("ESTE CÓDIGO YA EXISTE EN EL CATÁLOGO COMO “" + upper(existing.name) +
                        "”. ¿DESEAS REEMPLAZARLO?")
                .setNegativeButton("NO", (dialog, which) ->
                        toast("SE CONSERVÓ EL PRODUCTO EXISTENTE."))
                .setPositiveButton("SÍ", (dialog, which) -> {
                    catalog.deleteScanned(existing.id);
                    showCodeReview(kind.label + " escaneado", value, kind, Origin.HOME, false, null);
                })
                .show();
    }

    private BarcodeKind kindFromFormat(int format) {
        if (format == Barcode.FORMAT_EAN_13) return BarcodeKind.EAN13;
        if (format == Barcode.FORMAT_EAN_8) return BarcodeKind.EAN8;
        if (format == Barcode.FORMAT_UPC_A) return BarcodeKind.UPCA;
        if (format == Barcode.FORMAT_UPC_E) return BarcodeKind.UPCE;
        if (format == Barcode.FORMAT_CODE_128) return BarcodeKind.CODE128;
        return null;
    }

    private Uri saveToGallery(Bitmap bitmap, String requestedName) throws Exception {
        String fileName = requestedName.toLowerCase().endsWith(".png") ? requestedName : requestedName + ".png";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Cornucopia");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IllegalStateException("No se pudo crear la imagen en la galería.");
        try {
            try (OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                if (out == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new IllegalStateException("No se pudo guardar el PNG.");
                }
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, ready, null, null);
            return uri;
        } catch (Exception error) {
            getContentResolver().delete(uri, null, null);
            throw error;
        }
    }

    private void openLastImage() {
        if (lastSavedImage == null) return;
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(lastSavedImage, "image/png");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (Exception error) {
            showAlert("No se pudo abrir", "No se encontró una aplicación para abrir la imagen.");
        }
    }

    private <T> void runAsync(Callable<T> task, Consumer<T> success) {
        background.execute(() -> {
            try {
                T result = task.call();
                main.post(() -> success.accept(result));
            } catch (Exception error) {
                main.post(() -> showAlert("Ocurrió un error", message(error)));
            }
        });
    }

    // ------------------------------------------------------------ lector Steren

    /** Ventanas de la app: también reciben las lecturas del lector mientras están abiertas. */
    private AlertDialog.Builder dialogBuilder() {
        return new AlertDialog.Builder(this) {
            @Override
            public AlertDialog create() {
                AlertDialog dialog = super.create();
                dialog.setOnKeyListener((d, keyCode, event) -> scannerInput.handle(event));
                return dialog;
            }
        };
    }

    /** Llegó una lectura del lector Steren (desde cualquier pantalla). */
    void onScannerRead(String text) {
        ScanCode.Read read = ScanCode.classify(text);
        if (read == null) {
            toast("Lectura no compatible: " + text);
            return;
        }
        if (scanTarget != null) {
            scanTarget.accept(read);
            return;
        }
        showScanPopup(read);
    }

    /**
     * Ventana emergente de una lectura: el PNG, dónde está el código (con botón para abrir su
     * ficha) o, si no está en ninguna parte, a qué sección agregarlo.
     */
    private void showScanPopup(ScanCode.Read read) {
        if (scanPopup != null && scanPopup.isShowing()) scanPopup.dismiss();
        Bitmap bitmap;
        try {
            bitmap = renderBarcode(read.payload, read.payload, read.kind, Origin.HOME);
        } catch (Exception error) {
            toast("No se pudo generar " + read.payload + ": " + message(error));
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setAdjustViewBounds(true);
        image.setBackground(labelBackground());
        image.setPadding(dp(8), dp(10), dp(8), dp(10));
        image.setContentDescription("CÓDIGO " + read.payload);
        LinearLayout.LayoutParams imageParams = matchWrap();
        imageParams.setMargins(0, 0, 0, dp(12));
        box.addView(image, imageParams);

        List<ScanCode.Match> matches = ScanCode.matches(read.kind, read.payload, catalog);
        List<String> formulas = CodeDetails.formulas(read.kind, read.payload);
        TextView status;
        if (!matches.isEmpty()) {
            List<String> labels = new ArrayList<>();
            for (ScanCode.Match m : matches) labels.add(m.getLabel());
            status = body("YA ESTÁ EN: " + String.join("; ", labels) + ".");
            status.setTextColor(Neu.OK);
        } else {
            String text = "NO ESTÁ EN NINGUNA SECCIÓN NI EN EL CATÁLOGO.";
            if (!formulas.isEmpty()) text += "\nTIENE LA FÓRMULA DE " + String.join(" Y ", formulas) + ".";
            status = body(text);
            status.setTextColor(Neu.WARN);
        }
        box.addView(status);

        AlertDialog dialog = dialogBuilder()
                .setTitle(read.kind.label + " · " + read.payload)
                .setView(scrollable(box))
                .setNegativeButton("CERRAR", null)
                .create();
        dialog.setCanceledOnTouchOutside(true);

        if (!matches.isEmpty()) {
            int shown = 0;
            for (ScanCode.Match match : matches) {
                if (shown++ == 6) break;
                Button open = primaryButton("Abrir " + match.getLabel());
                open.setOnClickListener(v -> { dialog.dismiss(); openMatch(match); });
                box.addView(open, matchWrap());
            }
        } else {
            for (String section : ScanCode.addOptions(read)) {
                Button add = primaryButton("CATÁLOGO".equals(section) ? "Agregar al catálogo" : "Agregar a " + section);
                add.setOnClickListener(v -> { dialog.dismiss(); addScannedRead(section, read); });
                box.addView(add, matchWrap());
            }
        }
        scanPopup = dialog;
        dialog.show();
    }

    private ScrollView scrollable(View view) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view, matchWrap());
        return scroll;
    }

    /** Abre la ficha del producto: en el Catálogo, o la edición de campos en T1…T3. */
    private void openMatch(ScanCode.Match match) {
        switch (match.section) {
            case "T1":
                for (CatalogStore.T1Item p : catalog.getT1()) if (p.id.equals(match.id)) { showT1Editor(p); return; }
                break;
            case "T1.3":
                for (CatalogStore.T1Item p : catalog.getT13()) if (p.id.equals(match.id)) { showT13Editor(p); return; }
                break;
            case "T1.2":
                for (CatalogStore.T12Item p : catalog.getT12()) if (p.id.equals(match.id)) { showT12Editor(p); return; }
                break;
            case "T2":
                for (CatalogStore.T2Item p : catalog.getT2()) if (p.id.equals(match.id)) { showT2Editor(p); return; }
                break;
            case "T3":
                for (CatalogStore.T3Item p : catalog.getT3()) if (p.id.equals(match.id)) { showT3Editor(p); return; }
                break;
            default: {
                CatalogStore.ScannedItem item = catalog.findScanned(match.id);
                if (item != null) { showScannedProduct(item); return; }
            }
        }
        toast("El producto ya no está.");
    }

    /**
     * AGREGAR A …: abre el mismo formulario de AGREGAR OTRO CÓDIGO con las cifras del código
     * leído repartidas en sus campos (sin el verificador, que se vuelve a calcular).
     * AGREGAR AL CATÁLOGO: INGRESAR PRODUCTO con este código.
     */
    private void addScannedRead(String section, ScanCode.Read read) {
        String payload = read.payload;
        try {
            switch (section) {
                case "T1": showT1Editor(null, ScanCode.draftT1(payload)); return;
                case "T1.3": showT13Editor(null, ScanCode.draftT1(payload)); return;
                case "T1.2": showT12Editor(null, ScanCode.draftT12(payload)); return;
                case "T2": showT2Editor(null, ScanCode.draftT2(payload)); return;
                case "T3": showT3Editor(null, ScanCode.draftT3(payload)); return;
                default:
                    discardIntakeDraft();
                    intakeSaved = 0;
                    startIntakeDraft(read);
            }
        } catch (RuntimeException error) {
            showAlert("No se pudo agregar", message(error));
        }
    }

    /** Cámara (sin el lector): entrega el código leído. UPC-A se toma como EAN-13 con 0 adelante. */
    private void scanWithCamera(Consumer<ScanCode.Read> target) {
        if (scanner == null) {
            showAlert("Escáner no disponible", "El escáner no está disponible en este dispositivo.");
            return;
        }
        scanner.startScan()
                .addOnSuccessListener(barcode -> {
                    String value = barcode.getRawValue();
                    BarcodeKind kind = kindFromFormat(barcode.getFormat());
                    if (value == null || value.isEmpty() || kind == null) {
                        showAlert("Formato no compatible", "No se pudo reconocer un formato admitido.");
                        return;
                    }
                    if (kind == BarcodeKind.UPCA && value.length() == 12) {
                        kind = BarcodeKind.EAN13;
                        value = "0" + value;
                    }
                    target.accept(new ScanCode.Read(kind, value));
                })
                .addOnCanceledListener(() -> toast("Escaneo cancelado."))
                .addOnFailureListener(error -> showAlert("No se pudo escanear", message(error)));
    }

    // ------------------------------------------------------------ INGRESAR PRODUCTO

    /** Producto que se está capturando (aún sin guardar). */
    private static final class IntakeDraft {
        final String id;
        final String payload;
        final String kind;
        String name = "";
        String weight = "";

        IntakeDraft(String id, String payload, String kind) {
            this.id = id;
            this.payload = payload;
            this.kind = kind;
        }
    }

    private IntakeDraft intake;
    private int intakeSaved;
    private EditText intakeNameField;
    private EditText intakeWeightField;

    /** Botón + del Catálogo: sigue con el producto a medias o espera un código. */
    private void showIntake() {
        if (intake != null) showIntakeForm();
        else showIntakeWaiting();
    }

    private void showIntakeWaiting() {
        currentBackAction = this::closeIntake;
        LinearLayout content = screen("Ingresar producto");

        TextView waiting = new TextView(this);
        waiting.setText("ESPERANDO CÓDIGO…");
        waiting.setTextSize(24f);
        waiting.setTypeface(Typeface.DEFAULT_BOLD);
        waiting.setTextColor(Neu.LAVENDER);
        waiting.setGravity(Gravity.CENTER);
        waiting.setBackground(Neu.field(this));
        waiting.setPadding(dp(12), dp(44), dp(12), dp(44));
        LinearLayout.LayoutParams waitingParams = matchWrap();
        waitingParams.setMargins(0, 0, 0, dp(16));
        content.addView(waiting, waitingParams);

        TextView help = body("Lee el código con el lector Steren. La etiqueta se genera sola y solo escribes nombre, peso y foto.");
        help.setGravity(Gravity.CENTER_HORIZONTAL);
        content.addView(help);
        if (intakeSaved > 0) {
            TextView saved = body("Guardados en esta captura: " + intakeSaved);
            saved.setTextColor(Neu.OK);
            saved.setGravity(Gravity.CENTER_HORIZONTAL);
            content.addView(saved);
        }

        Button camera = secondaryButton("Usar la cámara");
        camera.setOnClickListener(v -> scanWithCamera(this::onIntakeCode));
        content.addView(camera);
        Button done = secondaryButton("Terminar");
        done.setOnClickListener(v -> closeIntake());
        content.addView(done);

        setScreen(content);
        scanTarget = this::onIntakeCode;
    }

    /** Código leído en INGRESAR PRODUCTO (con el lector o con la cámara). */
    private void onIntakeCode(ScanCode.Read read) {
        if (scanPopup != null && scanPopup.isShowing()) scanPopup.dismiss();
        if (intake != null) {
            // Se leyó otro código con uno a medias: si ya se puede guardar, se guarda; si no, se cambia.
            captureIntakeFields();
            if (intakeSavable()) saveIntake();
            else discardIntakeDraft();
            showIntakeWaiting();
        }
        List<ScanCode.Match> matches = ScanCode.matches(read.kind, read.payload, catalog);
        if (!matches.isEmpty()) {
            showIntakeExists(read, matches);
            return;
        }
        startIntakeDraft(read);
    }

    /** YA EXISTE: NOMBRE, con la opción de abrir el producto (no se duplica). */
    private void showIntakeExists(ScanCode.Read read, List<ScanCode.Match> matches) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));
        List<String> labels = new ArrayList<>();
        boolean inCatalog = false;
        for (ScanCode.Match m : matches) {
            labels.add(m.getLabel());
            if ("CATÁLOGO".equals(m.section)) inCatalog = true;
        }
        TextView text = body(read.payload + "\n" + String.join("\n", labels));
        box.addView(text);
        String first = displayName(matches.get(0).name);
        AlertDialog dialog = dialogBuilder()
                .setTitle("YA EXISTE: " + first)
                .setView(scrollable(box))
                .setNegativeButton("SEGUIR", null)
                .create();
        int shown = 0;
        for (ScanCode.Match match : matches) {
            if (shown++ == 4) break;
            Button open = primaryButton("Abrir " + match.getLabel());
            open.setOnClickListener(v -> {
                dialog.dismiss();
                intakeSaved = 0;
                openMatch(match);
            });
            box.addView(open, matchWrap());
        }
        if (!inCatalog) {
            // Está en una sección T pero no en el Catálogo: se puede agregar también ahí.
            Button add = secondaryButton("Agregar al catálogo de todos modos");
            add.setOnClickListener(v -> { dialog.dismiss(); startIntakeDraft(read); });
            box.addView(add, matchWrap());
        }
        scanPopup = dialog;
        dialog.show();
    }

    private void startIntakeDraft(ScanCode.Read read) {
        intake = new IntakeDraft(catalog.newId("scan"), read.payload, read.kind.name());
        showIntakeForm();
    }

    /** La etiqueta ya generada y abajo NOMBRE, PESO y FOTO. */
    private void showIntakeForm() {
        final IntakeDraft draft = intake;
        if (draft == null) {
            showIntakeWaiting();
            return;
        }
        Bitmap bitmap;
        try {
            bitmap = renderBarcode(draft.payload, draft.payload, BarcodeKind.valueOf(draft.kind), Origin.HOME);
        } catch (Exception error) {
            intake = null;
            showAlert("No se pudo generar", message(error));
            showIntakeWaiting();
            return;
        }
        currentBackAction = this::cancelIntakeDraft;
        LinearLayout content = screen("Ingresar producto");

        TextView status = body("Código nuevo: " + draft.payload);
        status.setTextColor(Neu.OK);
        content.addView(status);

        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setAdjustViewBounds(true);
        image.setBackground(labelBackground());
        image.setPadding(dp(8), dp(12), dp(8), dp(12));
        LinearLayout.LayoutParams imageParams = matchWrap();
        imageParams.setMargins(0, 0, 0, dp(14));
        content.addView(image, imageParams);

        EditText name = textField(draft.name);
        name.setHint("NOMBRE DEL PRODUCTO");
        content.addView(name);
        EditText weight = addWeightField(content, draft.weight);

        // Foto: se toma aquí mismo.
        boolean hasPhoto = ProductPhotos.has(this, draft.id);
        ImageView photo = new ImageView(this);
        Bitmap saved = hasPhoto ? ProductPhotos.load(this, draft.id) : null;
        if (saved != null) {
            photo.setImageBitmap(saved);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photo.setContentDescription("FOTO DEL PRODUCTO");
        } else {
            photo.setImageDrawable(ProductPhotos.placeholder(this));
            photo.setScaleType(ImageView.ScaleType.FIT_XY);
            photo.setContentDescription("SIN FOTO");
        }
        final float radius = dp(14);
        photo.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        photo.setClipToOutline(true);
        photo.setOnClickListener(v -> takeIntakePhoto());
        LinearLayout.LayoutParams photoParams = new LinearLayout.LayoutParams(dp(100), dp(120));
        photoParams.gravity = Gravity.CENTER_HORIZONTAL;
        photoParams.setMargins(0, 0, 0, dp(6));
        content.addView(photo, photoParams);
        Button takePhoto = secondaryButton(hasPhoto ? "Cambiar foto" : "Tomar foto");
        takePhoto.setOnClickListener(v -> takeIntakePhoto());
        content.addView(takePhoto);

        Button save = primaryButton("Guardar y siguiente");
        save.setOnClickListener(v -> {
            captureIntakeFields();
            if (!intakeSavable()) {
                showAlert("Falta nombre o foto",
                        "Para guardar escribe el nombre o toma la foto del producto. Lo demás se puede completar después.");
                return;
            }
            saveIntake();
            showIntakeWaiting();
        });
        content.addView(save);
        Button cancel = secondaryButton("Cancelar");
        cancel.setOnClickListener(v -> cancelIntakeDraft());
        content.addView(cancel);

        setScreen(content);
        intakeNameField = name;
        intakeWeightField = weight;
        scanTarget = this::onIntakeCode;
    }

    /** Copia lo escrito en NOMBRE y PESO al producto a medias. */
    private void captureIntakeFields() {
        if (intake == null) return;
        if (intakeNameField != null) intake.name = upper(intakeNameField.getText().toString().trim());
        if (intakeWeightField != null) intake.weight = intakeWeightField.getText().toString().trim();
    }

    /** Para guardar basta el nombre o la foto; lo demás se edita luego. */
    private boolean intakeSavable() {
        return intake != null && (!intake.name.isEmpty() || ProductPhotos.has(this, intake.id));
    }

    private void saveIntake() {
        IntakeDraft draft = intake;
        if (draft == null) return;
        catalog.saveScanned(new CatalogStore.ScannedItem(draft.id, draft.name, draft.payload, draft.kind,
                draft.weight, ""));
        CatalogBackup.markChanged(this);
        intake = null;
        intakeSaved++;
        toast("Guardado: " + displayName(draft.name));
    }

    /** CANCELAR: se descarta el producto a medias (y su foto) y se vuelve a esperar. */
    private void cancelIntakeDraft() {
        discardIntakeDraft();
        showIntakeWaiting();
    }

    private void discardIntakeDraft() {
        if (intake != null && catalog.findScanned(intake.id) == null) ProductPhotos.delete(this, intake.id);
        intake = null;
    }

    private void closeIntake() {
        discardIntakeDraft();
        intakeSaved = 0;
        showScannedCatalog();
    }

    private void takeIntakePhoto() {
        if (intake == null) return;
        captureIntakeFields();
        photoProductId = intake.id;
        takePhoto(REQUEST_PRODUCT_PHOTO_CAMERA, "PRODUCTO_", "Pictures/Cornucopia/Productos");
    }

    /** Si Android cierra la app mientras la cámara está abierta, el producto a medias no se pierde. */
    private void writeIntakeState(Bundle out) {
        captureIntakeFields();
        out.putInt("intakeSaved", intakeSaved);
        if (intake == null) return;
        out.putStringArray("intake", new String[]{intake.id, intake.payload, intake.kind, intake.name, intake.weight});
    }

    private void restoreIntake(Bundle in) {
        intakeSaved = in.getInt("intakeSaved", 0);
        String[] values = in.getStringArray("intake");
        if (values == null || values.length < 5) return;
        intake = new IntakeDraft(values[0], values[1], values[2]);
        intake.name = values[3];
        intake.weight = values[4];
    }

    private LinearLayout screen(String title) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(32));
        content.setBackgroundColor(Neu.BG);

        TextView heading = new TextView(this);
        heading.setText(upper(title));
        heading.setTextSize(22f);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextColor(Neu.TEXT);
        heading.setGravity(Gravity.CENTER_HORIZONTAL);
        heading.setPadding(0, 0, 0, dp(18));
        content.addView(heading, matchWrap());
        return content;
    }

    private void setScreen(LinearLayout content) {
        // Al salir de un producto, sus campos se quedan guardados.
        flushEditor();
        // Lo escrito en INGRESAR PRODUCTO se conserva si se sale a otra pantalla.
        captureIntakeFields();
        intakeNameField = null;
        intakeWeightField = null;
        scanTarget = null;
        ScrollView scroll = new ScrollView(this) {
            // Antes que el teclado en pantalla: los números del lector no entran al campo con cursor.
            @Override
            public boolean dispatchKeyEventPreIme(android.view.KeyEvent event) {
                if (scannerInput.handle(event)) return true;
                return super.dispatchKeyEventPreIme(event);
            }
        };
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Neu.BG);
        scroll.addView(content, matchWrap());
        NavBar.Tab active = navTab;
        navTab = NavBar.Tab.NONE;
        setContentView(NavBar.wrap(this, scroll, active, this::onNavSelected));
    }

    // ------------------------------------------------------------ banda inferior

    /** Extra para abrir una sección de la banda desde CALIBRACIÓN. */
    static final String EXTRA_NAV = "mx.jorge.cornucopia.NAV";
    /** Botón de la banda que se marca en la siguiente pantalla. */
    private NavBar.Tab navTab = NavBar.Tab.NONE;

    private void onNavSelected(NavBar.Tab tab) {
        switch (tab) {
            case HOME: showHome(); break;
            case BACKUP: showBackup(); break;
            case SCAN: showScanOptions(); break;
            case CALIBRATION: startActivity(new Intent(this, CalibracionActivity.class)); break;
            case TRASH: showTrash(); break;
            default: break;
        }
    }

    private void showScanOptions() {
        dialogBuilder()
                .setTitle("ESCANEAR CÓDIGO")
                .setItems(new String[]{
                        "CON LA CÁMARA",
                        "DESDE UNA IMAGEN DE LA GALERÍA",
                        "VERIFICAR CALIDAD DE UNA ETIQUETA"}, (d, which) -> {
                    if (which == 0) scanBarcode();
                    else if (which == 1) pickImage(REQUEST_IMAGE_ADD);
                    else chooseVerifySource();
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private TextView body(String text) {
        TextView view = new TextView(this);
        view.setText(upper(text));
        view.setTextSize(14f);
        view.setTextColor(Neu.TEXT);
        view.setLineSpacing(0f, 1.15f);
        view.setPadding(0, 0, 0, dp(14));
        return view;
    }

    /**
     * Fila PESO [ ] KG · ~$ [ ] PRECIO. Regresa {peso, precio}.
     */
    private EditText[] addWeightPriceFields(LinearLayout content, String weightValue, String priceValue) {
        EditText weight = addWeightField(content, weightValue);
        LinearLayout row = (LinearLayout) weight.getParent();

        TextView money = new TextView(this);
        money.setText("~$");
        money.setTextSize(14f);
        money.setTextColor(Neu.TEXT);
        money.setTypeface(Typeface.DEFAULT_BOLD);
        money.setGravity(Gravity.CENTER);
        money.setPadding(dp(14), 0, dp(4), 0);
        row.addView(money, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText price = decimalField("Precio", priceValue == null ? "" : priceValue);
        price.setHintTextColor(Neu.HINT);
        price.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) price.setHint("");
            else if (price.getText().toString().trim().isEmpty()) price.setHint("PRECIO");
        });
        price.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(price);
        return new EditText[] {weight, price};
    }

    private EditText addWeightField(LinearLayout content, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setMinimumHeight(dp(52));

        EditText weight = decimalField("Peso", value);
        weight.setHintTextColor(Neu.HINT);
        weight.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) weight.setHint("");
            else if (weight.getText().toString().trim().isEmpty()) weight.setHint("PESO");
        });
        LinearLayout.LayoutParams weightParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        weightParams.setMargins(0, 0, dp(10), 0);
        weight.setLayoutParams(weightParams);
        row.addView(weight);

        TextView kg = new TextView(this);
        kg.setText("KG");
        kg.setTextSize(14f);
        kg.setTextColor(Neu.TEXT);
        kg.setTypeface(Typeface.DEFAULT_BOLD);
        kg.setGravity(Gravity.CENTER);
        kg.setPadding(dp(8), 0, 0, 0);
        row.addView(kg, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams rowParams = matchWrap();
        rowParams.setMargins(0, 0, 0, dp(12));
        content.addView(row, rowParams);
        return weight;
    }

    private EditText numericField(String hint, String value) {
        EditText field = textField(value);
        field.setHint(upper(hint));
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        return field;
    }

    private EditText decimalField(String hint, String value) {
        EditText field = textField(value);
        field.setHint(upper(hint));
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return field;
    }

    private EditText textField(String value) {
        EditText field = new EditText(this);
        field.setText(upper(value));
        field.setAllCaps(true);
        field.setTextSize(16f);
        field.setTextColor(Neu.TEXT);
        field.setHintTextColor(Neu.HINT);
        field.setSingleLine(true);
        field.setBackground(Neu.field(this));
        LinearLayout.LayoutParams params = matchWrap();
        params.setMargins(0, 0, 0, dp(12));
        field.setLayoutParams(params);
        return field;
    }

    private EditText caseSensitiveTextField(String value) {
        EditText field = textField("");
        field.setAllCaps(false);
        field.setText(value == null ? "" : value);
        return field;
    }

    /** Tecla índigo: acción principal. */
    private Button primaryButton(String text) {
        return styledButton(text, true, Color.WHITE);
    }

    /** Tecla de goma oscura. */
    private Button secondaryButton(String text) {
        return styledButton(text, false, Neu.TEXT);
    }

    /** Tecla de goma oscura con letra lavanda (resaltada). */
    private Button accentButton(String text) {
        return styledButton(text, false, Neu.LAVENDER);
    }

    /** Fondo blanco redondeado para mostrar etiquetas y códigos sobre el fondo oscuro. */
    private android.graphics.drawable.Drawable labelBackground() {
        android.graphics.drawable.GradientDrawable white = new android.graphics.drawable.GradientDrawable();
        white.setColor(Color.WHITE);
        white.setCornerRadius(dp(12));
        return white;
    }

    private Button styledButton(String text, boolean accent, int textColor) {
        Button button = new Button(this);
        button.setText(upper(text));
        button.setTextSize(14f);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(textColor);
        button.setBackground(Neu.button(this, accent));
        button.setAllCaps(true);
        button.setMinHeight(dp(62));
        // La sombra la dibuja el fondo; sin la elevación de Material.
        button.setStateListAnimator(null);
        button.setElevation(0);
        LinearLayout.LayoutParams params = matchWrap();
        params.setMargins(0, dp(2), 0, dp(2));
        button.setLayoutParams(params);
        return button;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String requireName(String value) {
        String name = upper(value == null ? "" : value.trim());
        if (name.isEmpty()) {
            showAlert("Falta el nombre", "Escribe el nombre del producto.");
            return null;
        }
        return name;
    }

    private String sanitizeFilename(String value) {
        if (value == null) return "";
        return value.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private void requireSameDigitCount(String value, String original, String label) {
        int expected = digitCount(original);
        if (expected == 0) return;
        int actual = digitCount(value);
        if (actual != expected) {
            throw new IllegalArgumentException(label + " debe conservar " + expected + " cifras; contiene " + actual + ".");
        }
    }

    private int digitCount(String value) {
        int count = 0;
        if (value == null) return count;
        for (int i = 0; i < value.length(); i++) if (Character.isDigit(value.charAt(i))) count++;
        return count;
    }

    private String message(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    private String upper(String value) {
        return value == null ? "" : value.toUpperCase(Locale.ROOT);
    }

    private void showAlert(String title, String message) {
        dialogBuilder()
                .setTitle(upper(title))
                .setMessage(upper(message))
                .setPositiveButton("ACEPTAR", null)
                .show();
    }

    private void toast(String message) {
        Toast.makeText(this, upper(message), Toast.LENGTH_SHORT).show();
    }
}
