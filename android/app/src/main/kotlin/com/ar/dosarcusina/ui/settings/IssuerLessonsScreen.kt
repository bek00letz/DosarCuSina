package com.ar.dosarcusina.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.learning.LessonLocks
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.schema.IssuerLesson
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSControl
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSUndo
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.rememberBinderView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One issuer capture learned from, grouped for Settings › Ce am învățat. */
data class LearnedIssuer(
    val key: String,
    val name: String,
    val lessons: List<IssuerLesson>,
    val isProtected: Boolean,
)

/** Grouping, label formatting, and undoable removal of [IssuerLesson] records. */
object IssuerLessonsHelper {
    private const val TAX_PREFIX = "cui:"

    /** How many issuers were learned of: one per issuer, whatever locks say. */
    fun issuerCount(snapshot: BinderSnapshot): Int = snapshot.all(Tables.lessons).distinctBy { it.issuerKey }.size

    /**
     * The issuers learned of, each protected unless every category its lessons name is open, asked
     * of every category a lesson names, a missing one included (iOS `IssuerLessons.isProtected`).
     */
    fun issuers(snapshot: BinderSnapshot, locks: CategoryLocks): List<LearnedIssuer> {
        val lessons = snapshot.all(Tables.lessons)
        val lessonLocks = LessonLocks.of(snapshot) { templates, naming -> BinderLocks.of(templates, naming, locks) }
        return lessons.groupBy { it.issuerKey }.map { (key, entries) ->
            val newest = entries.maxByOrNull { it.updatedAt }
            val name = newest?.issuerName?.takeIf { it.isNotBlank() } ?: unnamed(key)
            val isProtected = entries.all { LessonLocks.isProtected(it, lessonLocks) }
            LearnedIssuer(
                key = key,
                name = name,
                lessons = entries.sortedWith(compareBy({ it.fieldKey }, { it.label })),
                isProtected = isProtected,
            )
        }.sortedBy { it.name.lowercase() }
    }

    fun unnamed(issuerKey: String): String {
        val taxId = issuerKey.takeIf { it.startsWith(TAX_PREFIX) }?.removePrefix(TAX_PREFIX)?.trim()
        return if (!taxId.isNullOrEmpty()) {
            Word.app("Firma cu CUI %@", Word.text(taxId)).written()
        } else {
            Word.app("Firmă fără nume").written()
        }
    }

    fun lessonLine(lesson: IssuerLesson): String = Word.app(
        "%@: „%@”",
        Word.text(fieldLabel(lesson.fieldKey)),
        Word.text(lesson.label),
    ).written()

    fun fieldLabel(fieldKey: String): String = FIELD_LABELS[fieldKey]?.let { Word.app(it).written() } ?: fieldKey

    fun forgetIssuer(binder: OpenBinder, issuerKey: String): UndoReceipt =
        binder.unit.performUndoable { step ->
            step.all(Tables.lessons).filter { it.issuerKey == issuerKey }.forEach(step::delete)
        }.receipt

    private val FIELD_LABELS: Map<String, String> = mapOf(
        "documentNumber" to "Serie și număr",
        "documentCode" to "Tip document",
        "issuingCountry" to "Țara",
        "nationality" to "Cetățenie",
        "surname" to "Nume de familie",
        "givenNames" to "Prenume",
        "holderName" to "Titular",
        "birthDate" to "Data nașterii",
        "sex" to "Sex",
        "personalNumber" to "CNP",
        "licenceCategories" to "Categorii",
        "issueDate" to "Data emiterii",
        "startDate" to "Valabil de la",
        "expiryDate" to "Valabil până la",
        "dueDate" to "De plătit până la",
        "issuer" to "Emis de",
        "recordResult" to "Ce scrie în cazier",
        "cardNetwork" to "Tip card",
        "cardLastFour" to "Ultimele 4 cifre",
        "provider" to "Furnizor",
        "providerTaxID" to "CUI furnizor",
        "providerPhone" to "Telefon furnizor",
        "total" to "Total",
        "lineItems" to "Ce s-a făcut",
        "invoiceNumber" to "Număr factură",
        "paymentCode" to "Cod de plată",
        "policyNumber" to "Număr poliță",
        "claimsPhone" to "Telefon pentru daune",
        "coverageType" to "Ce acoperă",
        "bonusMalusClass" to "Clasă bonus-malus",
        "policyholder" to "Asigurat",
        "insuredSum" to "Sumă asigurată",
        "insuredAddress" to "Adresa locuinței asigurate",
        "licensePlate" to "Număr de înmatriculare",
        "vin" to "Serie de șasiu (VIN)",
        "civNumber" to "Serie CIV",
        "make" to "Marcă",
        "model" to "Model",
        "firstRegistrationDate" to "Prima înmatriculare",
        "odometer" to "Kilometraj",
        "meterIndex" to "Index contor",
        "meterReading" to "Cum s-a citit indexul",
        "serviceKind" to "Serviciu",
        "minimumMonths" to "Perioadă minimă (luni)",
        "minimumPeriodEnd" to "Perioada minimă se termină",
        "monthlyPrice" to "Preț pe lună",
        "supplyAddress" to "Adresa locului de consum",
        "directDebit" to "Plata prin debit direct",
        "productName" to "Produs",
        "serialNumber" to "Serie",
        "retailer" to "Magazin",
        "purchaseDate" to "Data cumpărării",
        "purchasePrice" to "Preț",
        "warrantyMonths" to "Garanție (luni)",
    )
}

/** Settings › Ce am învățat: issuers capture learned from, honoring category locks. */
@Composable
fun IssuerLessonsSection() {
    val binder = LocalOpenBinder.current
    val unlockSession = LocalUnlockSession.current
    val toastCenter = LocalToastCenter.current
    val scope = rememberCoroutineScope()
    val (snapshot, binderLocks) = rememberBinderView()
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val issuers = remember(snapshot, binderLocks) {
        IssuerLessonsHelper.issuers(snapshot, binder.locks)
    }

    fun forget(issuer: LearnedIssuer) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { IssuerLessonsHelper.forgetIssuer(binder, issuer.key) } }
                .onSuccess { receipt ->
                    toastCenter?.show(
                        DSToast.undoDeletion(
                            Word.app("Am uitat ce știam despre „%@”.", Word.text(issuer.name)).written(),
                            receipt.asDSUndo(),
                        ),
                    )
                }
                .onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
        }
    }

    SettingsSectionBlock(
        header = Word.app("Ce am învățat").written(),
        footer = Word.app(
            "Țin minte doar cuvintele și așezarea actelor unei firme, nimic despre tine. Se sincronizează cu dosarul.",
        ).written(),
    ) {
        if (issuers.isEmpty()) {
            @Suppress("MaxLineLength")
            DSText(
                Word.app(
                    "Când salvezi un act pe care nu l-am citit întreg, țin minte unde scrie fiecare valoare pe actele firmei care l-a emis. Pe următorul îl citesc singur, pe telefon.",
                ).written(),
                DSTextStyle.SUBHEADLINE,
                Modifier.padding(vertical = DSSpace.xs),
            )
        } else {
            issuers.forEachIndexed { index, issuer ->
                if (index > 0) SettingsRowDivider()
                if (issuer.isProtected && !unlockSession.isUnlocked) {
                    SettingsNavigationRow(
                        title = Word.app("Firmă dintr-o categorie protejată").written(),
                        subtitle = Word.app("Deblochează ca să vezi ce am învățat.").written(),
                        symbol = DSSymbol.LOCK,
                        showsChevron = false,
                        onClick = {
                            scope.launch {
                                unlockSession.unlock(Word.app("Vezi ce am învățat din documentele protejate").written())
                            }
                        },
                    )
                } else {
                    IssuerRow(issuer = issuer, onForget = { forget(issuer) })
                }
            }
        }
    }

    DSDialog(
        visible = errorMessage != null,
        title = Word.app("Ce am învățat").written(),
        message = errorMessage,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = { errorMessage = null },
        onDismissRequest = { errorMessage = null },
    )
}

@Composable
private fun IssuerRow(issuer: LearnedIssuer, onForget: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
            DSText(issuer.name, DSTextStyle.BODY)
            issuer.lessons.forEach { lesson ->
                DSText(
                    IssuerLessonsHelper.lessonLine(lesson),
                    DSTextStyle.SUBHEADLINE,
                    color = DS.colors.secondaryLabel,
                )
            }
        }
        DSLinkButton(
            title = Word.app("Uită").written(),
            onClick = onForget,
            role = DSButtonRole.DESTRUCTIVE,
        )
        DSIcon(DSSymbol.TRASH, DS.colors.statusText.overdue)
    }
}

private fun UndoReceipt.asDSUndo(): DSUndo = object : DSUndo {
    override val canUndo: Boolean get() = this@asDSUndo.canUndo
    override fun undo() {
        this@asDSUndo.undo()
    }
}
