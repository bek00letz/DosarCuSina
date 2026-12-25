package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain

/**
 * What a form holds while the person fills it (its draft, what they typed for a new firm, whether a
 * paper's photo is kept), kept through the activity being made again: Android makes it again when
 * bold text is turned on or the phone's language changes, and the form comes back as it was left. The
 * one way a form keeps its draft; its save is kept the same way ([rememberFormSaves]), its picked
 * paper too ([com.ar.dosarcusina.ui.add.rememberDraftPaper]), and a paper it is reading ([rememberFormWork]).
 *
 * It is kept in memory only, by Compose's [retain] (behind the activity's view models), never in saved
 * instance state, which Android may write to disk: so a code typed in a draft never leaves the app's
 * memory. What outlives the app (closed by Android, the lock back over the form) is the form's
 * [com.ar.dosarcusina.ui.drafts.FormDraft], which never holds a code.
 *
 * [keys] are what the draft is for (a section, a deadline and its cycle), with the open binder beside
 * them, so a draft never crosses into a binder opened again: another key starts from [initial] again,
 * as `remember` does. A form whose lock closes leaves the screen, and its draft goes with it, as
 * before. What the form says after a save (the question it asked, why it failed) is kept this way too,
 * so it is still there when the form comes back; what lasts only while it is drawn (a field's reveal,
 * a menu open) stays in `remember`.
 */
@Composable
fun <T> rememberDraft(vararg keys: Any?, initial: () -> T): MutableState<T> {
    val binder = LocalOpenBinder.current
    return retain(binder, *keys) { mutableStateOf(initial()) }
}
