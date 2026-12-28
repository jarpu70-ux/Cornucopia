package mx.jorge.cornucopia.reloj;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

/** Dibuja el texto legible con las proporciones observadas en los PNG de Codg. */
final class CodgTextRenderer {
    private static final Typeface TYPEFACE = Typeface.create("sans-serif", Typeface.NORMAL);

    private CodgTextRenderer() {}

    static void draw(Canvas canvas, String value, float centerX, float baseline,
                     float textSize, float cellWidth, boolean antiAlias) {
        Paint paint = new Paint();
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(textSize);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(TYPEFACE);
        paint.setAntiAlias(antiAlias);
        paint.setSubpixelText(antiAlias);
        paint.setDither(false);
        paint.setFakeBoldText(false);

        // Codg conserva una separación fija incluso cuando la fuente tiene
        // cifras proporcionales. Dibujar celda por celda reproduce esa huella
        // sin depender de la versión de la fuente instalada en Android.
        float x = centerX - value.length() * cellWidth / 2f + cellWidth / 2f;
        for (int i = 0; i < value.length(); i++, x += cellWidth) {
            char character = value.charAt(i);
            if (character != ' ') {
                canvas.drawText(String.valueOf(character), x, baseline, paint);
            }
        }
    }
}
