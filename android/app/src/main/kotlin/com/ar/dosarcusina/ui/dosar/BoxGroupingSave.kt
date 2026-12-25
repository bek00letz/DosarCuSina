package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.BoxOrder
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves

/**
 * One box for a category's sections, or one each, chosen from where its offer shows (a box's menu on
 * the binder, the category's page): saved [SaveKind.IN_ORDER] through the page's saves, and this
 * phone's order of the boxes kept around the change by the same step ([order], once it is saved).
 */
internal fun regroup(
    saves: ScreenSaves,
    binder: OpenBinder,
    template: CategoryTemplate,
    grouping: BoxGrouping,
    order: BoxOrder,
    onError: (String) -> Unit,
) {
    val save = { binder.templates.setGrouping(template, grouping, order) }
    saves.run(SaveKind.IN_ORDER, binder, save) { result ->
        result.onFailure { onError(SaveFailureWording.message(it, formKept = false)) }
    }
}
