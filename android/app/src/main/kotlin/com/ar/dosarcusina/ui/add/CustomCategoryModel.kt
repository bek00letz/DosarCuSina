package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldSection
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.catalog.CategorySwitches
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptBehavior
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptComponents
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.schema.withDefinition
import com.ar.dosarcusina.store.templates.TemplateStore
import com.ar.dosarcusina.store.templates.switches
import com.ar.dosarcusina.ui.ds.DSSymbol
import java.util.UUID

/** Field kinds offered when building custom category fields. */
enum class CustomFieldKind(val rawType: String) {
    TEXT("text"),
    NUMBER("number"),
    DATE("date"),
    EXPIRY_DATE("expiryDate"),
    ;

    fun title(): String = when (this) {
        TEXT -> Word.app("Un text").written()
        NUMBER -> Word.app("Numere cu zecimale").written()
        DATE -> Word.app("Data").written()
        EXPIRY_DATE -> Word.app("Valabil până la").written()
    }
}

/** One user-added field on a custom category draft. */
data class CustomFieldDraft(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val kind: CustomFieldKind = CustomFieldKind.TEXT,
) {
    fun toDefinition(): FieldDefinition? {
        val clean = label.trim()
        if (clean.isEmpty()) return null
        return FieldDefinition(
            key = CUSTOM_FIELD_PREFIX + id,
            label = clean,
            type = kind.rawType,
        )
    }

    private companion object {
        const val CUSTOM_FIELD_PREFIX = "custom.field."
    }
}

/** Editable state for creating or editing a custom [CategoryTemplate]. */
data class CustomCategoryDraft(
    val name: String = "",
    val symbolSystemName: String = DSSymbol.FOLDER.systemName,
    val tintRaw: String = TemplateStore.DEFAULT_TINT,
    val hasDocuments: Boolean = true,
    val hasBills: Boolean = false,
    val hasService: Boolean = false,
    val serviceCounter: CategorySwitches.Counter = CategorySwitches.Counter.TIME,
    val serviceEvery: Int = CategorySwitches.Counter.TIME.defaultEvery,
    val belongsTo: Role? = null,
    val grouping: BoxGrouping = BoxGrouping.SEPARATE,
    val isSensitive: Boolean = false,
    val customFields: List<CustomFieldDraft> = emptyList(),
) {
    val canSave: Boolean get() = name.trim().isNotEmpty()

    val switches: CategorySwitches
        get() = CategorySwitches(
            hasDocuments = hasDocuments,
            hasBills = hasBills,
            service = if (hasService) CategorySwitches.Service(serviceCounter, serviceEvery) else null,
            belongsTo = belongsTo,
            grouping = grouping,
        )

    fun withCounter(counter: CategorySwitches.Counter): CustomCategoryDraft =
        copy(serviceCounter = counter, serviceEvery = counter.defaultEvery)

    fun addCustomField(): CustomCategoryDraft =
        copy(customFields = customFields + CustomFieldDraft())

    fun updateCustomField(id: String, transform: (CustomFieldDraft) -> CustomFieldDraft): CustomCategoryDraft =
        copy(customFields = customFields.map { if (it.id == id) transform(it) else it })

    fun removeCustomField(id: String): CustomCategoryDraft =
        copy(customFields = customFields.filterNot { it.id == id })

    fun buildExtraSection(): FieldSection? {
        val defs = customFields.mapNotNull { it.toDefinition() }
        if (defs.isEmpty()) return null
        return FieldSection(
            key = CUSTOM_SECTION_KEY,
            title = Word.app("Date importante").written(),
            fields = defs,
        )
    }

    fun hasChangesFrom(baseline: CustomCategoryDraft): Boolean = this != baseline

    companion object {
        private const val CUSTOM_SECTION_KEY = "custom.facts"
        const val MIN_EVERY = 1
        const val MAX_MONTHS = 120
        const val MAX_KM = 500_000
        const val MAX_HOURS = 50_000
        const val STEP_KM = 1_000
        const val STEP_HOURS = 50

        /** 24 category symbols matching the iOS custom category symbol picker. */
        val SYMBOLS: List<DSSymbol> = listOf(
            DSSymbol.FOLDER,
            DSSymbol.CAR,
            DSSymbol.HOME,
            DSSymbol.PAW,
            DSSymbol.SHIELD,
            DSSymbol.CREDIT_CARD,
            DSSymbol.BICYCLE,
            DSSymbol.LEAF,
            DSSymbol.ESPRESSO,
            DSSymbol.BOAT,
            DSSymbol.TENT,
            DSSymbol.CAMERA,
            DSSymbol.MUSIC,
            DSSymbol.LAPTOP,
            DSSymbol.TV,
            DSSymbol.WASHER,
            DSSymbol.FRIDGE,
            DSSymbol.BUILDING,
            DSSymbol.BRIEFCASE,
            DSSymbol.GRADUATION,
            DSSymbol.MEDICAL,
            DSSymbol.DUMBBELL,
            DSSymbol.KEY,
            DSSymbol.WRENCH,
        )

        /** 13 tint options matching [com.ar.dosarcusina.ui.ds.DSTemplateTint]. */
        val TINTS: List<String> = listOf(
            "gray", "blue", "indigo", "purple", "pink", "red", "orange",
            "yellow", "green", "mint", "teal", "cyan", "brown",
        )

        val BELONGING_CHOICES: List<Role?> = listOf(null, Role.HOME, Role.VEHICLE, Role.HOLDER)

        fun from(template: CategoryTemplate?, locks: BinderLocks): CustomCategoryDraft {
            if (template == null) return CustomCategoryDraft()
            val sw = template.switches
            val extraFields = template.keptSections.items
                .firstOrNull { it.key == CUSTOM_SECTION_KEY }
                ?.fields
                .orEmpty()
                .map { def ->
                    CustomFieldDraft(
                        id = def.key.removePrefix("custom.field."),
                        label = def.label,
                        kind = CustomFieldKind.entries.firstOrNull { it.rawType == def.type } ?: CustomFieldKind.TEXT,
                    )
                }
            return CustomCategoryDraft(
                name = template.name,
                symbolSystemName = template.symbol,
                tintRaw = template.tintRaw,
                hasDocuments = sw.hasDocuments,
                hasBills = sw.hasBills,
                hasService = sw.service != null,
                serviceCounter = sw.service?.counter ?: CategorySwitches.Counter.TIME,
                serviceEvery = sw.service?.every ?: CategorySwitches.Counter.TIME.defaultEvery,
                belongsTo = sw.belongsTo,
                grouping = sw.grouping,
                isSensitive = locks.isLocked(template.key),
                customFields = extraFields,
            )
        }

        fun mergeExtraSection(template: CategoryTemplate, extra: FieldSection?): CategoryTemplate {
            val base = template.keptSections.items.filterNot { it.key == CUSTOM_SECTION_KEY }
            val next = if (extra == null) base else base + extra
            return template.withDefinition(
                sections = KeptList.made(next, FieldSection.codec, FieldSection::key),
                blueprints = template.keptBlueprints,
                components = template.keptComponents,
                behavior = template.keptBehavior,
            )
        }
    }
}

/** Plain Romanian labels for custom category options. */
object CustomCategoryWording {
    fun counterLabel(counter: CategorySwitches.Counter): String = when (counter) {
        CategorySwitches.Counter.TIME -> Word.app("După timp").written()
        CategorySwitches.Counter.KILOMETRES -> Word.app("După kilometri").written()
        CategorySwitches.Counter.ENGINE_HOURS -> Word.app("După orele de motor").written()
    }

    fun everyQuestion(counter: CategorySwitches.Counter): String = when (counter) {
        CategorySwitches.Counter.TIME -> Word.app("La câte luni?").written()
        CategorySwitches.Counter.KILOMETRES -> Word.app("La câți km?").written()
        CategorySwitches.Counter.ENGINE_HOURS -> Word.app("La câte ore?").written()
    }

    fun belongingLabel(role: Role?): String =
        role?.let(BelongingWording::option) ?: Word.app("Niciuna").written()

    fun groupingLabel(grouping: BoxGrouping): String = when (grouping) {
        BoxGrouping.GROUPED -> Word.app("O cutie pentru toate").written()
        BoxGrouping.SEPARATE -> Word.app("Câte o cutie pentru fiecare").written()
    }

    fun protectionMessage(isSensitive: Boolean, unlockName: String): String =
        if (isSensitive) {
            Word.app("Confirmă că ești tu.").written()
        } else {
            Word.app("Protecția a rămas pornită. Ca s-o oprești, confirmă că ești tu.").written()
        }.let { if (unlockName.isBlank()) it else it }
}
