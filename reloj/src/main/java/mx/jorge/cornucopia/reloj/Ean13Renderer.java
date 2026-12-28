package mx.jorge.cornucopia.reloj;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

public final class Ean13Renderer {
    // La medición directa dentro de NIIMBOT confirmó que Codg conserva una
    // relación 570:120 en las barras: 38 mm de largo por 8 mm de alto.
    static final int CANVAS_WIDTH = 634;
    static final int CANVAS_HEIGHT = 211;
    static final int MODULE_WIDTH = 6;
    static final int BAR_TOP = 32;
    static final int BAR_HEIGHT = 120;
    // El tamaño anterior daba aproximadamente 1.2 mm al escalar las barras a
    // 8 mm. Con 21 px la altura visible queda alrededor de 0.9-1.0 mm.
    static final float TEXT_SIZE = 21f;
    static final float TEXT_CELL_WIDTH = 16f;
    static final float TEXT_BASELINE = 174f;

    private Ean13Renderer() {}

    public static Bitmap render(String value) {
        String bits = Ean13Codec.encode(value);
        int symbolWidth = bits.length() * MODULE_WIDTH;
        float startX = (CANVAS_WIDTH - symbolWidth) / 2f;

        Bitmap bitmap = Bitmap.createBitmap(CANVAS_WIDTH, CANVAS_HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);

        Paint bars = new Paint();
        bars.setColor(Color.BLACK);
        bars.setStyle(Paint.Style.FILL);
        bars.setAntiAlias(false);
        for (int i = 0; i < bits.length(); i++) {
            if (bits.charAt(i) != '1') continue;
            float left = startX + i * MODULE_WIDTH;
            canvas.drawRect(left, BAR_TOP, left + MODULE_WIDTH, BAR_TOP + BAR_HEIGHT, bars);
        }

        String display = value.substring(0, 1) + " "
                + value.substring(1, 7) + " " + value.substring(7);
        CodgTextRenderer.draw(canvas, display, CANVAS_WIDTH / 2f, TEXT_BASELINE,
                TEXT_SIZE, TEXT_CELL_WIDTH, true);
        return bitmap;
    }
}
