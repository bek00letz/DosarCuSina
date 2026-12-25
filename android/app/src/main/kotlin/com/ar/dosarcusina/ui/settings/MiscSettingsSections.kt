package com.ar.dosarcusina.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.BuildConfig
import com.ar.dosarcusina.app.PublicPages
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.ui.capture.AISettingsContent
import com.ar.dosarcusina.ui.dosar.ExampleRemoval
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberScreenSaves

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
    val saves = rememberScreenSaves()
    val (snapshot, _) = rememberBinderView()
    val hasExamples = remember(snapshot) { snapshot.all(Tables.assets).any { it.isExample } }
    var errorMessage by remember { mutableStateOf<String?>(null) }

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
                enabled = !saves.isSaving,
                onClick = { ExampleRemoval.remove(saves, binder) { errorMessage = it } },
            )
        } else {
            SettingsNavigationRow(
                title = Word.app("Încarcă exemple").written(),
                symbol = DSSymbol.STAR,
                showsChevron = false,
                enabled = !saves.isSaving,
                onClick = {
                    saves.run(
                        SaveKind.ONCE,
                        binder,
                        save = { binder.examples.loadExamples() },
                        toast = {
                            DSToast(Word.app("Am pus exemplele. Le ștergi oricând de la capătul dosarului.").written())
                        },
                    ) { result ->
                        result.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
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
    val toasts = LocalToastCenter.current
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
            onClick = { OtherApps.webPage(context, toasts, PublicPages.PRIVACY_POLICY) },
        )
        SettingsRowDivider()
        SettingsNavigationRow(
            title = Word.app("Ajutor").written(),
            symbol = DSSymbol.INFO,
            onClick = { OtherApps.webPage(context, toasts, PublicPages.HELP) },
        )
        SettingsRowDivider()
        // With this build's version and the phone's model filled in, so the report says which.
        SettingsNavigationRow(
            title = Word.app("Raportează o problemă").written(),
            symbol = DSSymbol.EDIT,
            onClick = { OtherApps.webPage(context, toasts, PublicPages.reportProblem()) },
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
