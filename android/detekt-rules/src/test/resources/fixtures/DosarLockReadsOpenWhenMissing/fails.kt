package fixture

class Locks {
    fun isLocked(key: String): Boolean = key.isNotEmpty()
    fun isSensitive(key: String, template: String?): Boolean = template == null || key.isEmpty()
}

class Section(val templateKey: String)

// A section that can't be found reads as open.
fun deadline(locks: Locks, section: Section?): Boolean = section?.let { locks.isLocked(it.templateKey) } ?: false

fun route(locks: Locks, section: Section?): Boolean =
    section?.let { locks.isSensitive(it.templateKey, null) } ?: false
