package mx.jorge.cornucopia.reloj;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import java.util.EnumMap;
import java.util.Map;

/** Renderiza los formatos detectados por el escáner conservando su simbología. */
public final class ZxingBarcodeRenderer {
    private static final int CANVAS_HEIGHT = 211;
    private static final int BAR_TOP = 32;
    private static final int BAR_HEIGHT = 120;
    private static final float TEXT_SIZE = 26f;
    private static final float TEXT_CELL_WIDTH = 15f;
    private static final float TEXT_BASELINE = 174f;

    private ZxingBarcodeRenderer() {}

    public static Bitmap render(BarcodeKind kind, String payload) throws Exception {
        return render(kind, payload, null);
    }

    /** @param text texto bajo las barras (T1.2 lleva el sufijo fuera de las barras); null = el de las barras. */
    public static Bitmap render(BarcodeKind kind, String payload, String text) throws Exception {
        BarcodeFormat format;
        int width;
        switch (kind) {
            case EAN8: format = BarcodeFormat.EAN_8; width = 500; break;
            case UPCA: format = BarcodeFormat.UPC_A; width = 634; break;
            case UPCE: format = BarcodeFormat.UPC_E; width = 430; break;
            case CODE128: format = BarcodeFormat.CODE_128; width = 1000; break;
            default: throw new IllegalArgumentException("Formato no compatible con este renderizador.");
        }

        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, 0);
        BitMatrix matrix = new MultiFormatWriter().encode(payload, format, width, BAR_HEIGHT, hints);
        Bitmap bitmap = Bitmap.createBitmap(width, CANVAS_HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);

        Paint bars = new Paint();
        bars.setColor(Color.BLACK);
        bars.setStyle(Paint.Style.FILL);
        bars.setAntiAlias(false);
        for (int x = 0; x < matrix.getWidth(); x++) {
            if (matrix.get(x, 0)) canvas.drawRect(x, BAR_TOP, x + 1, BAR_TOP + BAR_HEIGHT, bars);
        }

        CodgTextRenderer.draw(canvas, text != null ? text : formatText(kind, payload), width / 2f, TEXT_BASELINE,
                TEXT_SIZE, TEXT_CELL_WIDTH, true);
        return bitmap;
    }

    private static String formatText(BarcodeKind kind, String value) {
        if (kind == BarcodeKind.EAN8 && value.length() == 8) {
            return value.substring(0, 4) + " " + value.substring(4);
        }
        if (kind == BarcodeKind.UPCA && value.length() == 12) {
            return value.substring(0, 1) + " " + value.substring(1, 6) + " "
                    + value.substring(6, 11) + " " + value.substring(11);
        }
        if (kind == BarcodeKind.UPCE && value.length() == 8) {
            return value.substring(0, 1) + " " + value.substring(1, 7) + " " + value.substring(7);
        }
        return value;
    }
}
