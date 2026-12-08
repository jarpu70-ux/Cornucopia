package mx.jorge.cornucopia

/**
 * Búsqueda general (lupa de la pantalla principal) en T1, T1.2, T1.3, T2, T3 y el Catálogo.
 *
 * Un producto coincide si todas las palabras escritas aparecen en su nombre o en los números
 * de sus campos: los editables (código, precio, peso…) y los que calcula la app (verificador,
 * importe y código completo). Sin importar acentos ni mayúsculas. Primero salen los que
 * coinciden por nombre.
 */
object GlobalSearch {
    class Hit(
        @JvmField val section: String,
        @JvmField val id: String,
        @JvmField val name: String,
        /** Precio registrado (solo Catálogo); vacío si no tiene. */
        @JvmField val price: String,
        @JvmField val byName: Boolean,
    ) {
        /** "PYMAM / T1.2" (Catálogo con precio: "NUEZ / CATÁLOGO · ~$23.50"). */
        val label: String
            get() {
                val shown = name.trim().uppercase().ifEmpty { "SIN NOMBRE" }
                val money = if (price.isNotBlank()) " · ~\$" + price.trim() else ""
                return "$shown / $section$money"
            }
    }

    @JvmStatic
    fun find(store: CatalogStore, query: String?): List<Hit> {
        if (Search.normalize(query).isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        fun add(section: String, id: String, name: String, price: String, vararg fields: String?) {
            if (!Search.matchesText(query, name, *fields)) return
            hits.add(Hit(section, id, name, price, Search.matchesText(query, name)))
        }
        for (p in store.t1) {
            val full = runCatching { FormulaEngine.calculateT1(p.code, p.price, p.weight) }.getOrNull()
            add("T1", p.id, p.name, "", p.code, p.price, p.weight, full, full?.takeLast(1))
        }
        for (p in store.t12) {
            val r = runCatching { FormulaEngine.calculateT12(p.first, p.second, p.third, p.measure, p.suffix) }.getOrNull()
            add("T1.2", p.id, p.name, "", p.first, p.second, p.third, p.measure, p.suffix,
                r?.verifier, r?.finalCode, r?.barcodePayload)
        }
        for (p in store.t13) {
            val full = runCatching { FormulaEngine.calculateT13(p.code, p.price, p.weight) }.getOrNull()
            add("T1.3", p.id, p.name, "", p.code, p.price, p.weight, full, full?.takeLast(1))
        }
        for (p in store.t2) {
            val r = runCatching { FormulaEngine.calculateT2(p.quantity, p.unitPrice, p.productCode) }.getOrNull()
            add("T2", p.id, p.name, "", p.productCode, p.quantity, p.unitPrice,
                r?.amountDigits, r?.product?.toPlainString(), r?.finalCode)
        }
        for (p in store.t3) {
            val r = runCatching { FormulaEngine.calculateT3(p.code, p.price, p.weight) }.getOrNull()
            add("T3", p.id, p.name, "", p.code, p.price, p.weight,
                r?.amountDigits, r?.amount?.toPlainString(), r?.finalCode)
        }
        for (p in store.scanned) {
            add("CATÁLOGO", p.id, p.name, p.price, p.payload, p.weight, p.price)
        }
        // Primero los que coinciden por nombre; dentro de cada grupo, el orden de las secciones.
        return hits.sortedBy { if (it.byName) 0 else 1 }
    }
}
