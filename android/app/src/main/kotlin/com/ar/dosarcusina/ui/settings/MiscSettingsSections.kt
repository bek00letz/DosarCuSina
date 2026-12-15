package com.ar.dosarcusina.ui.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.ar.dosarcusina.app.BuildConfig
import com.ar.dosarcusina.app.PublicPages
import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.ui.capture.AISettingsContent
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSUndo
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.rememberBinderView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The way back, kept off until the pages on atelierul.de are proven: the GitHub Pages addresses
// before the move, which now send a person on to the same pages. Despre reads PublicPages.
// private const val PRIVACY_POLICY_URL = "https://bek00letz.github.io/DosarCuSina/confidentialitate/"
// private const val HELP_URL = "https://bek00letz.github.io/DosarCuSina/ajutor/"

/** Full BYOK AI settings section (`Setări › Citire cu AI`), plus navigation to learned issuers. */
@Composable
fun AiSettingsSection(onOpenLearned: () -> Unit) {
    AISettingsContent(onOpenLearned = onOpenLearned)
}

/** Settings › Exemple: load or remove the example household via [ExampleDataService]. */
@Suppress("MaxLineLength")
@Composable
fun ExamplesSettingsSection() {
    val binder = LocalOpenBinder.current
    val toastCenter = LocalToastCenter.current
    val scope = rememberCoroutineScope()
    val (snapshot, _) = rememberBinderView()
    val hasExamples = remember(snapshot) { snapshot.all(Tables.assets).any { it.isExample } }
    var working by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun runExamplesAction(action: () -> Unit) {
        if (working) return
        scope.launch {
            working = true
            runCatching { withContext(Dispatchers.IO) { action() } }
                .onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
            working = false
        }
    }

    SettingsSectionBlock(
        header = Word.app("Exemple").written(),
        footer = Word.app(
            "Exemplele arată cum arată un dosar plin. Sunt marcate „Exemplu”, nu trimit amintiri și pleacă dintr-o atingere. Ce ai adăugat tu rămâne.",
        ).written(),
    ) {
        if (hasExamples) {
            SettingsNavigationRow(
                title = Word.app("Șterge exemplele").written(),
                symbol = DSSymbol.TRASH,
                tint = DS.colors.status.overdue,
                showsChevron = false,
                enabled = !working,
                onClick = {
                    runExamplesAction {
                        val result = binder.examples.removeExamples()
                        val toast = DSToast.undoDeletion(
                            removedExamplesToast(result.value),
                            result.receipt.asDSUndo(),
                        )
                        toastCenter?.show(toast)
                    }
                },
            )
        } else {
            SettingsNavigationRow(
                title = Word.app("Încarcă exemple").written(),
                symbol = DSSymbol.STAR,
                showsChevron = false,
                enabled = !working,
                onClick = {
                    runExamplesAction {
                        binder.examples.loadExamples()
                        toastCenter?.show(
                            DSToast(Word.app("Am pus exemplele. Le ștergi oricând de la capătul dosarului.").written()),
                        )
                    }
                },
            )
        }
    }

    DSDialog(
        visible = errorMessage != null,
        title = Word.app("Exemple").written(),
        message = errorMessage,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = { errorMessage = null },
        onDismissRequest = { errorMessage = null },
    )
}

/** Settings › Despre: on-device privacy statement, public links, and app version/build. */
@Suppress("MaxLineLength")
@Composable
fun AboutSettingsSection(onOpenShareProblems: () -> Unit = {}) {
    val context = LocalContext.current
    val shareProblems = rememberShareProblems()
    val privacyText = Word.app(
        "Fără cont, fără reclame, fără urmărire. Copia de siguranță o faci tu, când vrei. Internetul îl folosesc doar dacă pui cheia ta de la un serviciu AI (%@). Atunci actele citite cu el ajung la acel serviciu.",
        Word.text(Word.app("Citire cu AI").written()),
    ).written()
    val versionSummary = SettingsStatus.about(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)

    SettingsSectionBlock(header = Word.app("Despre").written()) {
        Column(
            modifier = Modifier.padding(vertical = DSSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
        ) {
            DSText(Word.app("Datele tale stau pe telefonul tău").written(), DSTextStyle.HEADLINE)
            DSText(privacyText, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
        }
        SettingsRowDivider()
        SettingsNavigationRow(
            title = Word.app("Politica de confidențialitate").written(),
            symbol = DSSymbol.SHIELD,
            onClick = { openExternalUrl(context, PublicPages.PRIVACY_POLICY) },
        )
        SettingsRowDivider()
        SettingsNavigationRow(
            title = Word.app("Ajutor").written(),
            symbol = DSSymbol.INFO,
            onClick = { openExternalUrl(context, PublicPages.HELP) },
        )
        SettingsRowDivider()
        // With this build's version and the phone's model filled in, so the report says which.
        SettingsNavigationRow(
            title = Word.app("Raportează o problemă").written(),
            symbol = DSSymbol.EDIT,
            onClick = { openExternalUrl(context, PublicPages.reportProblem()) },
        )
        // Only while a file shared from another app didn't arrive: fewer rows otherwise. Its page,
        // once open, stays open when emptied there (it sits above Despre in the pages' stack).
        if (ShareProblems.showsRow(shareProblems)) {
            SettingsRowDivider()
            SettingsNavigationRow(
                title = Word.app("Probleme la primire").written(),
                subtitle = ShareProblems.status(ShareProblems.files(shareProblems)),
                symbol = DSSymbol.WARNING,
                onClick = onOpenShareProblems,
            )
        }
        SettingsRowDivider()
        DSActionValueRow(
            title = Word.app("Versiunea").written(),
            value = versionSummary,
            action = DSValueAction.COPY,
        )
    }
}

private fun removedExamplesToast(keptNames: List<String>): String = if (keptNames.isEmpty()) {
    Word.app("Am șters exemplele.").written()
} else {
    val names = AppFieldFormatter.formatList(keptNames)
    "${Word.app("Am șters exemplele. Ce ai pus tu în ele a rămas al tău.").written()} ($names)"
}

private fun openExternalUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
    context.startActivity(intent)
}

private fun UndoReceipt.asDSUndo(): DSUndo = object : DSUndo {
    override val canUndo: Boolean get() = this@asDSUndo.canUndo
    override fun undo() {
        this@asDSUndo.undo()
    }
}
