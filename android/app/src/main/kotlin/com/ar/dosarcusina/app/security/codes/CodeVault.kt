package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.locks.KeyAnswer
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import java.security.GeneralSecurityException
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
 * the keys are ready ([prepare], after the binder opens), codes are sealed and opened as before
 * ([legacy], [SealedText.PREFIX]).
 */
class CodeVault(
    private val legacy: SecretSealer,
    private val phoneKeys: PhoneKeys,
    private val file: KeysFileStore,
    /** Whether the phone has a screen lock now, which a new phone key's kind follows. */
    private val hasScreenLock: () -> Boolean,
    private val log: PersistenceLog,
    private val random: SecureRandom = SecureRandom(),
    private val recoveryIterations: Int = RecoveryBox.ITERATIONS,
) : SecretSealer {
    @Volatile
    private var keys: CodeKeys? = null
    private val preparing = Any()
    private val halves = HalfSealing(phoneKeys, random)

    /** Whether new codes are sealed to the current pair. */
    val isReady: Boolean get() = keys != null

    /** [plain] sealed to the current pair once the keys are ready, as before until then. */
    override fun seal(plain: String): String {
        val current = keys?.current ?: return legacy.seal(plain)
        return CodeSealing.seal(plain, current.point, random)
    }

    /**
     * A code of the form before ([SealedText.PREFIX]) opened as before. One sealed to a pair opens only
     * through the phone's unlock ([reveal]), so here it is [SecretFieldError.Unreadable].
     */
    override fun open(sealed: String): String =
        if (sealed.startsWith(SealedText.V2_PREFIX)) throw SecretFieldError.Unreadable() else legacy.open(sealed)

    /** Where [sealed] stands with this phone's keys. */
    fun standing(sealed: String): CodeStanding = CodeStanding.of(sealed, keys)

    /**
     * Readies the keys once the binder is open, away from the main thread: reads `keys.json`, makes the
     * first pair when there is none and the binder holds no code sealed to one ([binderHoldsSealedToAPair]),
     * moves the current pair to a key the unlock opens once the phone has a screen lock, and lets go of
     * phone keys nothing names. Keys that were kept and can't be read are never replaced by a new pair.
     */
    fun prepare(binderHoldsSealedToAPair: Boolean): Unit = synchronized(preparing) {
        val read = file.read()
        when {
            read is KeysFileStore.Read.Found -> {
                keys = read.keys
                log.attempt(LOCKING) { lockWithTheScreenLock() }
                log.attempt(SWEEPING) { sweep() }
            }
            read is KeysFileStore.Read.None && !binderHoldsSealedToAPair -> log.attempt(MAKING) { makeFirstPair() }
            // Keys kept that don't read, or none while the binder holds codes sealed to a pair: no new pair.
            else -> Unit
        }
    }

    /**
     * [sealed], a code sealed to a pair, opened after the phone's unlock lets the pair's private half
     * through: asked every time, as for any code (`SecretReveal`), never opening the session.
     */
    suspend fun reveal(sealed: String, reason: String, session: UnlockSession): CodeOpening {
        val kept = keys
        val ready = kept?.takeIf { CodeStanding.of(sealed, it) == CodeStanding.CURRENT_PAIR }
        val wrapped = ready?.current?.wrapped
        return if (ready == null || wrapped == null) {
            CodeOpening.NotOpened(CodeNotOpened.of(CodeStanding.of(sealed, kept)))
        } else {
            openWithPhoneKey(sealed, ready, wrapped, reason, session)
        }
    }

    private suspend fun openWithPhoneKey(
        sealed: String,
        kept: CodeKeys,
        wrapped: WrappedHalf,
        reason: String,
        session: UnlockSession,
    ): CodeOpening = try {
        val cipher = phoneKeys.opener(kept.phoneKey.alias)
        when (val authorised = authorised(cipher, kept.phoneKey.kind, reason, session)) {
            null -> CodeOpening.NotAuthenticated
            else -> halves.unwrap(authorised, wrapped, kept.current).use { opened ->
                CodeOpening.Opened(CodeSealing.open(sealed, opened.pair))
            }
        }
    } catch (_: PhoneKeyLost) {
        CodeOpening.NotOpened(CodeNotOpened.KEY_LOST)
    } catch (_: SecretFieldError) {
        CodeOpening.NotOpened(CodeNotOpened.UNKNOWN)
    } catch (_: GeneralSecurityException) {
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

    private fun makeFirstPair() {
        val phoneKey = phoneKeys.make(PhoneKeys.newAlias(), kindForThisPhone())
        var kept = false
        try {
            val made = CodeSealing.newPair(random).use { pair ->
                val code = RecoveryCode.random(random)
                val recovery = RecoveryBox.seal(pair.scalar, code, pair.id, random, recoveryIterations)
                val first = KeptPair(pair.id, pair.point, recovery, halves.wrap(phoneKey, pair, code), codeSeen = false)
                CodeKeys(phoneKey, listOf(first))
            }
            file.write(made)
            keys = made
            kept = true
        } finally {
            // Nothing names a phone key the keys weren't kept with, so it goes with the step that made it.
            if (!kept) phoneKeys.delete(phoneKey.alias)
        }
    }

    /**
     * A phone that had no screen lock when its key was made has one now: the current pair goes to a new
     * key the unlock opens, and the key before goes only once the keys that no longer need it are kept.
     */
    private fun lockWithTheScreenLock() {
        val kept = keys ?: return
        if (kept.phoneKey.kind != PhoneKeyKind.OPEN || !hasScreenLock()) return
        val wrapped = kept.current.wrapped ?: return
        halves.unwrap(phoneKeys.opener(kept.phoneKey.alias), wrapped, kept.current).use { opened ->
            val phoneKey = phoneKeys.make(PhoneKeys.newAlias(), PhoneKeyKind.UNLOCK)
            var written = false
            try {
                val rekeyed = kept.rekeyed(phoneKey, halves.wrap(phoneKey, opened.pair, opened.code))
                file.write(rekeyed)
                keys = rekeyed
                written = true
            } finally {
                if (!written) phoneKeys.delete(phoneKey.alias)
            }
        }
        phoneKeys.delete(kept.phoneKey.alias)
    }

    /** Phone keys of ours that neither `keys.json` nor `.previous` names go, once both that are there read. */
    private fun sweep() {
        val named = file.namedAliases() ?: return
        phoneKeys.ours().filterNot(named::contains).forEach(phoneKeys::delete)
    }

    private fun kindForThisPhone(): PhoneKeyKind = if (hasScreenLock()) PhoneKeyKind.UNLOCK else PhoneKeyKind.OPEN

    private companion object {
        const val MAKING = "codes.makeFirstPair"
        const val LOCKING = "codes.lockWithTheScreenLock"
        const val SWEEPING = "codes.sweep"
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
