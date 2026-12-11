package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFiling
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.behavior

/**
 * Where capture can file a paper (an existing section, a new one, or a new one inside a parent),
 * matching iOS `CaptureDestinations`.
 */
object CaptureDestinations {
    sealed interface Place {
        data class Section(val asset: Asset, val template: CategoryTemplate?) : Place
        data class NewSection(val templateKey: String, val name: String, val template: CategoryTemplate? = null) : Place
        data class Under(val parent: Place, val templateKey: String, val name: String) : Place
    }

    sealed interface Offer {
        data class Suggested(val place: Place, val candidates: List<Place> = emptyList()) : Offer
        data class Choose(val places: List<Place>) : Offer
        data class Create(val templateKey: String, val suggestedName: String) : Offer
        data object None : Offer
    }

    /**
     * Decides which destination choices apply for [kind] given already-matched [suggested] places,
     * [places] in the binder, and category behaviors.
     */
    @Suppress("LongParameterList")
    fun offer(
        kind: CaptureDocumentKind,
        cover: String? = null,
        suggested: List<Place> = emptyList(),
        holdsPersonalDocuments: Boolean = false,
        places: List<Place> = emptyList(),
        templates: Map<String, CategoryTemplate> = emptyMap(),
        defaultNewName: String = kind.profile.title,
    ): Offer {
        val profile = kind.profile
        if (profile.filing == CaptureFiling.KEEP_ONLY && !holdsPersonalDocuments) {
            return Offer.None
        }
        val targetTemplateKey = profile.filedTemplateKey(cover) ?: profile.templateKey
        val filteredPlaces = if (targetTemplateKey != null) {
            places.filter { place ->
                when (place) {
                    is Place.Section -> place.asset.templateKey == targetTemplateKey ||
                        (holdsPersonalDocuments && isPersonalDocumentTemplate(place.asset.templateKey, templates))
                    is Place.NewSection -> place.templateKey == targetTemplateKey
                    is Place.Under -> place.templateKey == targetTemplateKey
                }
            }
        } else {
            places
        }

        return when {
            suggested.size == 1 -> Offer.Suggested(suggested.first(), filteredPlaces)
            suggested.size > 1 -> Offer.Choose(suggested)
            filteredPlaces.size == 1 && profile.filing == CaptureFiling.INTO_SECTION ->
                Offer.Suggested(filteredPlaces.first(), filteredPlaces)
            filteredPlaces.isNotEmpty() -> Offer.Choose(filteredPlaces)
            targetTemplateKey != null -> Offer.Create(targetTemplateKey, defaultNewName)
            else -> Offer.None
        }
    }

    private fun isPersonalDocumentTemplate(key: String, templates: Map<String, CategoryTemplate>): Boolean =
        key == BuiltInTemplates.Key.DOCUMENTS || templates[key]?.behavior?.role == Role.PERSONAL_DOCUMENT
}
