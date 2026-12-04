package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.wording.Word

/**
 * Plain Romanian wording for the parent role a section may belong to, matching iOS `BelongingWording`.
 */
@Suppress("MaxLineLength") // Romanian String Catalog keys cannot be split without breaking UiWordsTest lookup.
object BelongingWording {
    fun option(role: Role): String = when (role) {
        Role.HOME -> Word.app("O locuință").written()
        Role.VEHICLE -> Word.app("O mașină").written()
        Role.HOLDER -> Word.app("O persoană").written()
        Role.PERSONAL_DOCUMENT, Role.SUBSCRIPTION -> Word.app("O secțiune").written()
    }

    fun fieldTitle(role: Role): String = when (role) {
        Role.HOME -> Word.app("Locuința").written()
        Role.VEHICLE -> Word.app("Mașina").written()
        Role.HOLDER -> Word.app("Persoana").written()
        Role.PERSONAL_DOCUMENT, Role.SUBSCRIPTION -> Word.app("Secțiunea").written()
    }

    fun fieldFootnote(role: Role): String = when (role) {
        Role.HOME -> Word.app("Apare și pe pagina locuinței. Poți schimba oricând, cu „Mută la…”.").written()
        Role.VEHICLE -> Word.app("Apare și pe pagina mașinii. Poți schimba oricând, cu „Mută la…”.").written()
        Role.HOLDER -> Word.app("Apare și pe pagina persoanei. Poți schimba oricând, cu „Mută la…”.").written()
        Role.PERSONAL_DOCUMENT, Role.SUBSCRIPTION ->
            Word.app("Apare și pe pagina ei. Poți schimba oricând, cu „Mută la…”.").written()
    }
}
