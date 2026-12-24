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

/**
 * The binder's codes on this phone (an identity card's PIN, an alarm code): sealed to the binder's
 * current pair of keys ([CodeSealing], [SealedText.V2_PREFIX]), which needs no question, and opened with
 * the pair's private half, which only the phone's unlock gives, once for each code shown or copied.
 *
 * The pairs are kept in `keys.json` ([KeysFileStore]): the current one's private half sealed for the
 * phone's own key ([PhoneKeys], an alias of its own each) and every pair's for its recovery code. Until
 * [prepare] has ended (after the binder opens), and when the first pair couldn't be made, codes are sealed
 * and opened as before ([legacy], [SealedText.PREFIX]). Once keys were kept, a code is never sealed the
 * way before: while they can't be used here, saving one is refused ([SecretFieldError.KeyUnavailable]).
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
    /** How far the keys are. */
    private sealed interface State {
        /** [prepare] hasn't ended: codes are sealed as before, and a code to open waits for it. */
        data object Preparing : State

        /** The first pair couldn't be made; the next start tries again, and codes are sealed as before. */
        data object NoPairYet : State

        /** The keys, and whether the phone took its own key back (only the recovery code opens them). */
        class Ready(val keys: CodeKeys, val phoneKeyLost: Boolean) : State

        /**
         * Keys were kept that can't be used here: nothing is sealed or made until they can. [justNow]: the
         * phone didn't give the file this time, so it is read again when it is next needed.
         */
        class Closed(val justNow: Boolean) : State
    }

    @Volatile
    private var state: State = State.Preparing
    private val preparing = Any()
    private val prepared = CompletableDeferred<Unit>()
    private val upkeep = KeysUpkeep(phoneKeys, file, hasScreenLock, random, recoveryIterations)
    private val opener = CodeOpener(phoneKeys, HalfSealing(phoneKeys, random), work)

    /** Whether new codes are sealed to the current pair. */
    val isReady: Boolean get() = (state as? State.Ready)?.phoneKeyLost == false

    /**
     * [plain] sealed to the current pair once the keys are ready, as before until [prepare] has ended or
     * while there is no pair yet; refused while kept keys can't be used, or the phone's own key is gone.
     */
    override fun seal(plain: String): String = when (val now = state) {
        State.Preparing, State.NoPairYet -> legacy.seal(plain)
        is State.Ready -> {
            if (now.phoneKeyLost) throw SecretFieldError.KeyUnavailable()
            CodeSealing.seal(plain, now.keys.current.point, random)
        }
        is State.Closed -> throw SecretFieldError.KeyUnavailable()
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
    suspend fun reveal(sealed: String, reason: String, session: UnlockSession): CodeOpening {
        if (state == State.Preparing) prepared.await()
        if ((state as? State.Closed)?.justNow == true) withContext(work) { checkAgain() }
        return when (val now = state) {
            is State.Ready -> opened(sealed, now, reason, session)
            is State.Closed ->
                CodeOpening.NotOpened(if (now.justNow) CodeNotOpened.TRY_AGAIN else CodeNotOpened.CLOSED_HERE)
            // Readying the keys stopped short this time: they are read again at the next start.
            State.Preparing -> CodeOpening.NotOpened(CodeNotOpened.TRY_AGAIN)
            State.NoPairYet -> CodeOpening.NotOpened(CodeNotOpened.UNKNOWN)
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
        if (standing != CodeStanding.CURRENT_PAIR || wrapped == null || ready.phoneKeyLost) {
            return CodeOpening.NotOpened(CodeNotOpened.of(standing))
        }
        val opening = opener.open(sealed, ready.keys, wrapped, reason, session)
        val keyGone = (opening as? CodeOpening.NotOpened)?.why == CodeNotOpened.KEY_LOST
        // A key that went because the pair moved to a new one while this code opened was replaced, not lost.
        return if (keyGone && !withContext(work) { lost(ready.keys) }) {
            CodeOpening.NotOpened(CodeNotOpened.TRY_AGAIN)
        } else {
            opening
        }
    }

    private fun fromTheFile(binderHoldsSealedToAPair: Boolean): State = when (val read = file.read()) {
        is KeysFileStore.Read.Found -> ready(read.keys)
        KeysFileStore.Read.None -> if (binderHoldsSealedToAPair) State.Closed(justNow = false) else firstPair()
        KeysFileStore.Read.NotNow -> State.Closed(justNow = true)
        KeysFileStore.Read.Unreadable, KeysFileStore.Read.Newer -> State.Closed(justNow = false)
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
     * The phone took its key back, as opening [lostWith]'s current pair found: nothing new is sealed to it.
     * Whether these were still the keys: when they no longer are, the key went because the pair moved.
     */
    private fun lost(lostWith: CodeKeys): Boolean = synchronized(preparing) {
        val now = state
        val stillThese = now is State.Ready && now.keys === lostWith
        if (stillThese) state = State.Ready(lostWith, phoneKeyLost = true)
        stillThese
    }

    private companion object {
        const val MAKING = "codes.makeFirstPair"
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
    ): CodeOpening = try {
        val cipher = withContext(work) { phoneKeys.opener(kept.phoneKey) }
        when (val authorised = authorised(cipher, kept.phoneKey.kind, reason, session)) {
            null -> CodeOpening.NotAuthenticated
            else -> withContext(work) {
                halves.unwrap(authorised, wrapped, kept.current).use { opened ->
                    CodeOpening.Opened(CodeSealing.open(sealed, opened.pair))
                }
            }
        }
    } catch (_: PhoneKeyLost) {
        CodeOpening.NotOpened(CodeNotOpened.KEY_LOST)
    } catch (_: SecretFieldError) {
        CodeOpening.NotOpened(CodeNotOpened.UNKNOWN)
    } catch (_: GeneralSecurityException) {
        CodeOpening.NotOpened(CodeNotOpened.TRY_AGAIN)
    } catch (_: ProviderException) {
        // The phone's key store refuses this way too, as a runtime error, for something passing.
        CodeOpening.NotOpened(CodeNotOpened.TRY_AGAIN)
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
