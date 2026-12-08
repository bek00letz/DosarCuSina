package com.ar.dosarcusina.core.capture

/**
 * Turns a classified capture into destination suggestions and the reminder hint, backed by [CaptureKindProfile].
 */
@Suppress("MagicNumber")
object CaptureRouter {
    data class Routing(
        val suggestions: List<CaptureSuggestion>,
        val reminder: CaptureReminderHint?,
    )

    private const val VEHICLE_TEMPLATE = "vehicle"

    fun route(
        kind: CaptureDocumentKind,
        kindConfidence: Double,
        fields: List<CaptureField>,
    ): Routing {
        val profile = kind.profile
        val lookup = linkedMapOf<String, CaptureField>()
        for (f in fields) lookup.putIfAbsent(f.key, f)
        fun text(key: String): String? = lookup[key]?.value?.text
        fun hints(keys: List<String>): List<CaptureAssetHint> =
            keys.mapNotNull { k -> text(k)?.let { CaptureAssetHint(k, it) } }

        val vehicleHints = hints(listOf(CaptureFieldKeys.LICENSE_PLATE, CaptureFieldKeys.VIN))
        val cover = profile.cover(read = text(CaptureFieldKeys.COVERAGE_TYPE), hasVehicle = vehicleHints.isNotEmpty())
        val deadline = profile.deadline(cover)
        val templateKey = profile.filedTemplateKey(cover)
        val assetHints = if (profile.readsCover && templateKey != VEHICLE_TEMPLATE) {
            emptyList()
        } else {
            hints(profile.identifierKeys)
        }

        val suggestions = buildSuggestions(
            kind,
            profile,
            kindConfidence,
            templateKey,
            deadline,
            assetHints,
            lookup,
            ::text,
        )
        val day = profile.deadlineField?.let { lookup[it]?.value?.day }
        val reminder = if (deadline != null && day != null) {
            CaptureReminderHint(day, deadline.blueprintKey, deadline.templateKey)
        } else {
            null
        }
        return Routing(suggestions, reminder)
    }

    @Suppress("LongParameterList")
    private fun buildSuggestions(
        kind: CaptureDocumentKind,
        profile: CaptureKindProfile,
        confidence: Double,
        templateKey: String?,
        deadline: CoverDeadlineTarget?,
        assetHints: List<CaptureAssetHint>,
        lookup: Map<String, CaptureField>,
        text: (String) -> String?,
    ): List<CaptureSuggestion> {
        val suggestions = mutableListOf<CaptureSuggestion>()
        fun suggest(
            dest: CaptureSuggestion.Destination,
            share: Double = 1.0,
            customHints: List<CaptureAssetHint>? = null,
        ) {
            suggestions.add(CaptureSuggestion(dest, customHints ?: assetHints, confidence * share))
        }
        val obligation = deadline?.let { CaptureSuggestion.Destination.Obligation(it.blueprintKey, it.templateKey) }
        addFilingSuggestions(kind, profile, templateKey, obligation, lookup, text, suggestions, ::suggest)
        val provider = text(CaptureFieldKeys.PROVIDER)
        if (provider != null && !kind.isPersonalDocument) {
            suggestions.add(
                CaptureSuggestion(
                    CaptureSuggestion.Destination.Provider(provider, profile.trade),
                    emptyList(),
                    confidence * 0.9,
                ),
            )
        }
        return suggestions
    }

    @Suppress("LongParameterList")
    private fun addFilingSuggestions(
        kind: CaptureDocumentKind,
        profile: CaptureKindProfile,
        templateKey: String?,
        obligation: CaptureSuggestion.Destination.Obligation?,
        lookup: Map<String, CaptureField>,
        text: (String) -> String?,
        suggestions: MutableList<CaptureSuggestion>,
        suggest: (CaptureSuggestion.Destination, Double, List<CaptureAssetHint>?) -> Unit,
    ) {
        when (profile.filing) {
            CaptureFiling.NEW_SECTION -> addNewSectionSuggestions(kind, templateKey, obligation, lookup, text, suggest)
            CaptureFiling.INTO_SECTION -> addIntoSectionSuggestions(profile, templateKey, obligation, suggest)
            CaptureFiling.SUBSCRIPTION -> {
                if (profile.logsHistory) suggest(CaptureSuggestion.Destination.HistoryEntry(templateKey), 1.0, null)
                if (obligation != null) suggest(obligation, if (profile.logsHistory) 0.8 else 1.0, null)
            }
            CaptureFiling.KEEP_ONLY ->
                suggestions.add(CaptureSuggestion(CaptureSuggestion.Destination.AttachOnly, emptyList(), 0.5))
        }
    }

    @Suppress("LongParameterList")
    private fun addNewSectionSuggestions(
        kind: CaptureDocumentKind,
        templateKey: String?,
        obligation: CaptureSuggestion.Destination.Obligation?,
        lookup: Map<String, CaptureField>,
        text: (String) -> String?,
        suggest: (CaptureSuggestion.Destination, Double, List<CaptureAssetHint>?) -> Unit,
    ) {
        val namesProduct = text(CaptureFieldKeys.PRODUCT_NAME) != null ||
            text(CaptureFieldKeys.SERIAL_NUMBER) != null ||
            lookup[CaptureFieldKeys.WARRANTY_MONTHS] != null
        if (kind == CaptureDocumentKind.FISCAL_RECEIPT && !namesProduct) {
            suggest(CaptureSuggestion.Destination.AttachOnly, 0.6, emptyList())
        } else if (templateKey != null) {
            suggest(CaptureSuggestion.Destination.NewAsset(templateKey), 1.0, null)
            if (obligation != null && kind.isPersonalDocument) suggest(obligation, 1.0, null)
        }
    }

    private fun addIntoSectionSuggestions(
        profile: CaptureKindProfile,
        templateKey: String?,
        obligation: CaptureSuggestion.Destination.Obligation?,
        suggest: (CaptureSuggestion.Destination, Double, List<CaptureAssetHint>?) -> Unit,
    ) {
        if (obligation != null) suggest(obligation, 1.0, null)
        if (profile.logsHistory) {
            suggest(
                CaptureSuggestion.Destination.HistoryEntry(templateKey),
                if (obligation == null) 1.0 else 0.7,
                null,
            )
        } else if (obligation == null && templateKey != null) {
            suggest(CaptureSuggestion.Destination.HistoryEntry(templateKey), 1.0, null)
        }
    }
}
