package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.store.security.SecretFieldError
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom

/**
 * Proves keys work before they are kept: the pair seals a code and opens it again, the recovery code
 * opens its box to the pair's private half, and the phone opens what is sealed to its own kind of key,
 * with a key of its own that opens without asking (a key the unlock opens can't be proven without
 * asking). Keys that don't hold are never written, so a phone that pads its keys another way is found
 * here, not as a code that never opens.
 */
internal class KeysProbe(private val phoneKeys: PhoneKeys, private val random: SecureRandom) {
    /** Whether [pair], its recovery [code] and [recovery], and phone keys of [size] bits all hold. */
    fun holds(pair: CodePair, code: RecoveryCode, recovery: RecoveryBox, size: Int): Boolean = try {
        pairOpens(pair) && recoveryOpens(pair, code, recovery) && phonePadsAsSealed(size)
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: ProviderException) {
        false
    } catch (_: SecretFieldError) {
        false
    }

    private fun pairOpens(pair: CodePair): Boolean {
        val sample = RecoveryCode.random(random).written
        return CodeSealing.open(CodeSealing.seal(sample, pair.point, random), pair) == sample
    }

    private fun recoveryOpens(pair: CodePair, code: RecoveryCode, recovery: RecoveryBox): Boolean {
        val opened = recovery.open(code, pair.id) ?: return false
        return opened.contentEquals(pair.scalar).also { opened.fill(0) }
    }

    private fun phonePadsAsSealed(size: Int): Boolean {
        val alias = phoneKeys.newAlias()
        return try {
            val made = phoneKeys.make(alias, PhoneKeyKind.OPEN, size)
            val sample = ByteArray(SAMPLE_BYTES).also { random.nextBytes(it) }
            phoneKeys.opener(made).doFinal(phoneKeys.wrapKey(alias, sample)).contentEquals(sample)
        } finally {
            phoneKeys.delete(alias)
        }
    }

    private companion object {
        /** As long as the key a wrapped half seals. */
        const val SAMPLE_BYTES = 32
    }
}

/**
 * The work that keeps the codes' keys: making the first pair, moving the current pair to a key the
 * unlock opens once the phone has a screen lock, letting go of phone keys nothing names, and telling
 * whether the phone still has its key. Every step keeps `keys.json` before a phone key goes, and takes
 * back a phone key it made when its keys weren't kept.
 */
internal class KeysUpkeep(
    private val phoneKeys: PhoneKeys,
    private val file: KeysFileStore,
    private val hasScreenLock: () -> Boolean,
    private val random: SecureRandom,
    private val recoveryIterations: Int,
) {
    private val halves = HalfSealing(phoneKeys, random)
    private val probe = KeysProbe(phoneKeys, random)

    /** The first pair, proven ([KeysProbe]) and kept; it throws, keeping nothing, when it can't be. */
    fun firstPair(): CodeKeys = newPair(replacing = null).keys

    /**
     * A new pair with a new recovery code, proven and kept as the current one after every pair of
     * [replacing], which stay for good with nothing sealed for a phone key (a code sealed to one, in the
     * binder or a backup, still opens with its recovery code); its phone key goes once they are kept.
     * It throws, keeping nothing, when it can't be. The new code is handed back once, to be shown.
     */
    fun newPair(replacing: CodeKeys?): MadePair {
        val older = replacing?.pairs.orEmpty()
        val phoneKey = phoneKeys.make(phoneKeys.newAlias(), kindForThisPhone())
        var kept = false
        try {
            val made = CodeSealing.newPair(random).use { pair ->
                val code = RecoveryCode.random(random)
                val recovery = RecoveryBox.seal(pair.scalar, code, pair.id, random, recoveryIterations)
                if (!probe.holds(pair, code, recovery, phoneKey.size)) throw GeneralSecurityException("Unproven")
                val wrapped = halves.wrap(phoneKey, pair, code)
                val current = KeptPair(pair.id, pair.point, recovery, wrapped, codeSeen = false)
                MadePair(CodeKeys(phoneKey, older.map { it.sealedFor(null) } + current), code)
            }
            file.write(made.keys)
            kept = true
            replacing?.let { runCatching { phoneKeys.delete(it.phoneKey.alias) } }
            return made
        } finally {
            // Nothing names a phone key the keys weren't kept with, so it goes with the step that made it.
            if (!kept) phoneKeys.delete(phoneKey.alias)
        }
    }

    /**
     * [kept]'s current pair opened with its recovery [code] and sealed for a new phone key of this
     * phone's kind, proven and kept, its code marked as written down (it was just typed); the key before
     * goes once they are. None when [code] isn't the current pair's, an older one's included; it throws,
     * keeping nothing, when the new key can't be proven or kept.
     */
    fun reopened(kept: CodeKeys, code: RecoveryCode): CodeKeys? {
        val scalar = kept.current.recovery.open(code, kept.current.id) ?: return null
        val reopened = CodePair(kept.current.point, scalar).use { pair ->
            val phoneKey = phoneKeys.make(phoneKeys.newAlias(), kindForThisPhone())
            var written = false
            try {
                if (!probe.holds(pair, code, kept.current.recovery, phoneKey.size)) {
                    throw GeneralSecurityException("Unproven")
                }
                kept.rekeyed(phoneKey, halves.wrap(phoneKey, pair, code)).withCurrentSeen().also {
                    file.write(it)
                    written = true
                }
            } finally {
                if (!written) phoneKeys.delete(phoneKey.alias)
            }
        }
        // Gone already as a rule; one the phone keeps anyway goes with the next sweep.
        runCatching { phoneKeys.delete(kept.phoneKey.alias) }
        return reopened
    }

    /** [kept] with its current pair's recovery code marked as written down, kept. */
    fun seen(kept: CodeKeys): CodeKeys = kept.withCurrentSeen().also { file.write(it) }

    /**
     * The older pair of [kept] whose recovery [code] it is, opened: every older pair is tried, since a
     * new code can be made more than once. None when it is none of theirs.
     */
    fun olderOpened(kept: CodeKeys, code: RecoveryCode): CodePair? =
        kept.pairs.dropLast(1).firstNotNullOfOrNull { older ->
            older.recovery.open(code, older.id)?.let { CodePair(older.point, it) }
        }

    /**
     * [kept], on a phone that had no screen lock when its key was made and has one now, moved to a new key
     * the unlock opens and kept; the key before goes only once they are. [kept] itself otherwise.
     */
    fun lockedWithTheScreenLock(kept: CodeKeys): CodeKeys {
        val wrapped = kept.current.wrapped
        if (kept.phoneKey.kind != PhoneKeyKind.OPEN || !hasScreenLock() || wrapped == null) return kept
        val rekeyed = halves.unwrap(phoneKeys.opener(kept.phoneKey), wrapped, kept.current).use { opened ->
            val phoneKey = phoneKeys.make(phoneKeys.newAlias(), PhoneKeyKind.UNLOCK)
            var written = false
            try {
                val recovery = kept.current.recovery
                if (!probe.holds(opened.pair, opened.code, recovery, phoneKey.size)) {
                    throw GeneralSecurityException("Unproven")
                }
                kept.rekeyed(phoneKey, halves.wrap(phoneKey, opened.pair, opened.code)).also {
                    file.write(it)
                    written = true
                }
            } finally {
                if (!written) phoneKeys.delete(phoneKey.alias)
            }
        }
        phoneKeys.delete(kept.phoneKey.alias)
        return rekeyed
    }

    /**
     * Phone keys of ours that neither `keys.json` nor `.previous` names go, once both that are there read.
     * One the phone won't let go of doesn't keep the others: each is tried, and the first refusal is
     * passed on after them.
     */
    fun sweep() {
        val named = file.namedAliases() ?: return
        val refusals = phoneKeys.ours().filterNot(named::contains).mapNotNull { alias ->
            runCatching { phoneKeys.delete(alias) }.exceptionOrNull()
        }
        refusals.firstOrNull()?.let { throw it }
    }

    /**
     * Whether the phone still has [kept]'s own key: asking for its opener asks nothing of the person. A
     * passing refusal says it is still there.
     */
    fun phoneKeyThere(kept: CodeKeys): Boolean = try {
        phoneKeys.opener(kept.phoneKey)
        true
    } catch (_: PhoneKeyLost) {
        false
    } catch (_: GeneralSecurityException) {
        true
    } catch (_: ProviderException) {
        true
    }

    private fun kindForThisPhone(): PhoneKeyKind = if (hasScreenLock()) PhoneKeyKind.UNLOCK else PhoneKeyKind.OPEN
}

/** A pair just made: the keys kept with it, and its recovery code, to be shown once. */
internal class MadePair(val keys: CodeKeys, val code: RecoveryCode)
