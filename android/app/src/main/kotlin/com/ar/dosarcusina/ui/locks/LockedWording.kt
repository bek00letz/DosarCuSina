package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.attention.AttentionModel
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

    /** A locked section and what is said of it without its name: „Secțiune protejată: un cod de păstrat ca secret”. */
    fun section(saying: String): String = Word.app("Secțiune protejată: %@", Word.text(saying)).written()

    val job: String
        get() = Word.app("O lucrare într-o secțiune protejată").written()

    /**
     * A deadline whose section another device deleted, in Urmează and in the repair list that keeps
     * it in „Recuperate” (the iOS app's `LockedWording.lostSection`).
     */
    val lostSection: String
        get() = AttentionModel.lostSectionName

    /**
     * Where a deadline in Urmează belongs, as its group's header and its row's line say it, by one rule
     * for every group (the iOS app's `LockedWording.place`): „Secțiune protejată” while it is locked (a
     * group: while any of its deadlines is), „Rămase fără secțiune” when its section is gone, else its
     * section's name, and „Pentru toată casa” for one of the whole household's.
     */
    fun place(name: String?, sectionIsGone: Boolean, isLocked: Boolean): String = when {
        isLocked -> section
        sectionIsGone -> lostSection
        else -> name ?: Word.app("Pentru toată casa").written()
    }

    val nextDocumentLabel: String
        get() = Word.app("Următorul act care expiră").written()

    val deviceUnlock: String
        get() = Word.app("Codul telefonului").written()

    fun rowTitle(role: Role?): String = if (role == Role.PERSONAL_DOCUMENT) document else section

    fun opensWith(unlockName: String = deviceUnlock): String =
        Word.app("Se deschide cu %@.", Word.text(unlockName)).written()
}
