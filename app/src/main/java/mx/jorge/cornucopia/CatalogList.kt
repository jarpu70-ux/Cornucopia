package mx.jorge.cornucopia

/** Lista del Catálogo para el widget: mismo orden y misma búsqueda que en la app. */
object CatalogList {

    /** Peso de menor a mayor; los que no tienen peso van al principio (con guion). */
    @JvmStatic
    fun sortedByWeight(items: List<CatalogStore.ScannedItem>): List<CatalogStore.ScannedItem> =
        items.withIndex().sortedWith(compareBy<IndexedValue<CatalogStore.ScannedItem>> {
            if (Search.parseNumber(it.value.weight) == null) 0 else 1
        }.thenBy { Search.parseNumber(it.value.weight) ?: 0.0 }.thenBy { it.index }).map { it.value }

    /**
     * Vacía: todos. Número: los que pesan ± 20 (el más cercano primero) y además los que
     * tienen ese número en el nombre. Texto: nombre o código con todas las palabras.
     */
    @JvmStatic
    fun search(items: List<CatalogStore.ScannedItem>, query: String): List<CatalogStore.ScannedItem> {
        if (Search.normalize(query).isEmpty()) return sortedByWeight(items)
        val numeric = Search.parseNumber(query) != null
        val byWeight = ArrayList<CatalogStore.ScannedItem>()
        val byName = ArrayList<CatalogStore.ScannedItem>()
        for (item in items) {
            if (numeric && Search.weightDiff(query, item.weight) != null) byWeight.add(item)
            else if (Search.matchesText(query, item.name, item.payload)) byName.add(item)
        }
        byWeight.sortBy { Math.abs(Search.weightDiff(query, it.weight) ?: 0.0) }
        return byWeight + byName
    }

    @JvmStatic
    fun name(item: CatalogStore.ScannedItem): String = item.name.trim().ifEmpty { "SIN NOMBRE" }

    /** "0.27 KG · ~$41.90", "-" si no tiene peso. */
    @JvmStatic
    fun details(item: CatalogStore.ScannedItem): String {
        val weight = if (item.weight.trim().isEmpty()) "-" else item.weight.trim() + " KG"
        return if (item.price.trim().isEmpty()) weight else "$weight · ~$" + item.price.trim()
    }
}
