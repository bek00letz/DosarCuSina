package com.ar.dosarcusina.ui.dosar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.store.repairs.DataRepairStepId
import com.ar.dosarcusina.store.sections.CodeKeepingError
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.ui.ds.DSAnimatedVisibility
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import com.ar.dosarcusina.ui.shell.undoToast

/** What the notice about [place] would say now; none where it says nothing. Read again as one is put away. */
@Composable
fun rememberCodeOffer(place: CodePlace): CodePlace.Offer? {
    val notices = LocalAppGraph.current.codeNotices
    val changes = remember(notices) { notices.changes }
    val putAway by changes.collectAsState(notices.putAway)
    return remember(notices, place, putAway) { notices.offer(place) }
}

/**
 * Under a saved note, or an ordinary row under Date importante, that holds a code, as the iOS app's
 * `CodeNotice`: it says so, keeps it as a „Cod secret” row of its section in one undoable step
 * ([com.ar.dosarcusina.store.sections.AssetActions.keepCodes], with the toast's „Anulează”), or puts the
 * notice away on this phone until the record changes („Nu e un cod”). Where no section can keep it (a
 * household deadline's note, a firm's) it only says so.
 *
 * It blocks nothing and shows only what is saved: each page draws it from its snapshot, inside the page's
 * lock, never while the text is typed ([isShown]). Its words are [CodeKeepingWording]'s. [modifier] is the
 * room around it, which it takes only while it shows, so a page draws it in a column without spacing.
 */
@Composable
fun CodeNotice(place: CodePlace, modifier: Modifier = Modifier, isShown: Boolean = true) {
    val binder = LocalOpenBinder.current
    val notices = LocalAppGraph.current.codeNotices
    val toasts = LocalToastCenter.current
    val saves = rememberScreenSaves()
    val offer = rememberCodeOffer(place).takeIf { isShown }
    // The words stay while the notice leaves, so it never empties before it is gone.
    val last = remember { arrayOfNulls<CodeKeepingWording.Notice>(1) }
    val said = offer?.let { CodeKeepingWording.notice(it, inRow = place is CodePlace.Row) } ?: last[0]
    last[0] = said
    val canKeep = place.section != null
    // Urmează's note about codes in notes follows what is kept, put away or taken back here.
    val refreshSuggestion = { binder.refreshSuggestions(DataRepairStepId.CODES_IN_NOTES) }
    DSAnimatedVisibility(visible = offer != null) {
        said?.let { words ->
            DSNotice(
                kind = DSNoticeKind.INFO,
                title = words.title,
                modifier = modifier,
                message = if (canKeep) CodeKeepingWording.whatASecretRowIs else words.nowhere,
                actionTitle = words.keep.takeIf { canKeep },
                onAction = {
                    val shown = place.reading
                    saves.run(
                        SaveKind.ONCE,
                        binder,
                        save = { binder.assets.keepCodes(place, shown).also { refreshSuggestion() } },
                        toast = { receipt -> undoToast(words.kept, receipt, afterUndo = refreshSuggestion) },
                    ) { result ->
                        result.exceptionOrNull()?.takeUnless(::isStale)?.let {
                            toasts?.show(DSToast.failure(SaveFailureWording.message(it, formKept = false)))
                        }
                    }
                },
                secondaryTitle = words.notACode,
                onSecondary = {
                    notices.putAway(place)
                    refreshSuggestion()
                },
                symbol = DSSymbol.KEY,
            )
        }
    }
}

/**
 * The place changed meanwhile, here or in the background: nothing was kept, and the notice is worked out
 * again from what it holds now, with nothing to say about it.
 */
private fun isStale(error: Throwable): Boolean =
    error is CodeKeepingError.ChangedSinceShown || error is CodeKeepingError.NothingToKeep
