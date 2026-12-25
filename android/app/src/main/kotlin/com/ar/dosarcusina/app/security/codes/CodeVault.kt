package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.locks.KeyAnswer
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Where a code stands with this phone's keys, by the pair it is sealed to. */
enum class CodeStanding {
    /** Sealed to the current pair: the phone's unlock opens it. */
    CURRENT_PAIR,

    /** Sealed to an older pair this phone keeps: that pair's recovery code opens it. */
    OLDER_PAIR,

    /** Sealed to no pair this phone keeps, or not a code of this form. */
    UNKNOWN,
    ;

    companion object {
        /** Where [sealed] stands with [keys], the keys this phone keeps (none before they are ready). */
        fun of(sealed: String, keys: CodeKeys?): CodeStanding {
            val id = CodeSealing.pairIdOf(sealed)
            return when {
                id == null || keys == null -> UNKNOWN
                keys.current.id == id -> CURRENT_PAIR
                keys.pair(id) != null -> OLDER_PAIR
                else -> UNKNOWN
            }
        }
    }
}

/** Why a code didn't open. */
enum class CodeNotOpened {
    /** It is sealed to an older pair: its recovery code opens it. */
    OLDER_PAIR,

    /** The phone's own key is gone or the phone took it back: the recovery code opens the pair. */
    KEY_LOST,

    /** Something passing went wrong: trying again may open it. */
    TRY_AGAIN,

    /** The keys kept on this phone can't be used here (a later build wrote them, or they don't read). */
    CLOSED_HERE,

    /** No pair this phone keeps opens it. */
    UNKNOWN,
    ;

    companion object {
        /** Why a code that stands so with this phone's keys, and didn't open, didn't. */
        fun of(standing: CodeStanding): CodeNotOpened = when (standing) {
            // The current pair with nothing sealed for the phone's key: only its recovery code opens it.
            CodeStanding.CURRENT_PAIR -> KEY_LOST
            CodeStanding.OLDER_PAIR -> OLDER_PAIR
            CodeStanding.UNKNOWN -> UNKNOWN
        }
    }
}

/** How opening a code ended. */
sealed interface CodeOpening {
    class Opened(val code: String) : CodeOpening

    /** The person cancelled the phone's unlock, or it didn't recognise them. */
    data object NotAuthenticated : CodeOpening

    class NotOpened(val why: CodeNotOpened) : CodeOpening
}

/** The codes a backup with a password carries, opened for it ([CodeVault.Backups.open]). */
sealed interface BackupCodes {
    /**
     * [codes], plain by their sealed form: those this phone opens now. One it doesn't (an older pair's,
     * one waiting on the recovery code) travels as it is kept. [asked]: the phone's unlock was asked for
     * them, which stands for the backup's own question.
     */
    class Opened(val codes: Map<String, String>, val asked: Boolean) : BackupCodes

    /** The person cancelled the phone's unlock, or it didn't recognise them: no backup is made. */
    data object NotAuthenticated : BackupCodes

    /** The phone's key refused for something passing: no backup now, trying again may open them. */
    data object TryAgain : BackupCodes
}

/**
 * The binder's codes on this phone (an identity card's PIN, an alarm code): sealed to the binder's
 * current pair of keys ([CodeSealing], [SealedText.V2_PREFIX]), which needs no question, and opened with
 * the pair's private half, which only the phone's unlock gives, once for each code shown or copied.
 *
 * The pairs are kept in `keys.json` ([KeysFileStore]): the current one's private half sealed for the
 * phone's own key ([PhoneKeys], an alias of its own each) and every pair's for its recovery code. Until
 * [prepare] has ended (after the binder opens), and when the first pair couldn't be made, codes are sealed
 * and opened as before ([legacy], [SealedText.PREFIX]). Once keys were kept, a code is never sealed the
 * way before: while they can't be used here, saving one is refused: [SecretFieldError.ClosedHere] while only
 * the recovery code opens them, [SecretFieldError.Newer] while a later build wrote them,
 * [SecretFieldError.KeyUnavailable] while the phone doesn't give them just now.
 */
class CodeVault(
    private val legacy: SecretSealer,
    private val phoneKeys: PhoneKeys,
    private val file: KeysFileStore,
    /** Whether the phone has a screen lock now, which a new phone key's kind follows. */
    hasScreenLock: () -> Boolean,
    private val log: PersistenceLog,
    private val random: SecureRandom = SecureRandom(),
    recoveryIterations: Int = RecoveryBox.ITERATIONS,
    /** Where the phone's key does its work, away from the main thread; only the unlock is asked there. */
    private val work: CoroutineDispatcher = Dispatchers.IO,
) : SecretSealer {
    /** How far the keys are, and where their recovery stands for it ([recovery]). */
    private sealed interface State {
        val recovery: RecoveryStatus

        /** [prepare] hasn't ended: codes are sealed as before, and a code to open waits for it. */
        data object Preparing : State {
            override val recovery: RecoveryStatus get() = RecoveryStatus.NoCodeYet
        }

        /** The first pair couldn't be made; the next start tries again, and codes are sealed as before. */
        data object NoPairYet : State {
            override val recovery: RecoveryStatus get() = RecoveryStatus.NoCodeYet
        }

        /** The keys, and whether the phone took its own key back (only the recovery code opens them). */
        class Ready(val keys: CodeKeys, val phoneKeyLost: Boolean) : State {
            /**
             * Whether only the recovery code opens the current pair here: its key is gone, or nothing is
             * sealed for it. The one rule for sealing, moving and the screens alike.
             */
            val needsTheCode: Boolean get() = phoneKeyLost || keys.current.wrapped == null

            override val recovery: RecoveryStatus
                get() = if (needsTheCode) RecoveryStatus.NeedsTheCode else RecoveryStatus.Kept(keys.current.codeSeen)
        }

        /**
         * Keys were kept that can't be used here: nothing is sealed or made until they can, and [why].
         * [justNow]: the phone didn't give the file this time, so it is read again when it is next needed.
         */
        class Closed(val why: ClosedWhy) : State {
            val justNow: Boolean get() = why == ClosedWhy.NOT_NOW

            override val recovery: RecoveryStatus get() = RecoveryStatus.Closed(why)
        }
    }

    private val recoveryNow = MutableStateFlow<RecoveryStatus>(RecoveryStatus.NoCodeYet)

    @Volatile
    private var state: State = State.Preparing
        set(value) {
            field = value
            recoveryNow.value = value.recovery
        }
    private val preparing = Any()
    private val prepared = CompletableDeferred<Unit>()
    private val upkeep = KeysUpkeep(phoneKeys, file, hasScreenLock, random, recoveryIterations)
    private val opener = CodeOpener(phoneKeys, HalfSealing(phoneKeys, random), work)

    /** The recovery code's side of the keys, for the screens that keep it. */
    val recovery: Recovery = Recovery()

    /** The codes' side of a backup: opening them for one, and which of a backup's this phone keeps. */
    val backups: Backups = Backups()

    /** Whether new codes are sealed to the current pair. */
    val isReady: Boolean get() = (state as? State.Ready)?.needsTheCode == false

    /**
     * [plain] sealed to the current pair once the keys are ready, as before until [prepare] has ended or
     * while there is no pair yet; refused while kept keys can't be used, or the phone's own key is gone.
     */
    override fun seal(plain: String): String = when (val now = state) {
        State.Preparing, State.NoPairYet -> legacy.seal(plain)
        is State.Ready -> {
            if (now.needsTheCode) throw SecretFieldError.ClosedHere()
            CodeSealing.seal(plain, now.keys.current.point, random)
        }
        is State.Closed -> throw when (now.why) {
            ClosedWhy.LOST -> SecretFieldError.ClosedHere()
            ClosedWhy.NEWER -> SecretFieldError.Newer()
            ClosedWhy.NOT_NOW -> SecretFieldError.KeyUnavailable()
        }
    }

    /**
     * A code of the form before ([SealedText.PREFIX]) opened as before. One sealed to a pair opens only
     * through the phone's unlock ([reveal]), so here it is [SecretFieldError.Unreadable].
     */
    override fun open(sealed: String): String =
        if (sealed.startsWith(SealedText.V2_PREFIX)) throw SecretFieldError.Unreadable() else legacy.open(sealed)

    /**
     * Readies the keys once the binder is open, away from the main thread: reads `keys.json`, makes the
     * first pair when there is none and the binder holds no code sealed to one ([binderHoldsSealedToAPair]),
     * moves the current pair to a key the unlock opens once the phone has a screen lock, and lets go of
     * phone keys nothing names. Keys that were kept and can't be read, just now or at all, are never
     * replaced by a new pair; neither are keys a later build wrote.
     */
    fun prepare(binderHoldsSealedToAPair: Boolean): Unit = synchronized(preparing) {
        try {
            state = fromTheFile(binderHoldsSealedToAPair)
        } finally {
            prepared.complete(Unit)
        }
    }

    /**
     * Follows what may have changed since the keys were read, away from the main thread: the app is back
     * in front (the phone's screen lock may be set or gone: the pair moves to a key the unlock opens, or
     * a key the phone took back with its lock is known as gone), or a code is to open while the keys
     * couldn't be read just now (read again).
     */
    fun checkAgain(): Unit = synchronized(preparing) {
        val now = state
        state = when {
            now is State.Ready -> ready(now.keys)
            // Keys were there a moment ago: none now is no reason to make a pair in their place.
            now is State.Closed && now.justNow -> fromTheFile(binderHoldsSealedToAPair = true)
            else -> now
        }
    }

    /**
     * [sealed], a code sealed to a pair, opened after the phone's unlock lets the pair's private half
     * through: asked every time, as for any code (`SecretReveal`), never opening the session. A code
     * asked for before the keys are read waits for them; keys that couldn't be read just now are read
     * again first.
     */
    suspend fun reveal(sealed: String, reason: String, session: UnlockSession): CodeOpening =
        when (val keys = settled()) {
            is Settled.Keys -> opened(sealed, keys.ready, reason, session)
            is Settled.NotNow -> CodeOpening.NotOpened(keys.why)
        }

    /** The keys as a code to open finds them ([settled]): ready, or why nothing of a pair opens now. */
    private sealed interface Settled {
        class Keys(val ready: State.Ready) : Settled

        class NotNow(val why: CodeNotOpened) : Settled
    }

    /**
     * The keys as a code to open finds them, the one rule for a code shown ([reveal]) and a backup's
     * codes ([Backups.open]): waited for while [prepare] hasn't ended, read again when the phone didn't
     * give them a moment ago. Still not given, or readying them stopped short: [CodeNotOpened.TRY_AGAIN].
     */
    private suspend fun settled(): Settled {
        if (state == State.Preparing) prepared.await()
        if ((state as? State.Closed)?.justNow == true) withContext(work) { checkAgain() }
        return when (val now = state) {
            is State.Ready -> Settled.Keys(now)
            is State.Closed -> Settled.NotNow(if (now.justNow) CodeNotOpened.TRY_AGAIN else CodeNotOpened.CLOSED_HERE)
            // Readying the keys stopped short this time: they are read again at the next start.
            State.Preparing -> Settled.NotNow(CodeNotOpened.TRY_AGAIN)
            State.NoPairYet -> Settled.NotNow(CodeNotOpened.UNKNOWN)
        }
    }

    private suspend fun opened(
        sealed: String,
        ready: State.Ready,
        reason: String,
        session: UnlockSession,
    ): CodeOpening {
        val standing = CodeStanding.of(sealed, ready.keys)
        val wrapped = ready.keys.current.wrapped
        if (standing != CodeStanding.CURRENT_PAIR || wrapped == null || ready.needsTheCode) {
            // While the phone's key is gone the current recovery code comes first: an older pair's code
            // opens only once the current pair does.
            val known = standing != CodeStanding.UNKNOWN
            val why = if (ready.needsTheCode && known) CodeNotOpened.KEY_LOST else CodeNotOpened.of(standing)
            return CodeOpening.NotOpened(why)
        }
        val opening = opener.open(sealed, ready.keys, wrapped, reason, session)
        val keyGone = (opening as? CodeOpening.NotOpened)?.why == CodeNotOpened.KEY_LOST
        return if (keyGone) CodeOpening.NotOpened(withContext(work) { lostOrMoved(ready.keys) }) else opening
    }

    private fun fromTheFile(binderHoldsSealedToAPair: Boolean): State = when (val read = file.read()) {
        is KeysFileStore.Read.Found -> ready(read.keys)
        // Codes sealed to a pair and no keys: they went with whatever held them, and no recovery code opens them.
        KeysFileStore.Read.None -> if (binderHoldsSealedToAPair) State.Closed(ClosedWhy.LOST) else firstPair()
        KeysFileStore.Read.NotNow -> State.Closed(ClosedWhy.NOT_NOW)
        KeysFileStore.Read.Unreadable -> State.Closed(ClosedWhy.LOST)
        KeysFileStore.Read.Newer -> State.Closed(ClosedWhy.NEWER)
    }

    /** [found] as the phone can use it now: moved to a key the unlock opens where it can, swept, checked. */
    private fun ready(found: CodeKeys): State.Ready {
        var kept = found
        log.attempt(LOCKING) { kept = upkeep.lockedWithTheScreenLock(found) }
        log.attempt(SWEEPING) { upkeep.sweep() }
        return State.Ready(kept, phoneKeyLost = !upkeep.phoneKeyThere(kept))
    }

    private fun firstPair(): State {
        var made: CodeKeys? = null
        log.attempt(MAKING) { made = upkeep.firstPair() }
        return made?.let { State.Ready(it, phoneKeyLost = false) } ?: State.NoPairYet
    }

    /**
     * The phone took its key back, as opening [lostWith]'s current pair found: nothing new is sealed to it,
     * and only the recovery code opens it ([CodeNotOpened.KEY_LOST]). When these are no longer the keys,
     * the key went because the pair moved to a new one meanwhile: replaced, not lost, and trying again
     * opens it ([CodeNotOpened.TRY_AGAIN]).
     */
    private fun lostOrMoved(lostWith: CodeKeys): CodeNotOpened = synchronized(preparing) {
        val now = state
        val stillThese = now is State.Ready && now.keys === lostWith
        if (stillThese) state = State.Ready(lostWith, phoneKeyLost = true)
        if (stillThese) CodeNotOpened.KEY_LOST else CodeNotOpened.TRY_AGAIN
    }

    /**
     * The recovery code's side of the keys: where it stands ([status]), showing the current one after
     * the phone's unlock ([code]), keeping that it was written down ([markSeen]), opening the codes again
     * with it once the phone's key is gone ([openWith]), and a new one when it is lost ([newCode]). Each
     * keeps `keys.json`, made durable, before anything else changes; none of their work is on the main
     * thread, and neither a code nor a private half is ever logged.
     */
    inner class Recovery internal constructor() {
        /**
         * Whether Urmează's note stands: among [codes] (the binder's, [com.ar.dosarcusina.store.security.BinderCodes])
         * one is sealed to the current pair, whose recovery code isn't noted yet.
         */
        fun waitsToBeNoted(codes: Sequence<String>): Boolean {
            val keys = (state as? State.Ready)?.keys
            return keys != null && status.value == RecoveryStatus.Kept(codeSeen = false) &&
                codes.any { CodeStanding.of(it, keys) == CodeStanding.CURRENT_PAIR }
        }

        /** Where the recovery stands now, followed by the screens. */
        val status: StateFlow<RecoveryStatus> = recoveryNow.asStateFlow()

        /** The current pair's recovery code, after the phone's unlock ([reason]); for a key that asks, every time. */
        suspend fun code(reason: String, session: UnlockSession): RecoveryReveal {
            if (state == State.Preparing) prepared.await()
            val ready = state as? State.Ready
            val wrapped = ready?.keys?.current?.wrapped
            if (ready == null || wrapped == null || ready.needsTheCode) return RecoveryReveal.NotShown(notShown())
            val reveal = opener.recoveryCode(ready.keys, wrapped, reason, session)
            val keyGone = (reveal as? RecoveryReveal.NotShown)?.why == CodeNotOpened.KEY_LOST
            return if (keyGone) RecoveryReveal.NotShown(withContext(work) { lostOrMoved(ready.keys) }) else reveal
        }

        /** Why the recovery code can't be read now, by how far the keys are. */
        private fun notShown(): CodeNotOpened = when (val now = state) {
            is State.Closed -> if (now.justNow) CodeNotOpened.TRY_AGAIN else CodeNotOpened.CLOSED_HERE
            is State.Ready -> CodeNotOpened.KEY_LOST
            State.Preparing -> CodeNotOpened.TRY_AGAIN
            State.NoPairYet -> CodeNotOpened.UNKNOWN
        }

        /** Keeps that the current recovery code was written down („L-am notat”). Whether it is kept. */
        suspend fun markSeen(): Boolean = withContext(work) { marked() }

        /**
         * The codes opened again on this phone with the current pair's recovery [code], once the phone's own
         * key is gone: sealed for a new phone key, kept, the code marked as written down. A code that opens
         * only an older pair is not this one ([RecoveryOpening.WRONG_CODE]).
         */
        suspend fun openWith(code: RecoveryCode): RecoveryOpening = withContext(work) { reopened(code) }

        /**
         * A new pair with a new recovery code, when the one before is lost („Nu mai am codul”): only while
         * the phone's key is gone, or while the keys kept here don't read or are gone with codes still
         * sealed to a pair; never while they open, are read again, or were written by a later build. The
         * pairs before stay for the codes sealed to them. The new code, to be shown once; none when there
         * is nothing to replace or it couldn't be made.
         */
        suspend fun newCode(): RecoveryCode? = withContext(work) { made() }

        /**
         * The older pair whose recovery [code] it is, opened, while the current pair opens here: for the
         * codes sealed to it to move to the current pair ([CodeMove.fromOlderPair]). None otherwise.
         */
        internal suspend fun olderPair(code: RecoveryCode): CodePair? = withContext(work) {
            (state as? State.Ready)?.takeUnless { it.needsTheCode }?.let { upkeep.olderOpened(it.keys, code) }
        }

        private fun marked(): Boolean = synchronized(preparing) {
            val ready = state as? State.Ready
            when {
                ready == null -> false
                ready.keys.current.codeSeen -> true
                else -> log.attempt(MARKING) { state = State.Ready(upkeep.seen(ready.keys), ready.phoneKeyLost) }
            }
        }

        private fun reopened(code: RecoveryCode): RecoveryOpening = synchronized(preparing) {
            val ready = (state as? State.Ready)?.takeIf { it.needsTheCode }
            var keys: CodeKeys? = null
            val tried = ready != null && log.attempt(REOPENING) { keys = upkeep.reopened(ready.keys, code) }
            val reopened = keys
            when {
                ready == null -> RecoveryOpening.NOT_NEEDED
                !tried -> RecoveryOpening.TRY_AGAIN
                reopened == null -> RecoveryOpening.WRONG_CODE
                else -> {
                    state = State.Ready(reopened, phoneKeyLost = false)
                    RecoveryOpening.OPENED
                }
            }
        }

        private fun made(): RecoveryCode? = synchronized(preparing) {
            val now = state
            // Only a pair that no longer opens here, or keys that are gone for good, are replaced.
            val replaceable = when (now) {
                is State.Ready -> now.needsTheCode
                is State.Closed -> now.why == ClosedWhy.LOST
                State.Preparing, State.NoPairYet -> false
            }
            var made: MadePair? = null
            if (replaceable) log.attempt(MAKING_NEW) { made = upkeep.newPair((now as? State.Ready)?.keys) }
            made?.also { state = State.Ready(it.keys, phoneKeyLost = false) }?.code
        }
    }

    /**
     * A backup's side of the codes: every code a backup with a password carries opened with one unlock
     * ([open]), and whether a code the binder keeps still opens here ([opensHere]), which a backup brought
     * in asks before its own copy of the code takes the place of the phone's.
     */
    inner class Backups internal constructor() {
        /**
         * Every code of [sealed] this phone opens, opened for a backup with one unlock ([reason]), asked
         * before anything of the backup is written: those sealed to the current pair through the phone's
         * key, whose private half is wiped as soon as they are opened, and those of the form before as
         * before. While only the recovery code opens the current pair, or the keys can't be used here,
         * none of the pair's opens, and nothing is asked for them: they travel as kept. A passing refusal
         * is [BackupCodes.TryAgain], by the rule a code shown follows ([settled], [lostOrMoved]): the keys
         * not given just now, readying them stopped short, the pair moved to a new key while they opened,
         * the form before's key not given just now.
         */
        suspend fun open(sealed: Collection<String>, reason: String, session: UnlockSession): BackupCodes {
            val before = withContext(work) { openedAsBefore(sealed) }
            val pairs = sealed.filter { it.startsWith(SealedText.V2_PREFIX) }
            return when {
                before == null -> BackupCodes.TryAgain
                pairs.isEmpty() -> BackupCodes.Opened(before, asked = false)
                else -> when (val keys = settled()) {
                    is Settled.NotNow -> passing(keys.why) ?: BackupCodes.Opened(before, asked = false)
                    is Settled.Keys -> withThePair(before, pairs, keys.ready, reason, session)
                }
            }
        }

        /**
         * [pairs] opened with the current pair, beside [before]: through the phone's key once, unless only
         * the recovery code opens it, so nothing is asked and they travel as kept.
         */
        private suspend fun withThePair(
            before: Map<String, String>,
            pairs: List<String>,
            ready: State.Ready,
            reason: String,
            session: UnlockSession,
        ): BackupCodes {
            val wrapped = ready.keys.current.wrapped
            val current = pairs.filter { CodeStanding.of(it, ready.keys) == CodeStanding.CURRENT_PAIR }
            if (ready.needsTheCode || wrapped == null || current.isEmpty()) {
                return BackupCodes.Opened(before, asked = false)
            }
            return when (val opening = opener.openAll(current, ready.keys, wrapped, reason, session)) {
                is CodeOpener.All.Opened -> BackupCodes.Opened(before + opening.codes, asked = true)
                CodeOpener.All.NotAuthenticated -> BackupCodes.NotAuthenticated
                is CodeOpener.All.NotOpened -> {
                    val why = if (opening.why == CodeNotOpened.KEY_LOST) {
                        withContext(work) { lostOrMoved(ready.keys) }
                    } else {
                        opening.why
                    }
                    // They didn't open for good: they travel as kept. A key the phone took back was gone
                    // before the unlock could be asked, so the backup still asks its own question.
                    passing(why) ?: BackupCodes.Opened(before, asked = why != CodeNotOpened.KEY_LOST)
                }
            }
        }

        /** [BackupCodes.TryAgain] for a passing refusal: no backup is made with codes that should have opened. */
        private fun passing(why: CodeNotOpened): BackupCodes? = BackupCodes.TryAgain.takeIf {
            why == CodeNotOpened.TRY_AGAIN
        }

        /**
         * How many of [sealed] are closed on this phone, so a backup carries them sealed and no other
         * phone opens them: those sealed to an older pair, and the current pair's while only the
         * recovery code opens it. None while the keys aren't ready here.
         */
        fun closedHere(sealed: Collection<String>): Int {
            val ready = state as? State.Ready ?: return 0
            return sealed.filter { it.startsWith(SealedText.V2_PREFIX) }.count { code ->
                when (CodeStanding.of(code, ready.keys)) {
                    CodeStanding.OLDER_PAIR -> true
                    CodeStanding.CURRENT_PAIR -> ready.needsTheCode
                    CodeStanding.UNKNOWN -> false
                }
            }
        }

        /**
         * Whether [sealed] still opens on this phone: one of the form before if its key opens it, one
         * sealed to a pair if the phone keeps that pair, a code waiting on the recovery code included.
         * Keys that can't be read just now, or that a later build wrote, can't tell: it counts as opening.
         */
        fun opensHere(sealed: String): Boolean = when {
            sealed.startsWith(SealedText.PREFIX) -> opensAsBefore(sealed)
            sealed.startsWith(SealedText.V2_PREFIX) -> when (val now = state) {
                is State.Ready -> CodeStanding.of(sealed, now.keys) != CodeStanding.UNKNOWN
                is State.Closed -> now.why != ClosedWhy.LOST
                State.NoPairYet -> false
                State.Preparing -> true
            }
            else -> true
        }

        /**
         * The codes of the form before among [sealed], opened by their key here; one it no longer opens is
         * left out. None when the key isn't given just now: a passing refusal.
         */
        private fun openedAsBefore(sealed: Collection<String>): Map<String, String>? {
            val opened = mutableMapOf<String, String>()
            for (code in sealed.filter { it.startsWith(SealedText.PREFIX) }) {
                try {
                    opened[code] = legacy.open(code)
                } catch (_: SecretFieldError.Unreadable) {
                    // No key here opens it: it travels as it is kept.
                } catch (_: SecretFieldError) {
                    return null
                }
            }
            return opened
        }

        private fun opensAsBefore(sealed: String): Boolean = try {
            legacy.open(sealed)
            true
        } catch (_: SecretFieldError.Unreadable) {
            false
        } catch (_: SecretFieldError) {
            true
        }
    }

    private companion object {
        const val MAKING = "codes.makeFirstPair"
        const val MAKING_NEW = "codes.makeNewPair"
        const val MARKING = "codes.markRecoveryCodeSeen"
        const val REOPENING = "codes.openWithRecoveryCode"
        const val LOCKING = "codes.lockWithTheScreenLock"
        const val SWEEPING = "codes.sweep"
    }
}

/** A code sealed to the current pair opened through the phone's key: the key's work away from the main thread. */
internal class CodeOpener(
    private val phoneKeys: PhoneKeys,
    private val halves: HalfSealing,
    private val work: CoroutineDispatcher,
) {
    suspend fun open(
        sealed: String,
        kept: CodeKeys,
        wrapped: WrappedHalf,
        reason: String,
        session: UnlockSession,
    ): CodeOpening = when (val half = through(kept, wrapped, reason, session) { CodeSealing.open(sealed, it.pair) }) {
        is Through.Done -> CodeOpening.Opened(half.value)
        Through.NotAuthenticated -> CodeOpening.NotAuthenticated
        is Through.NotOpened -> CodeOpening.NotOpened(half.why)
    }

    /**
     * Every code of [sealed] opened with the current pair's half, let through once by the phone's unlock,
     * the half wiped as soon as they are. One that doesn't open is left out.
     */
    suspend fun openAll(
        sealed: List<String>,
        kept: CodeKeys,
        wrapped: WrappedHalf,
        reason: String,
        session: UnlockSession,
    ): All = when (val half = through(kept, wrapped, reason, session) { opened(sealed, it.pair) }) {
        is Through.Done -> All.Opened(half.value)
        Through.NotAuthenticated -> All.NotAuthenticated
        is Through.NotOpened -> All.NotOpened(half.why)
    }

    /** How opening every code of a backup through the phone's key ended ([openAll]). */
    sealed interface All {
        class Opened(val codes: Map<String, String>) : All

        data object NotAuthenticated : All

        class NotOpened(val why: CodeNotOpened) : All
    }

    private fun opened(sealed: List<String>, pair: CodePair): Map<String, String> = sealed.mapNotNull { code ->
        try {
            code to CodeSealing.open(code, pair)
        } catch (_: SecretFieldError) {
            null
        }
    }.toMap()

    /** The current pair's recovery code, kept with its private half, after the phone's unlock. */
    suspend fun recoveryCode(
        kept: CodeKeys,
        wrapped: WrappedHalf,
        reason: String,
        session: UnlockSession,
    ): RecoveryReveal = when (val half = through(kept, wrapped, reason, session) { it.code }) {
        is Through.Done -> RecoveryReveal.Shown(half.value)
        Through.NotAuthenticated -> RecoveryReveal.NotAuthenticated
        is Through.NotOpened -> RecoveryReveal.NotShown(half.why)
    }

    /** How opening the pair's half through the phone's key ended: [Done] with what was made of it. */
    private sealed interface Through<out T> {
        class Done<T>(val value: T) : Through<T>

        data object NotAuthenticated : Through<Nothing>

        class NotOpened(val why: CodeNotOpened) : Through<Nothing>
    }

    /** [taking] given the current pair's half and recovery code, opened through the phone's key after its unlock. */
    private suspend fun <T> through(
        kept: CodeKeys,
        wrapped: WrappedHalf,
        reason: String,
        session: UnlockSession,
        taking: (HalfSealing.Unwrapped) -> T,
    ): Through<T> = try {
        val cipher = withContext(work) { phoneKeys.opener(kept.phoneKey) }
        when (val authorised = authorised(cipher, kept.phoneKey.kind, reason, session)) {
            null -> Through.NotAuthenticated
            else -> withContext(work) { Through.Done(halves.unwrap(authorised, wrapped, kept.current).use(taking)) }
        }
    } catch (_: PhoneKeyLost) {
        Through.NotOpened(CodeNotOpened.KEY_LOST)
    } catch (_: SecretFieldError) {
        Through.NotOpened(CodeNotOpened.UNKNOWN)
    } catch (_: GeneralSecurityException) {
        Through.NotOpened(CodeNotOpened.TRY_AGAIN)
    } catch (_: ProviderException) {
        // The phone's key store refuses this way too, as a runtime error, for something passing.
        Through.NotOpened(CodeNotOpened.TRY_AGAIN)
    }

    /** [cipher] let through for this one code: by the phone's unlock for a key that asks. */
    private suspend fun authorised(
        cipher: Cipher,
        kind: PhoneKeyKind,
        reason: String,
        session: UnlockSession,
    ): Cipher? = when (kind) {
        PhoneKeyKind.UNLOCK -> (session.confirmWithKey(reason, cipher) as? KeyAnswer.Authorized)?.cipher
        PhoneKeyKind.OPEN -> cipher.takeIf { session.confirmFresh(reason) == UnlockResult.SUCCESS }
    }
}

/**
 * A pair's private half and its recovery code sealed for the phone's own key and opened again: a key of
 * their own, AES-256-GCM tied to the pair, itself sealed to the phone key ([PhoneKeys.wrapKey]).
 */
internal class HalfSealing(private val phoneKeys: PhoneKeys, private val random: SecureRandom) {
    /** [pair]'s private half and its recovery [code] sealed for [phoneKey]: a key of their own, sealed to it. */
    fun wrap(phoneKey: PhoneKeyInfo, pair: CodePair, code: RecoveryCode): WrappedHalf {
        val key = ByteArray(KEY_BYTES).also { random.nextBytes(it) }
        val payload = pair.scalar + code.written.toByteArray(Charsets.US_ASCII)
        return try {
            val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
            val box = gcm(Cipher.ENCRYPT_MODE, key, nonce, pair.id).doFinal(payload)
            WrappedHalf(phoneKeys.wrapKey(phoneKey.alias, key), nonce, box)
        } finally {
            key.fill(0)
            payload.fill(0)
        }
    }

    /** What [wrapped] holds, through [cipher], the phone key's opener let through. */
    fun unwrap(cipher: Cipher, wrapped: WrappedHalf, pair: KeptPair): Unwrapped {
        val key = cipher.doFinal(wrapped.key)
        val payload = try {
            gcm(Cipher.DECRYPT_MODE, key, wrapped.nonce, pair.id).doFinal(wrapped.box)
        } finally {
            key.fill(0)
        }
        return try {
            val written = payload.takeIf { it.size == CodeSealing.SCALAR_BYTES + RecoveryCode.LENGTH }
                ?.let { String(it, CodeSealing.SCALAR_BYTES, RecoveryCode.LENGTH, Charsets.US_ASCII) }
            val code = written?.let { RecoveryCode.read(it) }
                ?: throw GeneralSecurityException("The kept keys don't read")
            Unwrapped(CodePair(pair.point, payload.copyOfRange(0, CodeSealing.SCALAR_BYTES)), code)
        } finally {
            payload.fill(0)
        }
    }

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, id: PairId): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(CONTEXT + id.bytes)
        }

    /** A pair's private half and its recovery code, opened: closing wipes the half. */
    class Unwrapped(val pair: CodePair, val code: RecoveryCode) : AutoCloseable {
        override fun close() = pair.close()
    }

    private companion object {
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        val CONTEXT = "dosar keys v2".toByteArray(Charsets.US_ASCII)
    }
}
