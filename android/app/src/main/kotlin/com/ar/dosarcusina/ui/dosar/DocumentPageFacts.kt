@file:Suppress("TooManyFunctions") // Document summary, holder grouping, papers, facts, and replacement logic.

package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.catalog.noun
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.text.StandardOrder
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.AttachmentPage
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.validUntil
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.ui.ds.Clipboard

private const val TYPE_PHONE = "phone"
private const val BANK_CARD_TYPE = "documentType.bankCard"
private const val CARD_NETWORK_PREFIX = "cardNetwork."
private const val ROLE_IDENTIFIER = "identifier"
private const val ROLE_SUBTITLE = "subtitle"
private const val ROLE_KEY_FACT = "keyFact"
private const val ROLE_EXPIRY_DATE = "expiryDate"
private const val ROLE_PURCHASE_DATE = "purchaseDate"
private const val ROLE_PURCHASE_PRICE = "purchasePrice"
private const val ROLE_RETAILER = "retailer"
private const val ROLE_WARRANTY_UNTIL = "warrantyUntil"
private const val ROLE_START_DATE = "startDate"
private const val ROLE_LOCATION = "location"
private const val SPACE = " "
private const val COMMA_SEP = ", "
private const val FRONT_AND_BACK_PAGES = 2
private const val PDF_CONTENT_TYPE = "com.adobe.pdf"
private const val PDF_SUFFIX = ".pdf"

/** One line under a personal document row (`DocumentSummary`). */
object DocumentSummary {
    fun line(
        values: FieldValues,
        fields: List<FieldDefinition> = emptyList(),
        today: CalendarDay = DosarCalendar.today(),
    ): String? {
        val types = DocumentTypeCatalog.builtIn
        val typeKey = types.key(values[types.typeField]?.textValue)
        val expiry = values[DocumentFields.EXPIRY]?.dayValue
        if (typeKey != BANK_CARD_TYPE) {
            return expiry?.let { PocketWording.validity(it, today) }
        }
        val networkRaw = values[DocumentFields.CARD_NETWORK]?.textValue
        val networkLabel = fields.firstOrNull { it.key == DocumentFields.CARD_NETWORK }
            ?.let { networkRaw?.let { raw -> AppFieldFormatter.choiceLabel(it, raw) } }
            ?: networkRaw?.removePrefix(CARD_NETWORK_PREFIX)?.replaceFirstChar { it.uppercase() }
        val lastFour = values[DocumentFields.CARD_LAST_FOUR]?.textValue
            ?.let(PaymentCardNumbers::lastFour)
            ?.let { "${PaymentCardNumbers.MASK} $it" }
        val card = listOfNotNull(networkLabel, lastFour).joinToString(SPACE)
        val until = expiry?.let { day ->
            val short = DosarFormat.cardExpiry(day)
            if (day < today) Word.app("a expirat %@", Word.text(short)).written()
            else Word.app("expiră %@", Word.text(short)).written()
        }
        val parts = listOfNotNull(card.takeIf { it.isNotEmpty() }, until)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(COMMA_SEP)
    }
}

/** Grouping personal documents by household holder (`DocumentHolders`). */
data class DocumentHolderGroup(
    val id: String,
    val holder: Asset?,
    val title: String,
    val documents: List<Asset>,
)

object DocumentHolders {
    fun groups(
        snap: BinderSnapshot,
        templates: Map<String, CategoryTemplate>,
        categoryKey: String,
    ): List<DocumentHolderGroup> {
        val assets = snap.all(Tables.assets)
        val documents = assets.filter { it.templateKey == categoryKey }
        if (documents.isEmpty()) return emptyList()
        val byPk = assets.associateBy { it.pk }
        val groupedByHolder = LinkedHashMap<Long?, MutableList<Asset>>()
        for (doc in documents) groupedByHolder.getOrPut(doc.parent) { mutableListOf() }.add(doc)
        val holders = groupedByHolder.keys.mapNotNull { it?.let(byPk::get) }
            .sortedWith { a, b -> StandardOrder.compare(a.name, b.name) }
        val result = holders.map { holder ->
            val docs = DocumentPageFacts.currentFirst(snap, groupedByHolder[holder.pk].orEmpty(), templates)
            DocumentHolderGroup(holder.id.toString(), holder, holder.name, docs)
        }.toMutableList()
        val unfiled = groupedByHolder[null].orEmpty()
        if (unfiled.isNotEmpty()) {
            val sortedUnfiled = DocumentPageFacts.currentFirst(snap, unfiled, templates)
            result.add(DocumentHolderGroup("unfiled", null, Word.app("Fără titular").written(), sortedUnfiled))
        }
        return result
    }
}

/** A section's papers in Acte (`SectionPapers`), keeping record-only papers in Istoric. */
object SectionPapers {
    fun isRecordOnly(attachment: Attachment): Boolean =
        attachment.historyEntry != null && attachment.validUntil == null

    fun personal(snap: BinderSnapshot, asset: Asset, templates: Map<String, CategoryTemplate>): List<Asset> {
        val docKeys = templates.values.filter { it.behavior.role == Role.PERSONAL_DOCUMENT }.map { it.key }.toSet()
        return snap.all(Tables.assets)
            .filter { it.parent == asset.pk && it.templateKey in docKeys }
            .let { DocumentPageFacts.currentFirst(snap, it, templates) }
    }

    private fun allSectionAttachments(snap: BinderSnapshot, asset: Asset): List<Attachment> =
        snap.all(Tables.attachments)
            .filter { it.asset == asset.pk && !isRecordOnly(it) }
            .sortedByDescending { it.createdAt }

    fun listed(snap: BinderSnapshot, asset: Asset): List<Attachment> =
        allSectionAttachments(snap, asset).filter { !it.isArchived }

    fun archived(snap: BinderSnapshot, asset: Asset): List<Attachment> =
        allSectionAttachments(snap, asset).filter { it.isArchived }

    fun isEmpty(snap: BinderSnapshot, asset: Asset, templates: Map<String, CategoryTemplate>): Boolean =
        personal(snap, asset, templates).isEmpty() && allSectionAttachments(snap, asset).isEmpty()
}

/** Purchase info and key fact rows derived by field role (`AssetFacts`). */
data class PurchaseInfo(
    val date: CalendarDay?,
    val price: Money?,
    val retailer: String?,
    val warrantyUntil: CalendarDay?,
) {
    val isEmpty: Boolean get() = date == null && price == null && retailer == null && warrantyUntil == null

    fun isUnderWarranty(on: CalendarDay): Boolean? = warrantyUntil?.let { on <= it }
}

data class FactRow(
    val id: String,
    val label: String,
    val text: String,
    val isCallable: Boolean,
    val isSensitive: Boolean,
    val isCustom: Boolean,
    val isSecret: Boolean = false,
    val sealed: String? = null,
)

object AssetFacts {
    fun purchase(values: FieldValues, fields: List<FieldDefinition>): PurchaseInfo {
        fun firstOf(role: String): FieldValue? =
            fields.filter { it.role == role }.firstNotNullOfOrNull { values[it.key] }
        return PurchaseInfo(
            date = firstOf(ROLE_PURCHASE_DATE)?.dayValue,
            price = firstOf(ROLE_PURCHASE_PRICE)?.moneyValue,
            retailer = firstOf(ROLE_RETAILER)?.textValue,
            warrantyUntil = firstOf(ROLE_WARRANTY_UNTIL)?.dayValue,
        )
    }

    fun subtitle(values: FieldValues, fields: List<FieldDefinition>): String? {
        val parts = fields.filter { it.role == ROLE_SUBTITLE && it.applies(values) }
            .mapNotNull { field ->
                values[field.key]?.let { AppFieldFormatter.display(it, field) }?.takeIf { it.isNotBlank() }
            }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(SPACE)
    }

    fun text(role: String, values: FieldValues, fields: List<FieldDefinition>): String? =
        fields.filter { it.role == role && it.applies(values) }
            .firstNotNullOfOrNull { values[it.key]?.textValue?.takeIf { s -> s.isNotBlank() } }

    fun expiry(values: FieldValues, fields: List<FieldDefinition>): CalendarDay? =
        fields.filter { it.role == ROLE_EXPIRY_DATE }.firstNotNullOfOrNull { values[it.key]?.dayValue }

    fun startDate(values: FieldValues, fields: List<FieldDefinition>): CalendarDay? =
        fields.filter { it.role == ROLE_START_DATE }.firstNotNullOfOrNull { values[it.key]?.dayValue }

    fun factRows(
        values: FieldValues,
        customFacts: List<CustomFact>,
        fields: List<FieldDefinition>,
        leavingOut: Set<String> = emptySet(),
    ): List<FactRow> {
        val keyFacts = fields.filter {
            (it.role == ROLE_IDENTIFIER || it.role == ROLE_KEY_FACT) &&
                !it.isSecret &&
                it.key !in leavingOut &&
                it.applies(values)
        }.mapNotNull { field ->
            val value = values[field.key] ?: return@mapNotNull null
            val display = AppFieldFormatter.display(value, field)
            if (display.isBlank()) return@mapNotNull null
            FactRow(
                id = field.key,
                label = field.label,
                text = display,
                isCallable = field.type == TYPE_PHONE,
                isSensitive = field.isSensitive,
                isCustom = false,
            )
        }
        val free = customFacts.map { fact ->
            if (fact.isSecret) {
                FactRow(
                    id = fact.id.toString(),
                    label = fact.label,
                    text = SealedText.MASK,
                    isCallable = false,
                    isSensitive = true,
                    isCustom = true,
                    isSecret = true,
                    sealed = fact.value.takeIf { it.isNotEmpty() },
                )
            } else {
                FactRow(
                    id = fact.id.toString(),
                    label = fact.label,
                    text = fact.value,
                    isCallable = false,
                    isSensitive = fact.isSensitive,
                    isCustom = true,
                )
            }
        }
        return keyFacts + free
    }
}

/** Page facts, replacement detection, and display values for `PersonalDocumentPage` and `DocumentScreen`. */
object DocumentPageFacts {
    data class ValueRow(
        val key: String,
        val label: String,
        val text: String,
        val copies: Boolean,
        val isExpiry: Boolean,
    )

    data class ReplacementInfo(
        val blueprintKey: String,
        val title: String,
        val message: String,
        val addTitle: String,
        val deleteTitle: String?,
        val holdersDocumentType: String?,
    )

    fun isPdf(attachment: Attachment): Boolean =
        attachment.contentType.equals(PDF_CONTENT_TYPE, ignoreCase = true) ||
            attachment.fileName.lowercase().endsWith(PDF_SUFFIX)

    fun hasVisualContent(snap: BinderSnapshot, attachment: Attachment): Boolean =
        attachment.fileData != null || DosarSnapshotQueries.pagesOf(snap, attachment).isNotEmpty()

    private fun pictures(snap: BinderSnapshot, document: Asset): List<Attachment> =
        snap.all(Tables.attachments)
            .filter { it.asset == document.pk && hasVisualContent(snap, it) }
            .sortedByDescending { it.createdAt }

    fun currentPicture(snap: BinderSnapshot, document: Asset): Attachment? =
        pictures(snap, document).firstOrNull { !it.isArchived }

    fun olderPictures(snap: BinderSnapshot, document: Asset): List<Attachment> {
        val currentId = currentPicture(snap, document)?.id
        return pictures(snap, document).filter { it.id != currentId }
    }

    fun showsPicture(values: FieldValues): Boolean {
        val type = values[DocumentTypeCatalog.builtIn.typeField]?.textValue
        return !DocumentTypeCatalog.builtIn.isSharedWithCare(type)
    }

    fun pageNames(count: Int): List<String>? = if (count == FRONT_AND_BACK_PAGES) {
        listOf(Word.app("Fața").written(), Word.app("Spatele").written())
    } else {
        null
    }

    fun rows(values: FieldValues, fields: List<FieldDefinition>): List<ValueRow> = fields.mapNotNull { field ->
        if (field.isSecret || !field.applies(values)) return@mapNotNull null
        val value = values[field.key] ?: return@mapNotNull null
        val display = AppFieldFormatter.display(value, field)
        if (display.isBlank()) return@mapNotNull null
        val copies = field.type !in setOf("choice", "multiChoice", "toggle", "secret")
        ValueRow(field.key, field.label, display, copies, field.role == ROLE_EXPIRY_DATE)
    }

    fun listedAbove(template: CategoryTemplate?, fields: List<FieldDefinition>): Set<String> =
        if (template?.behavior?.role == Role.PERSONAL_DOCUMENT) fields.map { it.key }.toSet() else emptySet()

    fun keyFactRows(snap: BinderSnapshot, asset: Asset, template: CategoryTemplate?): List<FactRow> {
        val fields = DosarSnapshotQueries.categoryFields(snap, asset)
        return AssetFacts.factRows(asset.keptValues.value, asset.keptFacts.items, fields, listedAbove(template, fields))
    }

    fun copyKind(isPersonalDocument: Boolean, isLockedCategory: Boolean): Clipboard.Kind =
        if (isPersonalDocument || isLockedCategory) Clipboard.Kind.PERSONAL else Clipboard.Kind.ORDINARY

    @Suppress("MaxLineLength")
    fun replacement(snap: BinderSnapshot, section: Asset, templates: Map<String, CategoryTemplate>): ReplacementInfo? {
        val role = templates[section.templateKey]?.behavior?.role
        if (role != null && role != Role.PERSONAL_DOCUMENT && role != Role.HOLDER) return null
        val obligations = snap.all(Tables.obligations).filter { it.asset == section.pk }
        val closed = obligations.filter { it.status == ObligationStatus.DONE }
        val match = closed.firstOrNull { deadline ->
            val bp = deadline.blueprintKey
            bp == BuiltInBlueprints.DOCUMENT_RENEW && obligations.none {
                it.blueprintKey == bp && (it.status == ObligationStatus.ACTIVE || it.status == ObligationStatus.PAUSED)
            }
        } ?: return null
        return ReplacementInfo(
            blueprintKey = match.blueprintKey ?: BuiltInBlueprints.DOCUMENT_RENEW,
            title = Word.app("Un document nou").written(),
            message = Word.app("Cel nou are altă serie și alt număr: adaugă-l ca act nou, cu poza lui. Pe acesta îl poți păstra sau șterge.").written(),
            addTitle = Word.app("Adaugă actul nou").written(),
            deleteTitle = Word.app("Șterge actul vechi").written(),
            holdersDocumentType = null,
        )
    }

    fun wasReplaced(snap: BinderSnapshot, section: Asset, templates: Map<String, CategoryTemplate>): Boolean =
        replacement(snap, section, templates) != null

    fun hasSuccessor(snap: BinderSnapshot, section: Asset, templates: Map<String, CategoryTemplate>): Boolean {
        val parentPk = section.parent ?: return false
        val type = section.keptValues.value[DocumentTypeCatalog.builtIn.typeField]?.textValue
        return snap.all(Tables.assets).any { other ->
            other.parent == parentPk &&
                other.id != section.id &&
                other.templateKey == section.templateKey &&
                other.createdAt.isAfter(section.createdAt) &&
                other.keptValues.value[DocumentTypeCatalog.builtIn.typeField]?.textValue == type &&
                !wasReplaced(snap, other, templates)
        }
    }

    fun currentFirst(
        snap: BinderSnapshot,
        documents: List<Asset>,
        templates: Map<String, CategoryTemplate>,
    ): List<Asset> {
        val sorted = documents.sortedWith { a, b -> StandardOrder.compare(a.name, b.name) }
        return sorted.filterNot { wasReplaced(snap, it, templates) } +
            sorted.filter { wasReplaced(snap, it, templates) }
    }

    fun nextToExpire(
        snap: BinderSnapshot,
        documents: List<Asset>,
        templates: Map<String, CategoryTemplate>,
    ): Pair<Asset, CalendarDay>? = documents
        .filterNot { wasReplaced(snap, it, templates) }
        .mapNotNull { doc ->
            val fields = DosarSnapshotQueries.categoryFields(snap, doc)
            AssetFacts.expiry(doc.keptValues.value, fields)?.let { doc to it }
        }
        .minByOrNull { it.second }
}
