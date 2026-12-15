package com.contour.eq.data

/** Ordering, filtering and searching of the profile list (pure logic, unit-tested). */
object Library {
    const val ALL = "all"
    const val FAVORITES = "fav"
    const val CUSTOM = "custom"
    const val BUILT_IN = "builtin"
    const val AUTOEQ = "autoeq"
    const val FOLDER_PREFIX = "folder:"

    fun isAutoEq(p: EqProfile) = p.name.startsWith("AutoEQ")

    /** Custom order first (as dragged), then everything else in its usual order. */
    fun ordered(all: List<EqProfile>, order: List<String>): List<EqProfile> {
        val pos = order.withIndex().associate { it.value to it.index }
        return all.withIndex().sortedWith(compareBy({ pos[it.value.id] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
    }

    fun filter(
        list: List<EqProfile>, query: String, filter: String,
        favorites: Set<String>, folders: Map<String, String>,
    ): List<EqProfile> {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        return list.filter { p ->
            val keep = when {
                filter == FAVORITES -> p.id in favorites
                filter == CUSTOM -> !p.builtIn
                filter == BUILT_IN -> p.builtIn
                filter == AUTOEQ -> isAutoEq(p)
                filter.startsWith(FOLDER_PREFIX) -> folders[p.id] == filter.removePrefix(FOLDER_PREFIX)
                else -> true
            }
            keep && words.all { w -> p.name.lowercase().contains(w) || (folders[p.id]?.lowercase()?.contains(w) == true) }
        }
    }

    /** Moves [id] to where [targetId] is, returning the full new order. */
    fun move(currentOrder: List<String>, id: String, targetId: String): List<String> {
        val m = currentOrder.toMutableList()
        val from = m.indexOf(id); val to = m.indexOf(targetId)
        if (from < 0 || to < 0 || from == to) return currentOrder
        m.add(to, m.removeAt(from))
        return m
    }

    fun folderNames(folders: Map<String, String>): List<String> = folders.values.distinct().sorted()
}
