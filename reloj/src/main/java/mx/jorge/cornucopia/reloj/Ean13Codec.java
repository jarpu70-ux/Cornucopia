package mx.jorge.cornucopia.reloj;

public final class Ean13Codec {
    static final String[] LEFT_ODD = {
            "0001101", "0011001", "0010011", "0111101", "0100011",
            "0110001", "0101111", "0111011", "0110111", "0001011"
    };
    static final String[] LEFT_EVEN = {
            "0100111", "0110011", "0011011", "0100001", "0011101",
            "0111001", "0000101", "0010001", "0001001", "0010111"
    };
    static final String[] RIGHT = {
            "1110010", "1100110", "1101100", "1000010", "1011100",
            "1001110", "1010000", "1000100", "1001000", "1110100"
    };
    private static final String[] PARITY = {
            "OOOOOO", "OOEOEE", "OOEEOE", "OOEEEO", "OEOOEE",
            "OEEOOE", "OEEEOO", "OEOEOE", "OEOEEO", "OEEOEO"
    };

    private Ean13Codec() {}

    public static String appendCheckDigit(String twelveDigits) {
        if (twelveDigits == null || !twelveDigits.matches("[0-9]{12}")) {
            throw new IllegalArgumentException("El EAN-13 requiere 12 cifras antes del dígito verificador.");
        }
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            int digit = twelveDigits.charAt(i) - '0';
            sum += (i % 2 == 0) ? digit : digit * 3;
        }
        return twelveDigits + ((10 - sum % 10) % 10);
    }

    public static void validate(String value) {
        if (value == null || !value.matches("[0-9]{13}")) {
            throw new IllegalArgumentException("El código debe contener exactamente 13 cifras.");
        }
        String expected = appendCheckDigit(value.substring(0, 12));
        if (!expected.equals(value)) {
            throw new IllegalArgumentException("El dígito verificador del EAN-13 no es válido.");
        }
    }

    public static String encode(String value) {
        validate(value);
        int first = value.charAt(0) - '0';
        StringBuilder bits = new StringBuilder(95);
        bits.append("101");
        String parity = PARITY[first];
        for (int i = 1; i <= 6; i++) {
            int digit = value.charAt(i) - '0';
            bits.append(parity.charAt(i - 1) == 'O' ? LEFT_ODD[digit] : LEFT_EVEN[digit]);
        }
        bits.append("01010");
        for (int i = 7; i <= 12; i++) bits.append(RIGHT[value.charAt(i) - '0']);
        bits.append("101");
        return bits.toString();
    }
}
