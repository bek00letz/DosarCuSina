package com.ar.dosarcusina.ui.drafts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.dsAnimateContentSize
import com.ar.dosarcusina.ui.shell.DSDialog
import java.time.Instant
import java.time.ZoneId

/**
 * The content of a form that keeps drafts ([FormDraft]), its pieces [spacing] apart, with what its draft
 * says at the top ([FormDraftNotice]): a form without a draft looks as it always did, with no gap left.
 */
@Composable
fun FormDraftColumn(
    draft: FormDraft<*>,
    modifier: Modifier = Modifier,
    spacing: Dp = DSSpace.m,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier) {
        FormDraftNotice(draft, spacing)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

/**
 * The top of a form that keeps drafts: the draft found when it opened, with „Continuă” and
 * „Renunță”, or after „Continuă” that a code must be typed or a photo added again. Nothing otherwise. It
 * holds the gap under itself, so what is below it moves once.
 */
@Composable
private fun FormDraftNotice(draft: FormDraft<*>, gap: Dp) {
    val since = draft.waitingSince
    val leftOut = when {
        draft.saysCodeLeftOut -> FormDraftWording.codeLeftOut()
        draft.saysPaperLeftOut -> FormDraftWording.paperLeftOut()
        else -> null
    }
    Column(Modifier.fillMaxWidth().dsAnimateContentSize()) {
        if (since != null) {
            DSNotice(
                kind = DSNoticeKind.INFO,
                title = FormDraftWording.found(since, LocalToday.current.zone),
                modifier = Modifier.padding(bottom = gap),
                actionTitle = Word.app("Continuă").written(),
                onAction = draft::continueDraft,
                secondaryTitle = Word.app("Renunță").written(),
                onSecondary = draft::dropWaiting,
            )
        } else if (leftOut != null) {
            DSNotice(DSNoticeKind.INFO, leftOut, Modifier.padding(bottom = gap))
        }
    }
    DSDialog(
        visible = draft.asksToReplace,
        title = Word.app("Înlocuiești ce ai scris acum cu ciorna?").written(),
        confirmTitle = Word.app("Înlocuiește").written(),
        role = DSButtonRole.DESTRUCTIVE,
        dismissTitle = Word.app("Păstrează ce am scris").written(),
        onConfirm = draft::replaceTyped,
        onDismissButton = draft::keepTyped,
        onDismissRequest = draft::closeQuestion,
    )
}

/** What the drafts say, on every form alike. */
object FormDraftWording {
    /** „Ai început asta pe 21 decembrie, la 14:30, și nu ai salvat.” */
    fun found(startedAt: Instant, zone: ZoneId): String {
        val day = CalendarDay.of(startedAt, zone)
        return Word.app(
            "Ai început asta pe %@, la %@, și nu ai salvat.",
            Word.text(DosarFormat.dayMonth(day)),
            Word.text(DosarFormat.time(startedAt, zone)),
        ).written()
    }

    fun codeLeftOut(): String =
        Word.app("Codul trebuie scris din nou: codurile nu se păstrează în ciornă.").written()

    fun paperLeftOut(): String =
        Word.app("Poza nu e în ciornă. Dacă vrei să o păstrezi, adaug-o din nou.").written()
}
