@file:Suppress("TooManyFunctions") // Review state and capture coordinator lifecycle.

package com.ar.dosarcusina.ui.capture

import android.content.Context
import com.ar.dosarcusina.app.ai.AIProviderError
import com.ar.dosarcusina.app.ai.AIProviderException
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.ai.CloudCaptureExtractor
import com.ar.dosarcusina.app.ai.CloudExtractionOutcome
import com.ar.dosarcusina.app.capture.CaptureInput
import com.ar.dosarcusina.core.capture.CaptureAlternative
import com.ar.dosarcusina.core.capture.CaptureAlternativeSource
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureLineItem
import com.ar.dosarcusina.core.capture.CaptureNotice
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureRouter
import com.ar.dosarcusina.core.capture.CaptureSuggestion
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.capture.PhoneOnlyReading
import com.ar.dosarcusina.core.capture.ReadingArbiter
import com.ar.dosarcusina.core.capture.photoIsOnRequest
import com.ar.dosarcusina.core.capture.printedAddingMonths
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.subscriptions.SubscriptionMatcher
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.BinderSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.UUID

/** What is being re-read while the review stays on screen. */
enum class CaptureReread {
    PAGES,
    CLOUD,
}

/** Review model edited on [CaptureReviewView] before [CaptureFilingPort.prepare] and [CaptureFilingPort.file]. */
data class CaptureReviewState(
    val id: UUID = UUID.randomUUID(),
    val result: CaptureResult,
    val kind: CaptureDocumentKind,
    val title: String,
    val fields: List<Field>,
    val destination: CaptureDestination,
    val newAssetName: String,
    val remindsToPay: Boolean,
    val filesAsPersonalDocument: Boolean = false,
    val keepsPhotoOnRequest: Boolean = false,
    val turnsOnDirectDebit: Boolean = false,
    val isAnotherBill: Boolean = false,
    val placeConfirmed: Boolean = false,
    val placeEdited: Boolean = false,
    val staysOnPhone: Boolean = false,
    val suggested: Suggested,
    val kindAlternatives: List<CaptureAlternative<CaptureDocumentKind>>,
    val chosenKind: CaptureAlternative<CaptureDocumentKind>? = null,
    val kindEdited: Boolean = false,
) {
    data class Field(
        val key: String,
        val value: CaptureValue?,
        val confidence: Double,
        val sourceText: String?,
        val tier: CaptureTier,
        val alternatives: List<CaptureAlternative<CaptureValue>> = emptyList(),
        val isEdited: Boolean = false,
        val chosenSource: CaptureAlternativeSource? = null,
    ) {
        val label: String get() = CaptureMapping.label(key)

        val captureField: CaptureField?
            get() = value?.let { CaptureField(key, it, confidence, sourceText, tier) }

        val needsCheck: Boolean get() = captureField?.needsCheck ?: false

        fun confirmed(newValue: CaptureValue?): Field = copy(
            value = newValue,
            confidence = 1.0,
            tier = CaptureTier.DETERMINISTIC,
            isEdited = true,
            chosenSource = null,
            alternatives = alternatives.filter { it.value != newValue },
        )

        fun using(alternative: CaptureAlternative<CaptureValue>): Field {
            val shownSource = if (isEdited) chosenSource else captureField?.let(ReadingArbiter::source)
            val shownValue = value
            val updated = confirmed(alternative.value).copy(chosenSource = alternative.source)
            val nextAlts = if (shownValue != null && shownSource != null && shownValue != alternative.value) {
                val replaced = CaptureAlternative(shownValue, shownSource)
                if (replaced in updated.alternatives) updated.alternatives else updated.alternatives + replaced
            } else {
                updated.alternatives
            }
            return updated.copy(alternatives = nextAlts)
        }
    }

    data class Suggested(
        val kind: CaptureDocumentKind,
        val title: String,
        val destination: CaptureDestination,
        val newAssetName: String,
        val remindsToPay: Boolean,
        val fields: Map<String, CaptureValue>,
        val placeCheck: SubscriptionMatcher.HouseCheck? = null,
    )

    val visibleFields: List<Field>
        get() {
            val keys = fields.mapTo(mutableSetOf()) { it.key }
            val order = CaptureMapping.reviewOrder.withIndex().associate { it.value to it.index }
            return fields.withIndex()
                .filter { CaptureMapping.isShownInReview(it.value.key, keys) }
                .sortedWith(
                    compareBy<IndexedValue<Field>> { order[it.value.key] ?: (FALLBACK_ORDER_BASE + it.index) }
                        .thenBy { it.index },
                )
                .map { it.value }
        }

    val asksForBackPage: Boolean
        get() = kind.profile.hasMachineReadableBack && CaptureNotice.IdentityBackMissing in result.notices

    val lineItems: List<CaptureLineItem>
        get() = value(CaptureFieldKeys.LINE_ITEMS)?.lineItems.orEmpty()

    fun withLineItems(items: List<CaptureLineItem>): CaptureReviewState {
        val idx = fields.indexOfFirst { it.key == CaptureFieldKeys.LINE_ITEMS }
        val nextFields = fields.toMutableList()
        when {
            idx >= 0 && items.isEmpty() -> nextFields.removeAt(idx)
            idx >= 0 -> nextFields[idx] = nextFields[idx].confirmed(CaptureValue.LineItems(items))
            items.isNotEmpty() -> nextFields.add(
                Field(
                    key = CaptureFieldKeys.LINE_ITEMS,
                    value = null,
                    confidence = 1.0,
                    sourceText = null,
                    tier = CaptureTier.DETERMINISTIC,
                ).confirmed(CaptureValue.LineItems(items)),
            )
        }
        return copy(fields = nextFields)
    }

    val showsLineItems: Boolean
        get() = lineItems.isNotEmpty() ||
            (
                kind.profile.carriesLineItems &&
                    kind.profile.filing != com.ar.dosarcusina.core.capture.CaptureFiling.KEEP_ONLY
                )

    fun value(key: String): CaptureValue? = fields.firstOrNull { it.key == key }?.value

    val valuesByKey: Map<String, CaptureValue>
        get() = fields.mapNotNull { f -> f.value?.let { f.key to it } }.toMap()

    val minimumPeriodEnd: CalendarDay?
        get() {
            fun edited(key: String) = fields.any { it.key == key && it.isEdited }
            val printed = value(CaptureFieldKeys.MINIMUM_PERIOD_END)?.day
            val worked = run {
                val start = value(CaptureFieldKeys.START_DATE)?.day ?: return@run null
                val months = (value(CaptureFieldKeys.MINIMUM_MONTHS) as? CaptureValue.NumberValue)?.value?.toInt()
                    ?: return@run null
                start.printedAddingMonths(months)
            }
            val termsEdited = edited(CaptureFieldKeys.START_DATE) || edited(CaptureFieldKeys.MINIMUM_MONTHS)
            return if (printed != null && (edited(CaptureFieldKeys.MINIMUM_PERIOD_END) || !termsEdited)) {
                printed
            } else {
                worked ?: printed
            }
        }

    val validityEnd: CalendarDay?
        get() {
            if (kind.profile.deadlineField != CaptureFieldKeys.EXPIRY_DATE) return null
            if (value(CaptureFieldKeys.EXPIRY_DATE) != null) return null
            val issued = value(CaptureFieldKeys.ISSUE_DATE)?.day ?: return null
            return DocumentTypeCatalog.builtIn.validUntil(
                issued,
                kind.profile.documentType,
                value(CaptureFieldKeys.DOCUMENT_VARIANT)?.text,
            )
        }

    val reminderDay: CalendarDay?
        get() {
            val key = kind.profile.deadlineField ?: return null
            if (key == CaptureFieldKeys.MINIMUM_PERIOD_END) return minimumPeriodEnd
            return value(key)?.day ?: validityEnd
        }

    val documentDay: CalendarDay?
        get() = kind.profile.documentDateFields.firstNotNullOfOrNull { value(it)?.day }

    val validUntil: CalendarDay?
        get() {
            val key = kind.profile.deadlineField
            return if (key == CaptureFieldKeys.EXPIRY_DATE || key == CaptureFieldKeys.WARRANTY_UNTIL) {
                reminderDay
            } else {
                null
            }
        }

    val photoIsOnRequest: Boolean get() = result.photoIsOnRequest(asKind = kind)

    val keepsPhoto: Boolean get() = !photoIsOnRequest || keepsPhotoOnRequest

    val addableKeys: List<String>
        get() {
            val present = fields.mapTo(mutableSetOf()) { it.key }
            val expected = kind.profile.expectedKeys.distinct()
            val codes = ServiceKind.codes(value(CaptureFieldKeys.SERVICE_KIND)?.text)
            return expected.filter { key ->
                key !in present &&
                    kind.profile.allows(key) &&
                    key != CaptureFieldKeys.LINE_ITEMS &&
                    key != CaptureFieldKeys.SERVICE_KIND &&
                    CaptureMapping.isShownInReview(key, present + key) &&
                    (SubscriptionCode.ofCaptureKey(key)?.let { it in codes } ?: true)
            }
        }

    val currentFields: List<CaptureField>
        get() = fields.mapNotNull { it.captureField }

    val suggestions: List<CaptureSuggestion>
        get() = if (kind == result.kind) {
            result.suggestions
        } else {
            CaptureRouter.route(kind, 1.0, currentFields).suggestions
        }

    val placeCheck: SubscriptionMatcher.HouseCheck?
        get() = if (!placeConfirmed && destination == suggested.destination) suggested.placeCheck else null

    val placeAddressKey: String
        get() = CaptureMapping.homeAddressKeys.firstOrNull { it in kind.profile.expectedKeys }
            ?: CaptureFieldKeys.SUPPLY_ADDRESS

    val hasPersonsChanges: Boolean
        get() {
            val proposed = suggested.fields
            val valueChanged = fields.any { it.value != proposed[it.key] } ||
                proposed.keys.any { key -> fields.none { it.key == key } }
            return valueChanged ||
                kindEdited ||
                placeEdited ||
                title != suggested.title ||
                newAssetName != suggested.newAssetName ||
                remindsToPay != suggested.remindsToPay ||
                keepsPhotoOnRequest ||
                turnsOnDirectDebit ||
                isAnotherBill
        }

    val mainTier: CaptureTier?
        get() = fields.groupingBy { it.tier }.eachCount().maxByOrNull { it.value }?.key

    val usedCloudModel: Boolean get() = result.readWithCloudModel

    val providerMayRead: Boolean
        get() = !staysOnPhone &&
            !PhoneOnlyReading.isPhoneOnly(kind) &&
            !PhoneOnlyReading.mayBeOne(result) &&
            kindAlternatives.none { PhoneOnlyReading.isPhoneOnly(it.value) }

    fun updatingField(key: String, update: (Field) -> Field): CaptureReviewState =
        copy(fields = fields.map { if (it.key == key) update(it) else it })

    fun addingEmptyField(key: String): CaptureReviewState {
        if (fields.any { it.key == key }) return this
        val added = Field(
            key = key,
            value = null,
            confidence = 1.0,
            sourceText = null,
            tier = CaptureTier.DETERMINISTIC,
            isEdited = true,
        )
        return copy(fields = fields + added)
    }

    fun choosingPlace(place: CaptureDestination): CaptureReviewState = copy(
        destination = place,
        placeConfirmed = true,
        placeEdited = placeEdited || place != destination,
    )

    fun choosingKind(
        newKind: CaptureDocumentKind,
        fromAlternative: CaptureAlternative<CaptureDocumentKind>? = null,
        processingPort: CaptureProcessingPort,
        filingPort: CaptureFilingPort,
        snap: BinderSnapshot,
    ): CaptureReviewState {
        if (newKind == kind && fromAlternative == null) return this
        val previous = if (fromAlternative != null) {
            usingKindAlternative(fromAlternative).copy(kindEdited = true)
        } else {
            copy(kind = newKind, kindEdited = true)
        }
        val reinterpreted = processingPort.reinterpret(result, previous.kind)
        val fresh = fromResult(reinterpreted, filingPort, snap)
        val merged = fresh.carryingEdits(previous = previous, filingPort = filingPort, snap = snap)
        return merged.copy(
            fields = merged.fields.filter { merged.kind.profile.allows(it.key) },
            kindAlternatives = previous.kindAlternatives.filter { it.value != previous.kind },
            chosenKind = previous.chosenKind,
        )
    }

    private fun usingKindAlternative(alternative: CaptureAlternative<CaptureDocumentKind>): CaptureReviewState {
        val replaced = when {
            kind == suggested.kind && kind == result.kind -> CaptureAlternative(kind, result.kindSource)
            chosenKind != null && chosenKind.value == kind -> chosenKind
            else -> null
        }
        val nextAlts = kindAlternatives.filter { it != alternative }.toMutableList()
        if (replaced != null && replaced.value != alternative.value && replaced !in nextAlts) {
            nextAlts.add(replaced)
        }
        return copy(
            kind = alternative.value,
            chosenKind = alternative,
            kindAlternatives = nextAlts,
        )
    }

    fun carryingEdits(
        previous: CaptureReviewState,
        filingPort: CaptureFilingPort,
        snap: BinderSnapshot,
    ): CaptureReviewState {
        val before = previous.suggested
        var merged = copy(fields = carryFieldEdits(previous))
        if (previous.kindEdited || previous.kind != before.kind) {
            val readAlt = CaptureAlternative(merged.kind, merged.result.kindSource)
            val combinedAlts = (listOf(readAlt) + merged.kindAlternatives)
                .filter { it.source !is CaptureAlternativeSource.Phone && it.value != previous.kind }
                .distinctBy { it.value }
            merged = merged.copy(
                kindEdited = true,
                kind = previous.kind,
                kindAlternatives = combinedAlts,
            ).reapplyingKindDependencies(filingPort, snap)
        }
        if (previous.title != before.title) merged = merged.copy(title = previous.title)
        if (previous.destination != before.destination || previous.placeConfirmed) {
            merged = merged.copy(destination = previous.destination)
        }
        if (previous.newAssetName != before.newAssetName) merged = merged.copy(newAssetName = previous.newAssetName)
        if (previous.remindsToPay != before.remindsToPay) merged = merged.copy(remindsToPay = previous.remindsToPay)

        return merged.copy(
            filesAsPersonalDocument = previous.filesAsPersonalDocument,
            keepsPhotoOnRequest = previous.keepsPhotoOnRequest,
            turnsOnDirectDebit = previous.turnsOnDirectDebit,
            isAnotherBill = previous.isAnotherBill,
            placeConfirmed = merged.placeConfirmed || previous.placeConfirmed,
            placeEdited = merged.placeEdited || previous.placeEdited,
            staysOnPhone = previous.staysOnPhone,
        )
    }

    private fun carryFieldEdits(previous: CaptureReviewState): List<Field> {
        val before = previous.suggested
        val mergedFields = fields.toMutableList()
        for (prevField in previous.fields) {
            if (!prevField.isEdited && prevField.value == before.fields[prevField.key]) continue
            val idx = mergedFields.indexOfFirst { it.key == prevField.key }
            if (idx >= 0) {
                val freshField = mergedFields[idx]
                val offered = buildList {
                    freshField.captureField?.let { add(CaptureAlternative(it.value, ReadingArbiter.source(it))) }
                    addAll(result.alternatives(prevField.key))
                }.filter { alt ->
                    alt.source !is CaptureAlternativeSource.Phone && alt.value != prevField.value
                }.distinctBy { it.value }
                mergedFields[idx] = prevField.copy(isEdited = true, alternatives = offered)
            } else {
                mergedFields.add(prevField.copy(isEdited = true, alternatives = emptyList()))
            }
        }
        for (key in before.fields.keys) {
            if (previous.fields.none { it.key == key && it.value != null }) {
                val idx = mergedFields.indexOfFirst { it.key == key }
                if (idx >= 0) mergedFields[idx] = mergedFields[idx].copy(value = null)
            }
        }
        return mergedFields
    }

    private fun reapplyingKindDependencies(
        filingPort: CaptureFilingPort,
        snap: BinderSnapshot,
    ): CaptureReviewState {
        var next = this
        var nextSuggested = suggested
        if (next.remindsToPay == suggested.remindsToPay) {
            val bill = next.kind.profile.isBill
            next = next.copy(remindsToPay = bill)
            nextSuggested = nextSuggested.copy(remindsToPay = bill)
        }
        val values = next.valuesByKey
        if (next.destination == suggested.destination && !next.placeConfirmed) {
            val (dest, check) = filingPort.suggestPlace(next.kind, next.suggestions, next.currentFields, snap)
            next = next.copy(destination = dest)
            nextSuggested = nextSuggested.copy(destination = dest, placeCheck = check)
        }
        if (next.title == suggested.title) {
            val defTitle = CaptureMapping.defaultTitle(next.kind, values)
            next = next.copy(title = defTitle)
            nextSuggested = nextSuggested.copy(title = defTitle)
        }
        if (next.newAssetName == suggested.newAssetName) {
            val defName = defaultAssetName(next.kind, values)
            next = next.copy(newAssetName = defName)
            nextSuggested = nextSuggested.copy(newAssetName = defName)
        }
        return next.copy(suggested = nextSuggested)
    }

    companion object {
        private const val FALLBACK_ORDER_BASE = 100

        fun defaultAssetName(kind: CaptureDocumentKind, values: Map<String, CaptureValue>): String {
            val holder = CaptureMapping.holderName(values)
            val title = CaptureMapping.defaultTitle(kind, values)
            return when (val rule = kind.profile.sectionName) {
                com.ar.dosarcusina.core.capture.SectionNameRule.Title -> title
                com.ar.dosarcusina.core.capture.SectionNameRule.Holder -> holder ?: title
                com.ar.dosarcusina.core.capture.SectionNameRule.Vehicle -> {
                    val makeModel = listOfNotNull(
                        values[CaptureFieldKeys.MAKE]?.text,
                        values[CaptureFieldKeys.MODEL]?.text,
                    ).joinToString(" ").trim()
                    makeModel.ifEmpty { values[CaptureFieldKeys.LICENSE_PLATE]?.text ?: title }
                }
                com.ar.dosarcusina.core.capture.SectionNameRule.Subscription ->
                    values[CaptureFieldKeys.PROVIDER]?.text ?: title
                com.ar.dosarcusina.core.capture.SectionNameRule.Pet ->
                    values[CaptureFieldKeys.PET_NAME]?.text ?: title
                is com.ar.dosarcusina.core.capture.SectionNameRule.Fixed -> rule.value
            }
        }

        fun fromResult(
            result: CaptureResult,
            filingPort: CaptureFilingPort,
            snap: BinderSnapshot,
            preferredAssetId: UUID? = null,
            filesAsPersonalDocument: Boolean = false,
            staysOnPhone: Boolean = false,
        ): CaptureReviewState {
            val reviewFields = result.fields.map { field ->
                val settled = ReadingArbiter.standing(field) >= ReadingArbiter.Standing.CHECKED
                Field(
                    key = field.key,
                    value = field.value,
                    confidence = field.confidence,
                    sourceText = field.sourceText,
                    tier = field.tier,
                    alternatives = if (settled) {
                        emptyList()
                    } else {
                        result.alternatives(field.key).filter { it.value != field.value }
                    },
                )
            }
            val values = result.fields.associate { it.key to it.value }
            val title = CaptureMapping.defaultTitle(result.kind, values)
            val reminds = result.kind.profile.isBill
            val (suggestedDest, check) = filingPort.suggestPlace(result.kind, result.suggestions, result.fields, snap)
            val destination = preferredAssetId?.let { CaptureDestination.ExistingAsset(it) } ?: suggestedDest
            val newAssetName = defaultAssetName(result.kind, values)
            return CaptureReviewState(
                result = result,
                kind = result.kind,
                title = title,
                fields = reviewFields,
                destination = destination,
                newAssetName = newAssetName,
                remindsToPay = reminds,
                filesAsPersonalDocument = filesAsPersonalDocument,
                staysOnPhone = staysOnPhone,
                suggested = Suggested(
                    kind = result.kind,
                    title = title,
                    destination = destination,
                    newAssetName = newAssetName,
                    remindsToPay = reminds,
                    fields = values,
                    placeCheck = check,
                ),
                kindAlternatives = result.kindAlternatives.filter { it.value != result.kind },
            )
        }
    }
}

/** Phase of a capture session inside [CaptureCoordinator]. */
sealed interface CapturePhase {
    data object Idle : CapturePhase
    data object Reading : CapturePhase
    data class Read(val result: CaptureResult) : CapturePhase

    /**
     * The reading failed: with [refusal] when what was picked is refused for what it is (a file larger
     * than a document may be, text too long or not UTF-8: [CaptureInput.InputError]), which trying
     * again won't change; without it for a reading that may work the next time.
     */
    data class Failed(val refusal: String? = null) : CapturePhase
}

/**
 * What the place a capture goes to says about sending its page to the AI provider: whether it is
 * locked, or under a lock ([isProtected]), and whether its values are read on the phone only
 * ([staysOnPhone]). Worked out from the review and the binder as they are just before a page is sent.
 */
data class ProviderSending(val isProtected: Boolean, val staysOnPhone: Boolean) {
    companion object {
        /** A place that asks nothing before sending. */
        val OPEN = ProviderSending(isProtected = false, staysOnPhone = false)
    }
}

/**
 * Coordinates one capture session from picked payload -> on-device reading -> optional
 * BYOK AI second opinion (automatic or on-demand) -> multi-page additions -> close/cancel.
 * It holds the app's [context] and runs in a [scope] of its own, never a screen's, so a reading,
 * and a page being sent to the AI provider, go on while Android makes the screen again and are
 * never sent twice; they stop for good when the capture ends ([close]). Whether a page may be sent
 * is asked of [sending] just before it is.
 */
class CaptureCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val processingPort: CaptureProcessingPort,
    private val aiSettings: AISettingsStore,
    private val cloudExtractor: CloudCaptureExtractor,
    private val ownerId: UUID? = null,
    private val lessons: LessonBook = LessonBook.EMPTY,
    private val sending: () -> ProviderSending = { ProviderSending.OPEN },
    /**
     * Each new reading, told before anything is asked about it ([isFirst] for the one a start makes, else
     * one with pages added or the AI provider's): its review is made or updated from it first, so whether
     * a page may be sent ([sending]) is asked of the place that review proposes.
     */
    private val onReading: (result: CaptureResult, isFirst: Boolean) -> Unit = { _, _ -> },
) {
    private val _phase = MutableStateFlow<CapturePhase>(CapturePhase.Idle)
    val phase: StateFlow<CapturePhase> = _phase.asStateFlow()

    private val _rereading = MutableStateFlow<CaptureReread?>(null)
    val rereading: StateFlow<CaptureReread?> = _rereading.asStateFlow()

    private val _rereadResult = MutableStateFlow<CaptureResult?>(null)
    val rereadResult: StateFlow<CaptureResult?> = _rereadResult.asStateFlow()

    private val _readAgainError = MutableStateFlow<String?>(null)
    val readAgainError: StateFlow<String?> = _readAgainError.asStateFlow()

    private val _cloudFailureMessage = MutableStateFlow<String?>(null)
    val cloudFailureMessage: StateFlow<String?> = _cloudFailureMessage.asStateFlow()

    private val _asksToSendToProvider = MutableStateFlow(false)
    val asksToSendToProvider: StateFlow<Boolean> = _asksToSendToProvider.asStateFlow()

    private val _previewPages = MutableStateFlow<List<ByteArray>>(emptyList())
    val previewPages: StateFlow<List<ByteArray>> = _previewPages.asStateFlow()

    var currentPayload: CapturePayload? = null
        private set

    private var hasAnsweredSending = false
    private var activeJob: Job? = null

    /** The pages the reading shown now staged: held until a newer reading replaces them or the session ends. */
    private val staged = CapturePageHolding(processingPort::release)

    /** Holds [result]'s pages, letting go of the ones an earlier reading staged (iOS `Holdings`). */
    private fun hold(result: CaptureResult) = staged.hold(result.document)

    /** A save reads [document]'s pages now: they are the save's until it ends ([giveBack]). */
    fun lend(document: CapturedDocumentRef?) = staged.lend(document)

    /** The save that read the pages ended: [saved] when it filed them. */
    fun giveBack(saved: Boolean) = staged.giveBack(saved)

    fun start(payload: CapturePayload) {
        if (_phase.value is CapturePhase.Reading) return
        currentPayload = payload
        _phase.value = CapturePhase.Reading
        _rereadResult.value = null
        _readAgainError.value = null
        _cloudFailureMessage.value = null
        _asksToSendToProvider.value = false
        hasAnsweredSending = false

        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                val pages = processingPort.previewPages(context, payload)
                _previewPages.value = pages
                val result = processingPort.process(context, payload, ownerId, lessons)
                hold(result)
                onReading(result, true)
                _phase.value = CapturePhase.Read(result)
                afterInitialReading(result)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (refused: CaptureInput.InputError) {
                _phase.value = CapturePhase.Failed(refused.message)
            } catch (_: Throwable) {
                _phase.value = CapturePhase.Failed()
            }
        }
    }

    private fun afterInitialReading(result: CaptureResult) {
        val place = sending()
        when (aiSettings.automaticReading(result, place.isProtected, place.staysOnPhone)) {
            AISettingsStore.AutomaticReading.NONE -> Unit
            AISettingsStore.AutomaticReading.READ -> readWithCloud(sensitiveConfirmed = false)
            AISettingsStore.AutomaticReading.ASK_FIRST -> {
                if (!hasAnsweredSending) _asksToSendToProvider.value = true
            }
        }
    }

    fun answerSending(send: Boolean) {
        _asksToSendToProvider.value = false
        hasAnsweredSending = true
        if (send) readWithCloud(sensitiveConfirmed = true)
    }

    fun readWithCloud(sensitiveConfirmed: Boolean = false) {
        if (_rereading.value != null) return
        val payload = currentPayload ?: return
        val current = _rereadResult.value ?: (_phase.value as? CapturePhase.Read)?.result ?: return
        // A shortcut: what stays on the phone is never read again. The rest is asked once the picture is ready.
        if (sending().staysOnPhone || PhoneOnlyReading.mayBeOne(current)) return

        _readAgainError.value = null
        _cloudFailureMessage.value = null
        _asksToSendToProvider.value = false
        _rereading.value = CaptureReread.CLOUD

        activeJob?.cancel()
        activeJob = scope.launch {
            runCloudRead(current, payload, sensitiveConfirmed)
        }
    }

    private suspend fun runCloudRead(
        current: CaptureResult,
        payload: CapturePayload,
        sensitiveConfirmed: Boolean,
    ) {
        try {
            val jpeg = processingPort.firstPageJpeg(context, payload)
            // Asked right before sending: a place changed or locked while the picture was made counts.
            val place = sending()
            when (
                val outcome = cloudExtractor.readSecondOpinion(
                    current = current,
                    firstPageJpeg = jpeg,
                    staysOnPhone = place.staysOnPhone,
                    isSensitiveOrProtected = place.isProtected,
                    sensitiveConfirmed = sensitiveConfirmed,
                )
            ) {
                is CloudExtractionOutcome.Merged -> {
                    hasAnsweredSending = true
                    hold(outcome.result)
                    onReading(outcome.result, false)
                    _rereadResult.value = outcome.result
                }
                CloudExtractionOutcome.BlockedPhoneOnly -> Unit
                CloudExtractionOutcome.NeedsSensitiveConfirmation -> {
                    _asksToSendToProvider.value = true
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: AIProviderException) {
            _cloudFailureMessage.value = err.error.message(aiSettings.provider)
        } catch (err: IOException) {
            _cloudFailureMessage.value = AIProviderError.fromTransport(err).message(aiSettings.provider)
        } catch (err: SecurityException) {
            _cloudFailureMessage.value = AIProviderError.fromTransport(err).message(aiSettings.provider)
        } catch (err: SerializationException) {
            _cloudFailureMessage.value = AIProviderError.fromTransport(err).message(aiSettings.provider)
        } catch (err: IllegalArgumentException) {
            _cloudFailureMessage.value = AIProviderError.fromTransport(err).message(aiSettings.provider)
        } catch (err: IllegalStateException) {
            _cloudFailureMessage.value = AIProviderError.fromTransport(err).message(aiSettings.provider)
        } finally {
            _rereading.value = null
        }
    }

    fun addPages(added: CapturePayload) {
        if (_rereading.value != null) return
        val existing = currentPayload ?: return
        val combined = processingPort.appendPages(existing, added) ?: return
        _readAgainError.value = null
        _cloudFailureMessage.value = null
        _rereading.value = CaptureReread.PAGES

        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                val pages = processingPort.previewPages(context, combined)
                _previewPages.value = pages
                val result = processingPort.process(context, combined, ownerId, lessons)
                hold(result)
                currentPayload = combined
                onReading(result, false)
                _rereadResult.value = result
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                _readAgainError.value = CaptureReviewWording.retryPhotoMessage()
            } finally {
                _rereading.value = null
            }
        }
    }

    /**
     * Ends the session: stops any reading and lets go of the pages it staged (kept ones are in the
     * binder), unless a save reads them, which lets go of them when it ends.
     */
    fun close() {
        activeJob?.cancel()
        activeJob = null
        staged.close()
    }
}
