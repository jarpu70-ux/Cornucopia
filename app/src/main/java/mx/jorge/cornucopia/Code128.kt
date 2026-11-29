package mx.jorge.cornucopia

/**
 * CODE 128 solo numérico, con la misma disposición que COD/Codg:
 * - cantidad impar de dígitos: Start A + primer dígito + cambio a Code Set C;
 * - cantidad par: Start C.
 */
object Code128 {

    // Anchos de barras y espacios alternados para los valores 0..106.
    private val PATTERNS = arrayOf(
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
    )

    private const val CODE_C = 99
    private const val START_A = 103
    private const val START_C = 105
    private const val STOP = 106

    fun symbols(payload: String): List<Int> {
        require(payload.isNotEmpty() && payload.all { it in '0'..'9' }) {
            "El código debe tener solo dígitos."
        }
        val data = ArrayList<Int>()
        val start: Int
        if (payload.length % 2 == 1) {
            start = START_A
            data.add(payload[0] - '0' + 16)
            if (payload.length > 1) data.add(CODE_C)
            var i = 1
            while (i < payload.length) {
                data.add(payload.substring(i, i + 2).toInt()); i += 2
            }
        } else {
            start = START_C
            var i = 0
            while (i < payload.length) {
                data.add(payload.substring(i, i + 2).toInt()); i += 2
            }
        }
        var weighted = start
        data.forEachIndexed { index, value -> weighted += value * (index + 1) }
        return listOf(start) + data + listOf(weighted % 103, STOP)
    }

    /** Anchos en módulos, alternando barra, espacio, barra… empezando por barra. */
    fun moduleWidths(payload: String): List<Int> {
        val widths = ArrayList<Int>()
        for (symbol in symbols(payload)) {
            for (c in PATTERNS[symbol]) widths.add(c - '0')
        }
        return widths
    }
}
