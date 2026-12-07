package mx.jorge.cornucopia;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Pure Java CODE 128 encoder/validator used by both the UI and tests. */
public final class Code128Codec {
    private Code128Codec() {}

    /** Desktop smoke test; ignored by Android. */
    public static void main(String[] args) {
        String[] samples = {
                "2503524008490007320",
                "2503538003200010251",
                "1234567890123456787",
                "2503538003000003229P"
        };
        for (String sample : samples) {
            Encoded encoded = encode(sample);
            if (!sample.equals(decodeAndValidate(encoded.symbols))) {
                throw new AssertionError("CODE 128 round-trip failed: " + sample);
            }
        }
        System.out.println("Code128 core tests passed");
    }

    // Widths of alternating bars and spaces for values 0..106.
    public static final String[] PATTERNS = {
            "212222", "222122", "222221", "121223", "121322", "131222",
            "122213", "122312", "132212", "221213", "221312", "231212",
            "112232", "122132", "122231", "113222", "123122", "123221",
            "223211", "221132", "221231", "213212", "223112", "312131",
            "311222", "321122", "321221", "312212", "322112", "322211",
            "212123", "212321", "232121", "111323", "131123", "131321",
            "112313", "132113", "132311", "211313", "231113", "231311",
            "112133", "112331", "132131", "113123", "113321", "133121",
            "313121", "211331", "231131", "213113", "213311", "213131",
            "311123", "311321", "331121", "312113", "312311", "332111",
            "314111", "221411", "431111", "111224", "111422", "121124",
            "121421", "141122", "141221", "112214", "112412", "122114",
            "122411", "142112", "142211", "241211", "221114", "413111",
            "241112", "134111", "111242", "121142", "121241", "114212",
            "124112", "124211", "411212", "421112", "421211", "212141",
            "214121", "412121", "111143", "111341", "131141", "114113",
            "114311", "411113", "411311", "113141", "114131", "311141",
            "411131", "211412", "211214", "211232", "2331112"
    };

    private static final int CODE_B = 100;
    private static final int CODE_C = 99;
    private static final int START_A = 103;
    private static final int START_B = 104;
    private static final int START_C = 105;
    private static final int STOP = 106;

    public static Encoded encode(String payload) {
        if (payload != null && payload.matches("[0-9]+")) return encodeDigits(payload);
        if (payload == null || payload.isEmpty() || !payload.matches("[ -~]+")) {
            throw new IllegalArgumentException("CODE 128 requiere caracteres ASCII imprimibles.");
        }

        List<Integer> dataCodes = new ArrayList<>();
        int leadingDigits = 0;
        while (leadingDigits < payload.length()
                && Character.isDigit(payload.charAt(leadingDigits))) {
            leadingDigits++;
        }

        int start;
        int index = 0;
        if (leadingDigits >= 4) {
            start = START_C;
            int pairedDigits = leadingDigits - leadingDigits % 2;
            for (; index < pairedDigits; index += 2) {
                dataCodes.add(Integer.parseInt(payload.substring(index, index + 2)));
            }
            if (index < payload.length()) dataCodes.add(CODE_B);
        } else {
            start = START_B;
        }
        for (; index < payload.length(); index++) dataCodes.add(codeB(payload.charAt(index)));
        return finishEncoding(payload, start, dataCodes);
    }

    public static Encoded encodeDigits(String payload) {
        if (payload == null || payload.isEmpty() || !payload.matches("[0-9]+")) {
            throw new IllegalArgumentException("CODE 128 requiere uno o más dígitos.");
        }

        List<Integer> dataCodes = new ArrayList<>();
        int start;

        if (payload.length() % 2 == 1) {
            // Codg's exact layout, confirmed pixel-for-pixel against six real
            // reference PNGs: first digit in Code Set A, then switch to C.
            start = START_A;
            dataCodes.add(codeAB(payload.charAt(0)));
            if (payload.length() > 1) dataCodes.add(CODE_C);
            for (int i = 1; i < payload.length(); i += 2) {
                dataCodes.add(Integer.parseInt(payload.substring(i, i + 2)));
            }
        } else {
            start = START_C;
            for (int i = 0; i < payload.length(); i += 2) {
                dataCodes.add(Integer.parseInt(payload.substring(i, i + 2)));
            }
        }

        return finishEncoding(payload, start, dataCodes);
    }

    /**
     * Armado de las etiquetas "PLU:" (T1): START B, el primer dígito, CODE C y el resto en
     * pares. Igual que [encodeDigits] pero con START B en lugar de START A (mismo valor del
     * dígito; cambian la barra de inicio y el checksum). Requiere una cantidad impar de dígitos.
     */
    public static Encoded encodeStartB(String payload) {
        if (payload == null || !payload.matches("[0-9]+") || payload.length() % 2 != 1) {
            throw new IllegalArgumentException("T1 requiere una cantidad impar de dígitos.");
        }
        List<Integer> dataCodes = new ArrayList<>();
        dataCodes.add(codeAB(payload.charAt(0)));
        if (payload.length() > 1) dataCodes.add(CODE_C);
        for (int i = 1; i < payload.length(); i += 2) {
            dataCodes.add(Integer.parseInt(payload.substring(i, i + 2)));
        }
        return finishEncoding(payload, START_B, dataCodes);
    }

    /**
     * Layout used by the accepted T1.2 label: encode every leading pair in
     * Code Set C, then switch to Code Set B for the final unpaired digit.
     * The separately printed suffix is intentionally not part of payload.
     */
    public static Encoded encodeT12Digits(String payload) {
        if (payload == null || !payload.matches("[0-9]+") || payload.length() % 2 != 1) {
            throw new IllegalArgumentException("T1.2 requiere una cantidad impar de dígitos.");
        }

        List<Integer> dataCodes = new ArrayList<>();
        int pairedDigits = payload.length() - 1;
        for (int i = 0; i < pairedDigits; i += 2) {
            dataCodes.add(Integer.parseInt(payload.substring(i, i + 2)));
        }
        dataCodes.add(CODE_B);
        dataCodes.add(codeB(payload.charAt(payload.length() - 1)));
        return finishEncoding(payload, START_C, dataCodes);
    }

    private static Encoded finishEncoding(String payload, int start, List<Integer> dataCodes) {
        int weighted = start;
        for (int i = 0; i < dataCodes.size(); i++) {
            weighted += dataCodes.get(i) * (i + 1);
        }
        int checksum = weighted % 103;

        List<Integer> symbols = new ArrayList<>();
        symbols.add(start);
        symbols.addAll(dataCodes);
        symbols.add(checksum);
        symbols.add(STOP);

        Encoded encoded = new Encoded(payload, symbols, checksum);
        if (!payload.equals(decodeAndValidate(encoded.symbols))) {
            throw new IllegalStateException("La verificación interna del CODE 128 falló.");
        }
        return encoded;
    }

    public static String decodeAndValidate(List<Integer> symbols) {
        if (symbols == null || symbols.size() < 4 || symbols.get(symbols.size() - 1) != STOP) {
            throw new IllegalArgumentException("Símbolo CODE 128 incompleto.");
        }
        int start = symbols.get(0);
        if (start != START_A && start != START_B && start != START_C) {
            throw new IllegalArgumentException("Inicio CODE 128 no compatible.");
        }
        int checksumIndex = symbols.size() - 2;
        int expected = start;
        for (int i = 1; i < checksumIndex; i++) {
            expected += symbols.get(i) * i;
        }
        expected %= 103;
        if (symbols.get(checksumIndex) != expected) {
            throw new IllegalArgumentException("Checksum CODE 128 incorrecto.");
        }

        int codeSet = start;
        StringBuilder result = new StringBuilder();
        for (int i = 1; i < checksumIndex; i++) {
            int value = symbols.get(i);
            if (codeSet == START_C && value == CODE_B) {
                codeSet = START_B;
            } else if (codeSet != START_C && value == CODE_C) {
                codeSet = START_C;
            } else if (codeSet == START_C) {
                if (value < 0 || value > 99) throw new IllegalArgumentException("Valor inválido en Code Set C.");
                if (value < 10) result.append('0');
                result.append(value);
            } else if (codeSet == START_B) {
                if (value < 0 || value > 95) throw new IllegalArgumentException("Valor inválido en Code Set B.");
                result.append((char) (value + 32));
            } else {
                if (value < 0 || value > 63) throw new IllegalArgumentException("Valor inválido en Code Set A.");
                result.append((char) (value + 32));
            }
        }
        return result.toString();
    }

    private static int codeAB(char digit) {
        return digit - '0' + 16;
    }

    private static int codeB(char value) {
        if (value < 32 || value > 127) {
            throw new IllegalArgumentException("Carácter no compatible con Code Set B.");
        }
        return value - 32;
    }

    public static final class Encoded {
        public final String payload;
        public final List<Integer> symbols;
        public final int checksum;

        private Encoded(String payload, List<Integer> symbols, int checksum) {
            this.payload = payload;
            this.symbols = Collections.unmodifiableList(new ArrayList<>(symbols));
            this.checksum = checksum;
        }
    }
}
