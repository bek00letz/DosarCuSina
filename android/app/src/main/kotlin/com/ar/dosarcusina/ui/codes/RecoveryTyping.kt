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
 * sheet is up: never in the screen's saved state. [openWith] opens with a code, [makeCode] makes a new one.
 */
internal class RecoveryTyping(
    private val older: Boolean,
    private val openWith: suspend (RecoveryCode) -> RecoveryOpening,
    private val makeCode: suspend () -> RecoveryCode?,
) {
    /** The vault's: the current code opens the pair again, the old one moves the codes sealed to its pair. */
    constructor(older: Boolean, vault: CodeVault, unit: UnitOfWork, log: PersistenceLog) : this(
        older,
        openWith = { code ->
            if (older) CodeMove.fromOlderPair(code, unit, vault, log) else vault.recovery.openWith(code)
        },
        makeCode = { vault.recovery.newCode() },
    )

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
        if (working) return
        val code = RecoveryCode.read(typed)
        if (code == null) {
            problem = RecoveryWording.wrongCode
            return
        }
        working = true
        val opening = openWith(code)
        working = false
        when (opening) {
            RecoveryOpening.OPENED -> opened = true
            // Typing the current code with nothing to open: the codes open already. The old code with
            // nothing to open moved nothing, so it never reads as opened.
            RecoveryOpening.NOT_NEEDED -> if (older) problem = RecoveryWording.tryAgain else opened = true
            RecoveryOpening.WRONG_CODE -> problem = RecoveryWording.wrongCode
            RecoveryOpening.TRY_AGAIN -> problem = RecoveryWording.tryAgain
        }
    }

    /** „Fă un cod nou”: a new pair and its code; the codes of before stay closed. */
    suspend fun makeNew() {
        askingWithout = false
        if (working) return
        working = true
        newCode = makeCode()
        working = false
        if (newCode == null) problem = RecoveryWording.notKept
    }
}
