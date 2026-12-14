package fixture

class Locks {
    val anySectionLocked: Boolean = true
    fun isLocked(key: String): Boolean = key.isNotEmpty()
}

class Section(val templateKey: String)

// What names no section is open; a section that can't be found is locked while anything is.
fun deadline(locks: Locks, names: Long?, section: Section?): Boolean = when {
    names == null -> false
    else -> section?.let { locks.isLocked(it.templateKey) } ?: locks.anySectionLocked
}

// A flag that isn't a lock may still default to false.
fun shown(values: Map<String, Boolean>): Boolean = values["shown"] ?: false
