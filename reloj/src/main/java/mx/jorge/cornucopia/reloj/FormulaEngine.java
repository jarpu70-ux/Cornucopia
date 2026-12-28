package mx.jorge.cornucopia.reloj;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/** Fórmulas autónomas de T1, T1.2 y T2; no requieren Excel. */
public final class FormulaEngine {
    private static final int[] FIVE_PLUS = {0, 5, 1, 6, 2, 7, 3, 8, 4, 9};
    private static final int[] TWO_MINUS = {0, 2, 4, 6, 8, 9, 1, 3, 5, 7};
    private static final int[] FIVE_MINUS = {0, 5, 9, 4, 8, 3, 7, 2, 6, 1};

    private FormulaEngine() {}

    /**
     * T3: código de 8 dígitos + importe de 6 posiciones + verificador GS1 = 15 dígitos.
     * Importe = precio × peso redondeado a centésimas (milésima 5 o más sube la centésima),
     * escrito como millares·centenas·decenas·unidades·décimas·centésimas con ceros a la
     * izquierda: 23.4457 → 23.45 → 002345.
     */
    public static T3Result calculateT3(String code, String price, String weight) {
        String c = code == null ? "" : code.trim();
        validateDigits(c, 8, "Código");
        BigDecimal priceNumber = parsePositiveNumber(price == null ? null : price.trim(), "Precio");
        BigDecimal weightNumber = parsePositiveNumber(weight == null ? null : weight.trim(), "Peso");
        BigDecimal product = priceNumber.multiply(weightNumber).setScale(2, RoundingMode.HALF_UP);
        int cents;
        try {
            cents = product.movePointRight(2).intValueExact();
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("Precio × peso no cabe en seis posiciones (máximo 9999.99).");
        }
        if (cents < 0 || cents > 999999) {
            throw new IllegalArgumentException("Precio × peso no cabe en seis posiciones (máximo 9999.99).");
        }
        String amountDigits = String.format(Locale.US, "%06d", cents);
        String base = c + amountDigits;
        return new T3Result(product, amountDigits, base + gs1CheckDigit(base));
    }

    /** Verificador GS1 módulo 10 (pesos 3,1 empezando por la derecha). */
    public static int gs1CheckDigit(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int d = digits.charAt(digits.length() - 1 - i) - '0';
            sum += d * (i % 2 == 0 ? 3 : 1);
        }
        return (10 - sum % 10) % 10;
    }

    public static String calculateT1(String code, String price, String weight) {
        validateDigits(code, 7, "Código");
        validateDigits(price, 6, "Precio");
        validateDigits(weight, 5, "Peso");
        String base = code + price + weight;
        int total = 0;
        for (int i = 0; i < base.length(); i++) {
            int digit = base.charAt(i) - '0';
            total += (i % 2 == 0) ? digit * 3 : digit;
        }
        return base + ((10 - total % 10) % 10);
    }

    /**
     * T1.3: mismos campos que T1 (código 7, precio 6, peso 5 = 18 dígitos) con el
     * verificador GS1 módulo 10 de las etiquetas reales: de izquierda a derecha ×1, ×3, ×1…
     * (equivale a ×3, ×1 desde la derecha). Ej.: 250353800300000750 → 7.
     */
    public static String calculateT13(String code, String price, String weight) {
        validateDigits(code, 7, "Código");
        validateDigits(price, 6, "Precio");
        validateDigits(weight, 5, "Peso");
        String base = code + price + weight;
        return base + gs1CheckDigit(base);
    }

    public static T12Result calculateT12(String first, String second, String third,
                                         String measure, String suffix) {
        validateDigits(first, 7, "Primer campo");
        validateDigits(second, 5, "Segundo campo");
        validateDigits(third, 1, "Tercer campo");
        validateDigits(measure, 5, "Cuarto campo");
        if (suffix == null || !suffix.matches("[A-Za-z0-9]")) {
            throw new IllegalArgumentException("Sufijo debe contener exactamente una letra o un dígito.");
        }
        int verifier = calculateFiveDigitPriceCheck(measure);
        String barcodePayload = first + second + third + measure + verifier;
        return new T12Result(String.valueOf(verifier), barcodePayload, barcodePayload + suffix);
    }

    /** Dígito verificador GS1 para un campo de precio o peso de cinco cifras. */
    public static int calculateFiveDigitPriceCheck(String value) {
        validateDigits(value, 5, "Campo de precio o peso");
        int total = 0;
        for (int i = 0; i < value.length(); i++) {
            int digit = value.charAt(i) - '0';
            if (i == 0 || i == 3) total += FIVE_PLUS[digit];
            else if (i == 1 || i == 4) total += TWO_MINUS[digit];
            else total += FIVE_MINUS[digit];
        }
        int complement = (10 - total % 10) % 10;
        for (int digit = 0; digit < FIVE_MINUS.length; digit++) {
            if (FIVE_MINUS[digit] == complement) return digit;
        }
        throw new IllegalStateException("No se pudo calcular el verificador de cinco cifras.");
    }

    public static T2Result calculateT2(String quantity, String unitPrice, String productCode) {
        validateDigits(productCode, 7, "Primer campo");
        BigDecimal quantityNumber = parsePositiveNumber(quantity, "Segundo campo");
        validateDecimalDigitCount(unitPrice, 1, 4, "Tercer campo");
        BigDecimal priceNumber = parsePositiveNumber(unitPrice, "Tercer campo");
        BigDecimal product = quantityNumber.multiply(priceNumber).setScale(2, RoundingMode.HALF_UP);
        int cents;
        try {
            cents = product.movePointRight(2).intValueExact();
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("El resultado no cabe en cinco cifras.");
        }
        if (cents < 0 || cents > 99999) {
            throw new IllegalArgumentException("El resultado debe estar entre 00000 y 99999.");
        }
        String amountDigits = String.format(Locale.US, "%05d", cents);
        String base = productCode + amountDigits;
        return new T2Result(product, amountDigits, Ean13Codec.appendCheckDigit(base));
    }

    private static BigDecimal parsePositiveNumber(String value, String label) {
        if (value == null || !value.matches("[0-9]+(?:[.,][0-9]+)?")) {
            throw new IllegalArgumentException(label + " debe ser un número válido.");
        }
        try {
            BigDecimal number = new BigDecimal(value.replace(',', '.'));
            if (number.signum() < 0) throw new NumberFormatException();
            return number;
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException(label + " debe ser un número válido.");
        }
    }

    private static void validateDigits(String value, int length, String label) {
        if (value == null || !value.matches("[0-9]{" + length + "}")) {
            throw new IllegalArgumentException(label + " debe contener exactamente " + length + " dígitos.");
        }
    }

    private static void validateDecimalDigitCount(String value, int minimum, int maximum, String label) {
        if (value == null) {
            throw new IllegalArgumentException(label + " debe contener de " + minimum + " a " + maximum
                    + " dígitos sin contar el punto decimal.");
        }
        String digits = value.replace(".", "").replace(",", "");
        if (digits.length() < minimum || digits.length() > maximum || !digits.matches("[0-9]+")) {
            throw new IllegalArgumentException(label + " debe contener de " + minimum + " a " + maximum
                    + " dígitos sin contar el punto decimal.");
        }
    }

    public static final class T3Result {
        public final BigDecimal amount;
        public final String amountDigits;
        public final String finalCode;

        T3Result(BigDecimal amount, String amountDigits, String finalCode) {
            this.amount = amount;
            this.amountDigits = amountDigits;
            this.finalCode = finalCode;
        }
    }

    public static final class T2Result {
        public final BigDecimal product;
        public final String amountDigits;
        public final String finalCode;

        T2Result(BigDecimal product, String amountDigits, String finalCode) {
            this.product = product;
            this.amountDigits = amountDigits;
            this.finalCode = finalCode;
        }
    }

    public static final class T12Result {
        public final String verifier;
        public final String barcodePayload;
        public final String finalCode;

        T12Result(String verifier, String barcodePayload, String finalCode) {
            this.verifier = verifier;
            this.barcodePayload = barcodePayload;
            this.finalCode = finalCode;
        }
    }
}
