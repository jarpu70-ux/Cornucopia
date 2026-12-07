package mx.jorge.cornucopia;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

public final class BarcodeRenderer {
    // Geometry copied from the Codg reference PNG. Keeping every barcode
    // module on an integer pixel boundary prevents thin bars from merging.
    static final int MIN_CANVAS_WIDTH = 1000;
    static final int QUIET_ZONE = 32;
    static final int CANVAS_HEIGHT = 211;
    static final int MODULE_WIDTH = 6;
    static final int BAR_TOP = 32;
    static final int BAR_HEIGHT = 120;
    // Codg usa cifras de 18-19 px de alto dentro de celdas de 15 px.
    static final float TEXT_SIZE = 26f;
    static final float TEXT_CELL_WIDTH = 15f;
    static final float TEXT_BASELINE = 174f;

    private BarcodeRenderer() {}

    public static Bitmap render(String payload) {
        return renderEncoded(Code128Codec.encode(payload), payload);
    }

    /** T1: armado de las etiquetas "PLU:" (START B). */
    public static Bitmap renderStartB(String payload) {
        return renderEncoded(Code128Codec.encodeStartB(payload), payload);
    }

    public static Bitmap renderT12(String barcodePayload, String displayText) {
        return renderEncoded(Code128Codec.encodeT12Digits(barcodePayload), displayText);
    }

    private static Bitmap renderEncoded(Code128Codec.Encoded encoded, String displayText) {
        int symbolModules = 0;
        for (int value : encoded.symbols) {
            String pattern = Code128Codec.PATTERNS[value];
            for (int i = 0; i < pattern.length(); i++) symbolModules += pattern.charAt(i) - '0';
        }

        int symbolWidth = symbolModules * MODULE_WIDTH;
        int canvasWidth = Math.max(MIN_CANVAS_WIDTH, symbolWidth + QUIET_ZONE * 2);

        Bitmap bitmap = Bitmap.createBitmap(canvasWidth, CANVAS_HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);

        Paint bars = new Paint();
        bars.setColor(Color.BLACK);
        bars.setStyle(Paint.Style.FILL);
        bars.setAntiAlias(false);

        // A 19-digit T1 symbol occupies 156 modules: 936 px. Centering leaves
        // the same 32 px quiet area on each side as Codg's 1000 px reference.
        float x = (canvasWidth - symbolWidth) / 2f;
        for (int value : encoded.symbols) {
            String pattern = Code128Codec.PATTERNS[value];
            boolean drawBar = true;
            for (int i = 0; i < pattern.length(); i++) {
                int segment = (pattern.charAt(i) - '0') * MODULE_WIDTH;
                if (drawBar) canvas.drawRect(x, BAR_TOP, x + segment, BAR_TOP + BAR_HEIGHT, bars);
                x += segment;
                drawBar = !drawBar;
            }
        }

        CodgTextRenderer.draw(canvas, displayText, canvasWidth / 2f, TEXT_BASELINE,
                TEXT_SIZE, TEXT_CELL_WIDTH, true);
        return bitmap;
    }
}
