package mx.jorge.cornucopia;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Convierte cada tipo de código de COD en lo que necesita la impresión directa:
 * anchos de módulos, texto inferior y medidas en mm.
 *
 * Medidas (las mismas que COD/Codg):
 * - CODE 128 (T1, T1.2 y escaneados): 47 mm × 6 mm, la combinación validada con el lector.
 * - EAN-13: 38 mm × 8 mm.
 * - EAN-8, UPC-A y UPC-E: mismo ancho de módulo que EAN-13 (0.4 mm) y 8 mm de alto.
 */
public final class DirectLabels {
    public static final double CODE128_LENGTH_MM = 47.0;
    public static final double CODE128_HEIGHT_MM = 6.0;
    public static final double EAN13_LENGTH_MM = 38.0;
    public static final double EAN_HEIGHT_MM = 8.0;
    private static final double EAN_MODULE_MM = EAN13_LENGTH_MM / 95.0;

    private DirectLabels() {}

    public static final class Spec {
        public final List<Integer> widths;
        public final String text;
        public final double lengthMm;
        public final double heightMm;
        /** CODE 128: usa la receta validada en Calibración (D1 con barras engrosadas). */
        public final boolean code128;

        Spec(List<Integer> widths, String text, double lengthMm, double heightMm, boolean code128) {
            this.widths = widths;
            this.text = text;
            this.lengthMm = lengthMm;
            this.heightMm = heightMm;
            this.code128 = code128;
        }
    }

    /**
     * @param payload contenido de las barras
     * @param displayCode texto visible (en T1.2 incluye el sufijo fuera de las barras)
     * @param t12 true para el formato T1.2 (Start C + cambio a Code Set B)
     */
    public static Spec forBarcode(String payload, String displayCode, BarcodeKind kind, boolean t12)
            throws Exception {
        return forBarcode(payload, displayCode, kind, t12, false);
    }

    /**
     * @param original true = mismas barras que la etiqueta original de T3: Start C, pares,
     *                 Code B y el último dígito (patrón de Code128Codec.encodeT12Digits).
     */
    public static Spec forBarcode(String payload, String displayCode, BarcodeKind kind, boolean t12,
                                  boolean original) throws Exception {
        return forBarcode(payload, displayCode, kind, t12, original, false);
    }

    /** @param startB true = armado de T1 (etiquetas "PLU:"): START B, 1 dígito, CODE C, pares. */
    public static Spec forBarcode(String payload, String displayCode, BarcodeKind kind, boolean t12,
                                  boolean original, boolean startB) throws Exception {
        switch (kind) {
            case CODE128: {
                // T1.2 se imprime con el CODE 128 normal (el de Calibración): el lector entrega
                // los mismos dígitos, pero el patrón T1.2 tiene muchas más barras de 1 módulo
                // (20 contra 13 en 2503524009690011701) y sale más frágil en la D110_M.
                // El PNG y la impresión con NIIMBOT siguen usando el patrón T1.2 original.
                Code128Codec.Encoded encoded = original
                        ? Code128Codec.encodeT12Digits(payload)
                        : startB ? Code128Codec.encodeStartB(payload)
                        : Code128Codec.encode(payload);
                String verified = Code128Codec.decodeAndValidate(encoded.symbols);
                if (!payload.equals(verified)) {
                    throw new IllegalStateException("El contenido verificado no coincide.");
                }
                List<Integer> widths = new ArrayList<>();
                for (int symbol : encoded.symbols) {
                    String pattern = Code128Codec.PATTERNS[symbol];
                    for (int i = 0; i < pattern.length(); i++) widths.add(pattern.charAt(i) - '0');
                }
                String text = displayCode == null || displayCode.isEmpty() ? payload : displayCode;
                return new Spec(widths, text, CODE128_LENGTH_MM, CODE128_HEIGHT_MM, true);
            }
            case EAN13: {
                Ean13Codec.validate(payload);
                List<Integer> widths = runs(Ean13Codec.encode(payload));
                String text = payload.substring(0, 1) + " " + payload.substring(1, 7) + " " + payload.substring(7);
                return new Spec(widths, text, EAN13_LENGTH_MM, EAN_HEIGHT_MM, false);
            }
            case EAN8:
            case UPCA:
            case UPCE: {
                BarcodeFormat format = kind == BarcodeKind.EAN8 ? BarcodeFormat.EAN_8
                        : kind == BarcodeKind.UPCA ? BarcodeFormat.UPC_A : BarcodeFormat.UPC_E;
                Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
                hints.put(EncodeHintType.MARGIN, 0);
                BitMatrix matrix = new MultiFormatWriter().encode(payload, format, 1, 1, hints);
                StringBuilder bits = new StringBuilder();
                for (int x = 0; x < matrix.getWidth(); x++) bits.append(matrix.get(x, 0) ? '1' : '0');
                List<Integer> widths = runs(bits.toString());
                int modules = 0;
                for (int w : widths) modules += w;
                return new Spec(widths, formatText(kind, payload), modules * EAN_MODULE_MM, EAN_HEIGHT_MM, false);
            }
            default:
                throw new IllegalArgumentException("Formato no compatible con la impresión directa.");
        }
    }

    /** "1110100…" → anchos alternados empezando por barra; se ignoran blancos iniciales y finales. */
    private static List<Integer> runs(String bits) {
        int start = bits.indexOf('1');
        int end = bits.lastIndexOf('1');
        if (start < 0) throw new IllegalArgumentException("El código no tiene barras.");
        List<Integer> widths = new ArrayList<>();
        char current = '1';
        int count = 0;
        for (int i = start; i <= end; i++) {
            char c = bits.charAt(i) == '1' ? '1' : '0';
            if (c == current) {
                count++;
            } else {
                widths.add(count);
                current = c;
                count = 1;
            }
        }
        widths.add(count);
        return widths;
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
