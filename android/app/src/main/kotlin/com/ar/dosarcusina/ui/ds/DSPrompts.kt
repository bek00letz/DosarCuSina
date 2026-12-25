@file:Suppress("MatchingDeclarationName") // DSExamplePrompt and DSReadingPrompt live together.

package com.ar.dosarcusina.ui.ds

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.handled
import com.ar.dosarcusina.ui.shell.rememberFormSaves

/**
 * Asks „Păstrezi „VW Golf” ca a ta?” when an action threw [ExampleSectionQuestion]. Confirming
 * adopts the example section via [ExampleDataService.adopt] and runs [onKeep] to retry saving.
 */
@Composable
fun DSExamplePrompt(
    question: ExampleSectionQuestion?,
    onDismiss: () -> Unit,
    onKeep: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    var failure by remember { mutableStateOf<String?>(null) }
    // Kept while Android makes the activity again, so the form shown then goes on with its save; a new
    // one for each answer, since a form can ask again about another example.
    var answers by rememberSaveable { mutableIntStateOf(0) }
    val adopting = rememberFormSaves<Unit>(answers)
    adopting.Outcome { outcome ->
        answers += 1
        outcome.handled(onSaved = { onKeep() }, onRefused = { failure = it })
    }

    DSDialog(
        visible = question != null,
        title = question?.question?.written().orEmpty(),
        message = question?.explanation?.written(),
        confirmTitle = Word.app("Da, păstrez").written(),
        dismissTitle = Word.app("Renunță").written(),
        onConfirm = {
            val asked = question ?: return@DSDialog
            onDismiss()
            adopting.run(binder, save = { binder.examples.adopt(asked.sectionId) }, keep = {})
        },
        onDismissRequest = onDismiss,
    )

    DSDialog(
        visible = failure != null,
        title = Word.app("Nu am putut păstra exemplul").written(),
        message = failure,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = { failure = null },
        onDismissRequest = { failure = null },
    )
}

/** Word helpers for [LowerReadingQuestion] & [LowerReadingAnswer], matching iOS `Readings.swift`. */
object ReadingPromptWording {
    fun question(question: LowerReadingQuestion): String {
        val kilometres = question.unit == MeasurementUnit.KILOMETRES
        val key = when (question.asks) {
            LowerReadingAnswer.WAS_ESTIMATE -> if (kilometres) {
                "Kilometrajul e mai mic decât ultima dată. Cel vechi era o estimare?"
            } else {
                "Citirea e mai mică decât ultima dată. Cea veche era o estimare?"
            }
            LowerReadingAnswer.NEW_COUNTER -> if (kilometres) {
                "Kilometrajul e mai mic decât ultima dată. E un contor nou?"
            } else {
                "Citirea e mai mică decât ultima dată. E un contor nou?"
            }
            else -> if (kilometres) {
                "Kilometrajul e mai mic decât ultima dată. Corectez citirea veche?"
            } else {
                "Citirea e mai mică decât ultima dată. Corectez citirea veche?"
            }
        }
        return Word.app(key).written()
    }

    fun explanation(question: LowerReadingQuestion): String {
        val before = UnitWording.written(question.previous, question.unit)
        val now = UnitWording.written(question.value, question.unit)
        val day = DosarFormat.day(DosarCalendar.day(question.previousAt))
        val numbers = Word.app(
            "Ultima dată: %@, pe %@. Acum: %@.",
            Word.text(before),
            Word.text(day),
            Word.text(now),
        ).written()
        val consequences = question.answers.map(::consequence)
        return (listOf(numbers) + consequences).joinToString(" ")
    }

    fun title(answer: LowerReadingAnswer): String = when (answer) {
        LowerReadingAnswer.WAS_ESTIMATE -> Word.app("Era o estimare").written()
        LowerReadingAnswer.NEW_COUNTER -> Word.app("Contor nou").written()
        LowerReadingAnswer.CORRECT_OLD -> Word.app("Corectează citirea veche").written()
        LowerReadingAnswer.KEEP_ASIDE -> Word.app("Lasă citirea veche").written()
    }

    fun consequence(answer: LowerReadingAnswer): String = when (answer) {
        LowerReadingAnswer.WAS_ESTIMATE ->
            Word.app("Dacă era o estimare, rămâne în istoric, dar nu se mai socotește.").written()
        LowerReadingAnswer.NEW_COUNTER ->
            Word.app("Dacă e un contor nou, cele vechi rămân în istoric.").written()
        LowerReadingAnswer.CORRECT_OLD ->
            Word.app("Dacă o corectezi, citirea veche se șterge.").written()
        LowerReadingAnswer.KEEP_ASIDE ->
            Word.app("Dacă o lași, cea nouă rămâne deoparte.").written()
    }
}

/**
 * Asks the person how to handle a counter reading lower than the previous one ([LowerReadingQuestion]).
 * Presents the offered answers in a sheet (`DSSheet`) via [DSChoiceList]-style large targets.
 */
@Composable
fun DSReadingPrompt(
    question: LowerReadingQuestion?,
    onDismiss: () -> Unit,
    onAnswer: (LowerReadingAnswer) -> Unit,
) {
    val primary = question?.answers?.firstOrNull()
    val others = question?.answers?.drop(1).orEmpty()
    if (others.isEmpty()) {
        DSDialog(
            visible = question != null && primary != null,
            title = question?.let(ReadingPromptWording::question).orEmpty(),
            message = question?.let(ReadingPromptWording::explanation),
            confirmTitle = primary?.let(ReadingPromptWording::title).orEmpty(),
            dismissTitle = Word.app("Renunță").written(),
            onConfirm = {
                if (primary != null) {
                    onDismiss()
                    onAnswer(primary)
                }
            },
            onDismissRequest = onDismiss,
        )
    } else {
        com.ar.dosarcusina.ui.shell.DSSheet(
            visible = question != null,
            onDismissRequest = onDismiss,
            keepsRoutesWaiting = true,
        ) {
            if (question != null) {
                DSChoiceList(
                    title = ReadingPromptWording.question(question),
                    message = ReadingPromptWording.explanation(question),
                    options = question.answers,
                    optionTitle = ReadingPromptWording::title,
                    selection = null,
                    onChoose = { answer ->
                        onDismiss()
                        if (answer != null) onAnswer(answer)
                    },
                )
            }
        }
    }
}
