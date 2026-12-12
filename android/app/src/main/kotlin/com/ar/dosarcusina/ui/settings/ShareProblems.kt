package com.ar.dosarcusina.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.share.ShareFailureLog
import com.ar.dosarcusina.app.share.ShareFailureWording
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSControl
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSUndo
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.dsAnimateContentSize
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/**
 * Setări › Despre › „Probleme la primire”: why the last files shared from other apps didn't arrive,
 * so the person can see what went wrong after the share sheet closed, as the iPhone app's
 * `ShareProblems`. Read from the share log ([ShareFailureLog]); it never holds a file's name, so the
 * page names none.
 */
object ShareProblems {
    /** One item that didn't arrive, as the page says it. */
    data class Row(
        /** „Azi la 14:05”, „Ieri la 09:30”, „Pe 12 noiembrie la 14:05”. */
        val whenText: String,
        /** What happened, in the share sheet's words ([ShareFailureWording.title]). */
        val title: String,
        /** What to do next, in the same words ([ShareFailureWording.advice]). */
        val advice: String,
    )

    /** The log as this phone has it now: empty when there is none or it can't be read. */
    fun read(inbox: ShareInbox): List<ShareFailureLog.Entry> =
        runCatching { inbox.failureLog() }.getOrDefault(emptyList())

    /**
     * The page's rows, the latest first. Each entry is one item, worded for the files it held (photos
     * sorted into one document, the files past the limit).
     */
    fun rows(
        entries: List<ShareFailureLog.Entry>,
        now: Instant = Instant.now(),
        zone: ZoneId = DosarCalendar.zone(),
    ): List<Row> =
        entries.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<ShareFailureLog.Entry>> { it.value.at }.thenByDescending { it.index },
            )
            .map { (_, entry) ->
                Row(
                    whenText = whenText(entry.at, now, zone),
                    title = ShareFailureWording.title(entry.failure, entry.files),
                    advice = ShareFailureWording.advice(entry.failure, entry.files),
                )
            }

    /** How many files didn't arrive, for Despre's row: every entry's files. */
    fun files(entries: List<ShareFailureLog.Entry>): Int = entries.sumOf { it.files }

    /**
     * Whether Despre shows the row: only while there is something to explain, and while its page is
     * open, so „Golește lista” never takes away the page it was tapped on, with its toast and
     * „Anulează”. Back in Despre, an empty list's row goes.
     */
    fun showsRow(entries: List<ShareFailureLog.Entry>, pageIsOpen: Boolean = false): Boolean =
        entries.isNotEmpty() || pageIsOpen

    /**
     * „Golește lista”: empties the log and returns what it held, for the toast's „Anulează”. An undo
     * toast rather than a question first: what goes is a few small entries, kept in memory and put
     * back whole ([putBack]).
     */
    fun clear(inbox: ShareInbox): List<ShareFailureLog.Entry> = ShareFailureLog.clear(inbox)

    /** „Anulează” after „Golește lista”: what the list held comes back, beside what came meanwhile. */
    fun putBack(entries: List<ShareFailureLog.Entry>, inbox: ShareInbox) {
        if (entries.isEmpty()) return
        ShareFailureLog.putBack(entries, inbox)
    }

    /** Despre's row: „Un fișier nu a ajuns”, „3 fișiere nu au ajuns”, or that nothing went wrong. */
    fun status(count: Int): String = if (count <= 0) {
        Word.app("Nicio problemă la primire.").written()
    } else {
        Word.app("%lld fișiere nu au ajuns", Word.count(count)).written()
    }

    /** When a file didn't arrive, with the year when it was another year. */
    fun whenText(moment: Instant, now: Instant = Instant.now(), zone: ZoneId = DosarCalendar.zone()): String {
        val time = DosarFormat.time(moment, zone)
        val day = CalendarDay.of(moment, zone)
        val today = CalendarDay.of(now, zone)
        return when (day) {
            today -> Word.app("Azi la %@", Word.text(time)).written()
            today.addingDays(-1) -> Word.app("Ieri la %@", Word.text(time)).written()
            else -> {
                val written = if (day.year == today.year) DosarFormat.dayMonth(day) else DosarFormat.longDay(day)
                Word.app("Pe %@ la %@", Word.text(written), Word.text(time)).written()
            }
        }
    }
}

/**
 * The log, read as the page opens, again when the app comes back (a share writes it while the app
 * is away) and whenever it changes ([ShareInbox.failureLogChanged]).
 */
@Composable
fun rememberShareProblems(): List<ShareFailureLog.Entry> {
    val inbox = LocalAppGraph.current.inbox
    val changed by ShareInbox.failureLogChanged.collectAsState()
    var entries by remember { mutableStateOf(ShareProblems.read(inbox)) }
    var foregrounds by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) foregrounds += 1 }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(changed, foregrounds) { entries = withContext(Dispatchers.IO) { ShareProblems.read(inbox) } }
    return entries
}

/** The page: each item that didn't arrive, the latest first, and „Golește lista” under them. */
@Suppress("MaxLineLength")
@Composable
fun ShareProblemsSection() {
    val inbox = LocalAppGraph.current.inbox
    val toasts = LocalToastCenter.current
    val scope = rememberCoroutineScope()
    val entries = rememberShareProblems()
    val rows = ShareProblems.rows(entries)
    var error by remember { mutableStateOf<String?>(null) }
    val couldNotPutBack = Word.app("Nu am putut pune lista înapoi. Ce nu ajunge de acum apare aici, ca de obicei.").written()

    fun putBack(removed: List<ShareFailureLog.Entry>) {
        scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { ShareProblems.putBack(removed, inbox) } }
            if (done.isFailure) error = couldNotPutBack
        }
    }

    fun clear() {
        scope.launch {
            error = null
            val removed = withContext(Dispatchers.IO) {
                try {
                    ShareProblems.clear(inbox)
                } catch (_: IOException) {
                    null
                }
            }
            if (removed == null) {
                error = Word.app("Nu am putut goli lista. Încearcă din nou.").written()
                return@launch
            }
            if (removed.isEmpty()) return@launch
            var undone = false
            toasts?.show(
                DSToast(
                    title = Word.app("Am golit lista.").written(),
                    tone = DSToastTone.DELETED,
                    undo = object : DSUndo {
                        override val canUndo: Boolean get() = !undone
                        override fun undo() {
                            undone = true
                            putBack(removed)
                        }
                    },
                    durationMillis = DSToast.LONGER_MILLIS,
                ),
            )
        }
    }

    error?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
    SettingsSectionBlock(
        modifier = Modifier.dsAnimateContentSize(),
        footer = Word.app("Când un fișier trimis din altă aplicație nu ajunge, scriu aici de ce, fără numele lui.").written(),
    ) {
        if (rows.isEmpty()) {
            DSText(
                Word.app("Nicio problemă la primire.").written(),
                DSTextStyle.SUBHEADLINE,
                Modifier.heightIn(min = DSControl.minimumHitTarget).padding(vertical = DSSpace.s),
            )
        }
        rows.forEachIndexed { index, row ->
            if (index > 0) SettingsRowDivider()
            Column(
                modifier = Modifier
                    .heightIn(min = DSControl.minimumHitTarget)
                    .padding(vertical = DSSpace.s)
                    .semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(DSSpace.xxs),
            ) {
                DSText(row.title, DSTextStyle.HEADLINE)
                DSText(row.whenText, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
                DSText(row.advice, DSTextStyle.SUBHEADLINE)
            }
        }
    }
    if (rows.isNotEmpty()) {
        // Asks nothing first: the toast's „Anulează” puts the list back whole.
        val label = Word.app("Golește lista de probleme la primire").written()
        DSSecondaryButton(
            title = Word.app("Golește lista").written(),
            onClick = ::clear,
            modifier = Modifier.semantics { contentDescription = label },
            symbol = DSSymbol.TRASH,
            role = DSButtonRole.DESTRUCTIVE,
        )
    }
}
