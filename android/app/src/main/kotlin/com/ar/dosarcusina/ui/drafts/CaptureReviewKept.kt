package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.drafts.DraftCodec
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.DraftReader
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureLineItem
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.withoutCardNumbers
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.ui.capture.CaptureDestination
import com.ar.dosarcusina.ui.capture.CaptureFilingPort
import com.ar.dosarcusina.ui.capture.CaptureProcessingPort
import com.ar.dosarcusina.ui.capture.CaptureReviewState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * What a capture's review keeps in a draft, as the iOS app's `CaptureReviewDraft`: only what the person
 * changed. The document waits in De verificat ([com.ar.dosarcusina.ui.capture.UnsavedCapture]) and is read
 * again when it is opened, so their changes are laid over that reading ([puttingBack]).
 */
internal data class CaptureReviewKept(
    val kind: CaptureDocumentKind?,
    val edits: List<Edit>,
    /** Values taken out of the review altogether. */
    val removed: List<String>,
    val title: String?,
    /** The place the person chose, even the one suggested. */
    val place: CaptureDestination?,
    val newSectionName: String?,
    val remindsToPay: Boolean?,
    val keepsPhotoOnRequest: Boolean,
    val turnsOnDirectDebit: Boolean,
    val isAnotherBill: Boolean,
) {
    /** A value as the person left it: typed, chosen, added, or cleared. */
    data class Edit(val key: String, val value: CaptureValue?)

    /**
     * As kept: a review holds no code; its words with card numbers masked, as a save masks them, strictly
     * when the review says [shownKind] is a bank card.
     */
    fun kept(shownKind: CaptureDocumentKind): DraftKept<CaptureReviewKept> {
        val strict = shownKind == CaptureDocumentKind.BANK_CARD
        return DraftKept(
            copy(
                edits = edits.map { it.copy(value = it.value?.withoutCardNumbers(it.key, strict)) },
                title = title?.let { PaymentCardNumbers.redact(it, strict = strict) },
                newSectionName = newSectionName?.let { PaymentCardNumbers.redact(it, strict = strict) },
            ),
        )
    }

    /**
     * The person's changes over [fresh], the page as it is read now: their kind first (the page is read
     * again as it), then their values, title and place. A section or a category gone since is left out.
     */
    fun puttingBack(
        fresh: CaptureReviewState,
        processingPort: CaptureProcessingPort,
        filingPort: CaptureFilingPort,
        snap: BinderSnapshot,
    ): CaptureReviewState {
        val asKind = if (kind == null || kind == fresh.kind) {
            fresh
        } else {
            fresh.choosingKind(kind, processingPort = processingPort, filingPort = filingPort, snap = snap)
        }
        val edited = edits.filter { asKind.kind.profile.allows(it.key) }.fold(asKind) { review, edit ->
            review.addingEmptyField(edit.key).updatingField(edit.key) { it.confirmed(edit.value) }
        }
        val placed = place?.takeIf { isThere(it, snap) }?.let(edited::choosingPlace) ?: edited
        return placed.copy(
            fields = placed.fields.filter { it.key !in removed },
            title = title ?: placed.title,
            newAssetName = newSectionName ?: placed.newAssetName,
            remindsToPay = remindsToPay ?: placed.remindsToPay,
            keepsPhotoOnRequest = keepsPhotoOnRequest,
            turnsOnDirectDebit = turnsOnDirectDebit,
            isAnotherBill = isAnotherBill,
        )
    }

    private fun isThere(place: CaptureDestination, snap: BinderSnapshot): Boolean = when (place) {
        CaptureDestination.None -> true
        is CaptureDestination.ExistingAsset -> snap.all(Tables.assets).any { it.id == place.assetId }
        is CaptureDestination.NewAsset -> snap.all(Tables.templates).any { it.key == place.templateKey }
    }

    companion object {
        private const val KIND = "kind"
        private const val EDITS = "edits"
        private const val KEY = "key"
        private const val VALUE = "value"
        private const val REMOVED = "removed"
        private const val TITLE = "title"
        private const val PLACE = "place"
        private const val SECTION = "section"
        private const val CATEGORY = "category"
        private const val NEW_SECTION_NAME = "newSectionName"
        private const val REMINDS_TO_PAY = "remindsToPay"
        private const val KEEPS_PHOTO = "keepsPhotoOnRequest"
        private const val DIRECT_DEBIT = "turnsOnDirectDebit"
        private const val ANOTHER_BILL = "isAnotherBill"

        fun of(review: CaptureReviewState): CaptureReviewKept {
            val proposed = review.suggested
            val present = review.fields.map { it.key }.toSet()
            return CaptureReviewKept(
                kind = review.kind.takeIf { review.kindEdited || it != proposed.kind },
                edits = review.fields.filter { it.isEdited || it.value != proposed.fields[it.key] }
                    .map { Edit(it.key, it.value) },
                removed = proposed.fields.keys.filter { it !in present }.sorted(),
                title = review.title.takeIf { it != proposed.title },
                place = review.destination.takeIf { review.placeConfirmed },
                newSectionName = review.newAssetName.takeIf { it != proposed.newAssetName },
                remindsToPay = review.remindsToPay.takeIf { it != proposed.remindsToPay },
                keepsPhotoOnRequest = review.keepsPhotoOnRequest,
                turnsOnDirectDebit = review.turnsOnDirectDebit,
                isAnotherBill = review.isAnotherBill,
            )
        }

        val codec = DraftCodec<CaptureReviewKept>(
            write = { draft ->
                buildJsonObject {
                    put(KIND, draft.kind?.raw)
                    put(EDITS, JsonArray(draft.edits.map { write(it) }))
                    put(REMOVED, JsonArray(draft.removed.map { JsonPrimitive(it) }))
                    put(TITLE, draft.title)
                    draft.place?.let { put(PLACE, write(it)) }
                    put(NEW_SECTION_NAME, draft.newSectionName)
                    put(REMINDS_TO_PAY, draft.remindsToPay)
                    put(KEEPS_PHOTO, draft.keepsPhotoOnRequest)
                    put(DIRECT_DEBIT, draft.turnsOnDirectDebit)
                    put(ANOTHER_BILL, draft.isAnotherBill)
                }
            },
            read = { read ->
                CaptureReviewKept(
                    kind = read.text(KIND)?.let { CaptureDocumentKind.ofRaw(it) },
                    edits = read.objects(EDITS).mapNotNull { readEdit(it) },
                    removed = read.texts(REMOVED),
                    title = read.text(TITLE),
                    place = read.child(PLACE)?.let { readPlace(it) },
                    newSectionName = read.text(NEW_SECTION_NAME),
                    remindsToPay = read.flagOrNull(REMINDS_TO_PAY),
                    keepsPhotoOnRequest = read.flag(KEEPS_PHOTO),
                    turnsOnDirectDebit = read.flag(DIRECT_DEBIT),
                    isAnotherBill = read.flag(ANOTHER_BILL),
                )
            },
        )

        private fun write(edit: Edit): JsonObject = buildJsonObject {
            put(KEY, edit.key)
            edit.value?.let { put(VALUE, CaptureValueKept.write(it)) }
        }

        /** An edit as kept; one whose value this version can't read is left out, never read as cleared. */
        private fun readEdit(read: DraftReader): Edit? {
            val key = read.text(KEY) ?: return null
            val kept = read.child(VALUE) ?: return Edit(key, null)
            return CaptureValueKept.read(kept)?.let { Edit(key, it) }
        }

        private fun write(place: CaptureDestination): JsonObject = buildJsonObject {
            when (place) {
                CaptureDestination.None -> Unit
                is CaptureDestination.ExistingAsset -> put(SECTION, place.assetId.toString())
                is CaptureDestination.NewAsset -> put(CATEGORY, place.templateKey)
            }
        }

        private fun readPlace(read: DraftReader): CaptureDestination? {
            val section = read.text(SECTION)
            val category = read.text(CATEGORY)
            return when {
                section != null ->
                    runCatching { UUID.fromString(section) }.getOrNull()?.let { CaptureDestination.ExistingAsset(it) }
                category != null -> CaptureDestination.NewAsset(category)
                else -> CaptureDestination.None
            }
        }
    }
}

/** A value of a review as a draft writes it: what it is, and its parts, each in its machine form. */
private object CaptureValueKept {
    private const val TYPE = "type"
    private const val VALUE = "value"
    private const val CURRENCY = "currency"
    private const val UNIT = "unit"
    private const val DESCRIPTION = "description"
    private const val QUANTITY = "quantity"
    private const val COMPONENT = "component"
    private const val LABOUR = "isLabour"

    private const val TEXT = "text"
    private const val DAY = "day"
    private const val MONEY = "money"
    private const val NUMBER = "number"
    private const val METRIC = "metric"
    private const val ITEMS = "lineItems"

    fun write(value: CaptureValue): JsonObject = buildJsonObject {
        when (value) {
            is CaptureValue.Text -> {
                put(TYPE, TEXT)
                put(VALUE, value.value)
            }
            is CaptureValue.Day -> {
                put(TYPE, DAY)
                put(VALUE, value.value.isoString)
            }
            is CaptureValue.MoneyValue -> {
                put(TYPE, MONEY)
                putMoney(value.value)
            }
            is CaptureValue.NumberValue -> {
                put(TYPE, NUMBER)
                put(VALUE, value.value.toPlainString())
            }
            is CaptureValue.Metric -> {
                put(TYPE, METRIC)
                put(VALUE, value.value.toPlainString())
                put(UNIT, value.unit.key)
            }
            is CaptureValue.LineItems -> {
                put(TYPE, ITEMS)
                put(ITEMS, JsonArray(value.items.map { write(it) }))
            }
        }
    }

    fun read(kept: DraftReader): CaptureValue? = when (kept.text(TYPE)) {
        TEXT -> kept.text(VALUE)?.let { CaptureValue.Text(it) }
        DAY -> kept.day(VALUE)?.let { CaptureValue.Day(it) }
        MONEY -> money(kept)?.let { CaptureValue.MoneyValue(it) }
        NUMBER -> kept.decimal(VALUE)?.let { CaptureValue.NumberValue(it) }
        METRIC -> kept.decimal(VALUE)?.let { value ->
            MeasurementUnit.of(kept.text(UNIT))?.let { CaptureValue.Metric(value, it) }
        }
        ITEMS -> CaptureValue.LineItems(kept.objects(ITEMS).map { lineItem(it) })
        else -> null
    }

    private fun write(item: CaptureLineItem): JsonObject = buildJsonObject {
        put(DESCRIPTION, item.description)
        put(QUANTITY, item.quantity?.toPlainString())
        item.amount?.let { putMoney(it) }
        put(COMPONENT, item.componentKey)
        put(LABOUR, item.isLabour)
    }

    private fun lineItem(kept: DraftReader) = CaptureLineItem(
        description = kept.text(DESCRIPTION).orEmpty(),
        quantity = kept.decimal(QUANTITY),
        amount = money(kept),
        componentKey = kept.text(COMPONENT),
        isLabour = kept.flag(LABOUR),
    )

    private fun JsonObjectBuilder.putMoney(money: Money) {
        put(VALUE, money.amount.toPlainString())
        put(CURRENCY, money.currency)
    }

    private fun money(kept: DraftReader): Money? =
        kept.decimal(VALUE)?.let { Money(it, kept.text(CURRENCY) ?: Money.DEFAULT_CURRENCY) }
}
