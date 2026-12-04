package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.wording.Word

/**
 * The words shown in place of locked sections, documents, jobs and unlock prompts, matching iOS
 * `LockedWording` (`ios/DosarCuSina/Views/Locks/LockedRows.swift`) with Android's wording.
 */
object LockedWording {
    val document: String
        get() = Word.app("Document protejat").written()

    val section: String
        get() = Word.app("Secțiune protejată").written()

    val job: String
        get() = Word.app("O lucrare într-o secțiune protejată").written()

    val nextDocumentLabel: String
        get() = Word.app("Următorul act care expiră").written()

    val deviceUnlock: String
        get() = Word.app("Codul telefonului").written()

    fun rowTitle(role: Role?): String = if (role == Role.PERSONAL_DOCUMENT) document else section

    fun opensWith(unlockName: String = deviceUnlock): String =
        Word.app("Se deschide cu %@.", Word.text(unlockName)).written()
}
