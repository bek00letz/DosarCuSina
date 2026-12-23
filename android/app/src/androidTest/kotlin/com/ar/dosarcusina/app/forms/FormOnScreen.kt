package com.ar.dosarcusina.app.forms

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.ar.dosarcusina.app.paths.OnThePhone

/** The app's screen as a person uses it: what it shows, its controls tapped and its fields typed in, by their words. */
internal class FormOnScreen(private val compose: ComposeTestRule) {
    fun exists(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** Taps the control that says [words], once it shows. */
    fun tap(words: String) = control(words) { it[0] }

    /** Taps the last control that says [words]: a sheet's own button, over the page that opened it. */
    fun tapLast(words: String) = control(words) { it[it.size - 1] }

    /** Taps „Am rezolvat” under the row of Urmează named [title]: the first one after that row. */
    fun tapCompletionOnRow(title: String) {
        val rowOrButton = hasClickAction() and (hasText(title) or hasText(DONE))
        waitFor("the row of „$title”") { exists(hasText(title) and hasClickAction()) }
        val row = compose.onAllNodes(rowOrButton).fetchSemanticsNodes().indexOfFirst { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == title }
        }
        compose.onAllNodes(rowOrButton)[row + 1].performClick()
        compose.waitForIdle()
    }

    /** Taps the control a screen reader names [description] (an icon's button, „Arată”), once it shows. */
    fun tapDescribed(description: String) {
        val matcher = hasContentDescription(description) and hasClickAction()
        waitFor("„$description”") { exists(matcher) }
        compose.onAllNodes(matcher)[0].shown().performClick()
        compose.waitForIdle()
    }

    /** Types [words] into the field whose title holds [title]. */
    fun type(title: String, words: String) {
        val field = hasSetTextAction() and hasText(title, substring = true)
        waitFor("the field „$title”") { exists(field) }
        compose.onAllNodes(field)[0].shown().performTextInput(words)
        compose.waitForIdle()
    }

    /** Waits for [condition], the screen settled each time it asks. */
    fun waitFor(what: String, condition: () -> Boolean) {
        OnThePhone.waitFor(what, state = { "${OnThePhone.graph.binder.value}\n${showing()}" }) {
            compose.waitForIdle()
            condition()
        }
    }

    private fun control(words: String, pick: (List<SemanticsNodeInteraction>) -> SemanticsNodeInteraction) {
        val matcher = hasText(words) and hasClickAction()
        waitFor("„$words”") { exists(matcher) || scrolledTo(matcher) }
        val found = compose.onAllNodes(matcher)
        val all = List(found.fetchSemanticsNodes().size) { found[it] }
        pick(all).shown().performClick()
        compose.waitForIdle()
    }

    /** The words on screen, each field with what is typed in it: what a wait in vain says it saw. */
    private fun showing(): String {
        val words = SemanticsMatcher("shows words") {
            SemanticsProperties.Text in it.config || SemanticsProperties.EditableText in it.config
        }
        val nodes = compose.onAllNodes(words, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        return nodes.joinToString("\n", prefix = "On screen:\n") { node ->
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
            val typed = node.config.getOrNull(SemanticsProperties.EditableText)?.text
            if (typed != null) "  field „$text”: „$typed”" else "  $text"
        }
    }

    /** Whether a list on screen, scrolled, brings [matcher] into view: a row a lazy list hasn't drawn yet. */
    private fun scrolledTo(matcher: SemanticsMatcher): Boolean {
        val lists = compose.onAllNodes(hasScrollToNodeAction())
        repeat(lists.fetchSemanticsNodes(atLeastOneRootRequired = false).size) { index ->
            runCatching { lists[index].performScrollToNode(matcher) }
        }
        return exists(matcher)
    }

    /** Scrolled into view where it sits in a scrolling list; as it is otherwise. */
    private fun SemanticsNodeInteraction.shown(): SemanticsNodeInteraction = apply { runCatching { performScrollTo() } }

    private companion object {
        const val DONE = "Am rezolvat"
    }
}
