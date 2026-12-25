package com.ar.dosarcusina.app.security.codes

/** Where the codes' recovery stands on this phone, for the screens that keep it ([CodeVault.Recovery]). */
sealed interface RecoveryStatus {
    /** No pair is kept yet: there is no recovery code. */
    data object NoCodeYet : RecoveryStatus

    /**
     * The codes open on this phone, and the current pair's recovery code opens them on another. [codeSeen]:
     * the person said they wrote it down („L-am notat”), or typed it to open the codes again.
     */
    data class Kept(val codeSeen: Boolean) : RecoveryStatus

    /** The phone's own key is gone (its screen lock was taken away, or a new phone): the recovery code opens them. */
    data object NeedsTheCode : RecoveryStatus

    /** The codes are closed here, and why ([ClosedWhy]). */
    data class Closed(val why: ClosedWhy) : RecoveryStatus
}

/** Why the codes are closed on this phone. */
enum class ClosedWhy {
    /** The phone didn't give the keys just now: they are read again when next needed. */
    NOT_NOW,

    /** The keys kept here don't read, or are gone while codes still need them: no recovery code opens them. */
    LOST,

    /** A later build of the app wrote the keys: they stay as they are, and nothing replaces them. */
    NEWER,
}

/** How asking for the current recovery code ended. */
sealed interface RecoveryReveal {
    /** The code, to show and copy. */
    class Shown(val code: RecoveryCode) : RecoveryReveal

    /** The person cancelled the phone's unlock, or it didn't recognise them. */
    data object NotAuthenticated : RecoveryReveal

    /** It couldn't be read: [why] says whether trying again may help. */
    class NotShown(val why: CodeNotOpened) : RecoveryReveal
}

/** How opening the codes again with a recovery code ended. */
enum class RecoveryOpening {
    /** They open on this phone again. */
    OPENED,

    /** That isn't the code: nothing changed. */
    WRONG_CODE,

    /** Something passing went wrong: nothing changed, and trying again may work. */
    TRY_AGAIN,

    /** There is nothing to open with it now. */
    NOT_NEEDED,
}
