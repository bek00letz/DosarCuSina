package com.ar.dosarcusina.catalog

import com.ar.dosarcusina.core.capture.CaptureComponentResolving

/**
 * Resolves captured invoice/receipt line-item descriptions to built-in component keys via [ComponentCatalog].
 */
class CatalogComponentResolver(
    private val catalog: Catalog = Catalog.builtIn,
) : CaptureComponentResolving {
    private val allComponents by lazy {
        catalog.all.flatMap { it.components }
    }

    override fun componentKey(description: String): String? =
        ComponentCatalog.match(description, allComponents)?.key
}
