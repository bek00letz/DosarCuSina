package com.ar.dosarcusina.ui.shell

import java.util.UUID

/**
 * Where the person is in the shell, written down so it comes back when Android closes the app in
 * the background and the person returns to it: the tab showing, each tab's pushed screens, the
 * shell's sheet, a route still waiting to be opened ([AppNavigator.pendingRoute]) and a backup another
 * app opened, still waiting for „Pune înapoi o copie” ([AppNavigator.pendingBackup]).
 *
 * Every route is kept as its `dosarcusina://` link ([DeepLink]), the one written form of a route; a
 * sheet a route opens is kept as that route's link ([ShellRouting.plan] gives it back), and only the
 * sheets no route opens (adding a section or a document) have words of their own here. What can't
 * be read back (a link a newer build wrote, an id that isn't one) is left out, never guessed.
 */
data class ShellPlaces(
    val tab: AppTab = AppTab.DOSAR,
    val stacks: Map<AppTab, List<AppRoute>> = emptyMap(),
    val sheet: ShellSheet? = null,
    val waitingRoute: AppRoute? = null,
    /** A backup another app opened, still waiting for „Pune înapoi o copie” ([AppNavigator.pendingBackup]). */
    val waitingBackup: String? = null,
) {
    /** [tab]'s pushed screens, none when it has none. */
    fun stack(tab: AppTab): List<AppRoute> = stacks[tab].orEmpty()

    /** The places as lines of text, which Android keeps with the activity's saved state. */
    val lines: List<String>
        get() = buildList {
            add("$TAB ${tab.name}")
            AppTab.entries.forEach { tab -> stack(tab).forEach { add("$PUSH ${tab.name} ${DeepLink.url(it)}") } }
            sheet?.let { add("$SHEET ${written(it)}") }
            waitingRoute?.let { add("$WAITING ${DeepLink.url(it)}") }
            waitingBackup?.let { add("$BACKUP $it") }
        }

    companion object {
        /** Where a first launch starts: Dosar, nothing pushed, nothing up. */
        val START: ShellPlaces = ShellPlaces()

        private const val TAB = "tab"
        private const val PUSH = "push"
        private const val SHEET = "sheet"
        private const val WAITING = "waiting"
        private const val BACKUP = "backup"

        private const val ROUTE_SHEET = "route"
        private const val ADD_SECTION = "add-section"
        private const val ADD_PERSONAL_DOCUMENT = "add-personal-document"
        private const val ADD_DOCUMENT = "add-document"
        private const val NONE = "-"

        /** The only kind of address a backup waits under: a file another app hands over. */
        private const val CONTENT_ADDRESS = "content://"

        /**
         * The places [lines] wrote. A stack keeps its screens up to the first one that can't be read
         * back, so it never opens a screen over the wrong one.
         */
        fun read(lines: List<String>): ShellPlaces = Reader().apply { lines.forEach { line(it) } }.places

        /** Reads the lines one by one, as [lines] wrote them. */
        private class Reader {
            private var tab = AppTab.DOSAR
            private val stacks = mutableMapOf<AppTab, MutableList<AppRoute>>()
            private val broken = mutableSetOf<AppTab>()
            private var sheet: ShellSheet? = null
            private var waiting: AppRoute? = null
            private var backup: String? = null

            val places: ShellPlaces
                get() = ShellPlaces(tab, stacks.mapValues { it.value.toList() }, sheet, waiting, backup)

            fun line(line: String) {
                val (kind, rest) = halves(line)
                when (kind) {
                    TAB -> tab = tabNamed(rest) ?: tab
                    PUSH -> push(rest)
                    SHEET -> sheet = sheetWritten(rest)
                    WAITING -> waiting = DeepLink.route(rest)
                    BACKUP -> backup = rest.takeIf { it.startsWith(CONTENT_ADDRESS) }
                }
            }

            private fun push(text: String) {
                val (name, link) = halves(text)
                val onTab = tabNamed(name)?.takeUnless { it in broken } ?: return
                val route = DeepLink.route(link)?.takeIf(ShellRouting::isPushed)
                if (route == null) {
                    broken.add(onTab)
                } else {
                    stacks.getOrPut(onTab) { mutableListOf() }.add(route)
                }
            }
        }

        /** The text before the first space, and what follows it. */
        private fun halves(text: String): Pair<String, String> =
            text.split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }

        private fun tabNamed(name: String): AppTab? = AppTab.entries.firstOrNull { it.name == name }

        /** A sheet a route opens is written as that route's link; the others by what they add to. */
        private fun written(sheet: ShellSheet): String = when (sheet) {
            is ShellSheet.Settings -> "$ROUTE_SHEET ${DeepLink.url(AppRoute.Settings(sheet.section))}"
            is ShellSheet.AddVisit -> "$ROUTE_SHEET ${DeepLink.url(AppRoute.AddVisit(sheet.assetId))}"
            is ShellSheet.Completion ->
                "$ROUTE_SHEET ${DeepLink.url(AppRoute.Completion(sheet.obligationId, sheet.cycle))}"
            is ShellSheet.AddSection ->
                "$ADD_SECTION ${id(sheet.request.parentId)} ${sheet.request.templateKey ?: NONE}"
            is ShellSheet.AddPersonalDocument -> "$ADD_PERSONAL_DOCUMENT ${id(sheet.holderId)}"
            is ShellSheet.AddDocument -> "$ADD_DOCUMENT ${id(sheet.holderId)}"
        }

        private fun sheetWritten(text: String): ShellSheet? {
            val parts = text.split(' ', limit = 3)
            return when (parts[0]) {
                ROUTE_SHEET -> parts.getOrNull(1)?.let(DeepLink::route)?.let { ShellRouting.plan(it).sheet }
                ADD_SECTION -> {
                    val parent = optionalId(parts.getOrNull(1)) ?: return null
                    val template = parts.getOrNull(2)?.takeUnless { it == NONE }
                    ShellSheet.AddSection(AddSectionRequest(parentId = parent.value, templateKey = template))
                }
                ADD_PERSONAL_DOCUMENT ->
                    optionalId(parts.getOrNull(1))?.let { ShellSheet.AddPersonalDocument(it.value) }
                ADD_DOCUMENT -> optionalId(parts.getOrNull(1))?.value?.let(ShellSheet::AddDocument)
                else -> null
            }
        }

        private fun id(id: UUID?): String = id?.toString() ?: NONE

        /** An id that may be absent ([NONE]); null when the text is neither. */
        private fun optionalId(text: String?): MaybeId? = when (text) {
            null -> null
            NONE -> MaybeId(null)
            else -> runCatching { UUID.fromString(text) }.getOrNull()?.let(::MaybeId)
        }

        private data class MaybeId(val value: UUID?)
    }
}
