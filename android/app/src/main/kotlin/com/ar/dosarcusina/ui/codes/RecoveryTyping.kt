package com.ar.dosarcusina.ui.codes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.security.codes.CodeMove
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.security.codes.RecoveryCode
import com.ar.dosarcusina.app.security.codes.RecoveryOpening
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.UnitOfWork

/**
 * Typing a recovery code to open the codes again ([older]: the old code, for codes sealed before a new
 * one), and making a new code when the person no longer has theirs. What is typed lives only while the
 * sheet is up: never in the screen's saved state.
 */
internal class RecoveryTyping(
    private val older: Boolean,
    private val vault: CodeVault,
    private val unit: UnitOfWork,
    private val log: PersistenceLog,
) {
    var typed by mutableStateOf("")
    var problem by mutableStateOf<String?>(null)
    var working by mutableStateOf(false)
        private set
    var opened by mutableStateOf(false)
        private set
    var askingWithout by mutableStateOf(false)
    var newCode by mutableStateOf<RecoveryCode?>(null)
        private set

    fun type(text: String) {
        typed = text
        problem = null
    }

    /** Opens the codes with what was typed; what didn't open them says why under the field. */
    suspend fun open() {
        val code = RecoveryCode.read(typed)
        if (code == null) {
            problem = RecoveryWording.wrongCode
            return
        }
        working = true
        val opening = if (older) {
            CodeMove.fromOlderPair(code, unit, vault, log)
        } else {
            vault.recovery.openWith(code)
        }
        working = false
        when (opening) {
            RecoveryOpening.OPENED, RecoveryOpening.NOT_NEEDED -> opened = true
            RecoveryOpening.WRONG_CODE -> problem = RecoveryWording.wrongCode
            RecoveryOpening.TRY_AGAIN -> problem = RecoveryWording.tryAgain
        }
    }

    /** „Fă un cod nou”: a new pair and its code; the codes of before stay closed. */
    suspend fun makeNew() {
        askingWithout = false
        working = true
        newCode = vault.recovery.newCode()
        working = false
        if (newCode == null) problem = RecoveryWording.tryAgain
    }
}
