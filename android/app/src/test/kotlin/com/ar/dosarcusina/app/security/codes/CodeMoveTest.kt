package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.ChangeOrigin
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.security.BinderCodes
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * The codes of the first form move to the binder's pair in one app-made step, wherever a section keeps
 * them, and open there; one the key of before doesn't open stays as it is, and keeps that key.
 */
class CodeMoveTest {
    @TempDir
    lateinit var folder: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")
    private val random = SecureRandom()
    private val legacy = LegacyCodes(KeystoreSecretSealer.ephemeral(), keyKept = { true }, forgetKey = {})
    private val failures = mutableListOf<String>()
    private val phoneKeys = SoftwarePhoneKeys()

    // Made once JUnit has given the test its folder.
    private val vault by lazy {
        CodeVault(
            legacy = legacy,
            phoneKeys = phoneKeys,
            file = KeysFileStore(File(folder, "secrets")) {},
            hasScreenLock = { false },
            log = PersistenceLog { failures += it.step },
            random = random,
            recoveryIterations = FEW_ROUNDS,
        )
    }

    private val session = UnlockSession(prompt = LockPrompt { UnlockResult.SUCCESS }, monotonicClock = { 0L })

    private fun openBinder(): OpenBinder {
        val graph = AppGraph(
            places = AppPlaces.under(File(folder, "files"), File(folder, "cache")),
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = { it.run() },
            sealer = vault,
        ) { now }
        return (graph.open() as BinderState.Ready).binder
    }

    @Test
    fun `codes of the first form move to the pair, open there, and no change time moves`() = runBlocking {
        val binder = openBinder()
        try {
            val card = card(binder)
            val later = """{"type":"fromALaterBuild","code":"${legacy.seal(PIN)}"}"""
            binder.unit.perform(ChangeOrigin.APP) { step ->
                val row = checkNotNull(step.row(Tables.assets, card.pk))
                step.update(row.copy(valuesData = row.valuesData?.replaceFirst("{", """{"later":$later,""")))
            }
            binder.refreshSnapshot()
            val before = stored(binder, card)
            assertEquals(3, BinderCodes.sealedIn(before).count { it.startsWith(SealedText.PREFIX) })
            vault.prepare(binderHoldsSealedToAPair = false)
            assertTrue(vault.isReady)

            assertEquals(CodeMove.Moved(moved = 3, left = 0), CodeMove.move(binder.unit, vault, legacy))
            binder.refreshSnapshot()
            val after = stored(binder, card)
            val codes = BinderCodes.sealedIn(after).toList()
            assertEquals(3, codes.size)
            assertTrue(codes.all { it.startsWith(SealedText.V2_PREFIX) }, "Every code moved, the later build's too")
            codes.forEach { assertEquals(PIN, (vault.reveal(it, "PIN", session) as CodeOpening.Opened).code) }
            assertEquals(before.updatedAt, after.updatedAt, "The app's own step")
            assertFalse(BinderCodes.holdsFormBefore(binder.snapshot.value))
            assertEquals(CodeMove.Moved(moved = 0, left = 0), CodeMove.move(binder.unit, vault, legacy))
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a code the key of before doesn't open stays as it is, and so does that key`() = runBlocking {
        val binder = openBinder()
        try {
            val card = card(binder)
            val elsewhere = KeystoreSecretSealer.ephemeral().seal(PIN)
            binder.unit.perform(ChangeOrigin.APP) { step ->
                val row = checkNotNull(step.row(Tables.assets, card.pk))
                step.update(row.copy(valuesData = row.valuesData?.replaceFirst("{", """{"later":"$elsewhere",""")))
            }
            vault.prepare(binderHoldsSealedToAPair = false)
            assertEquals(CodeMove.Moved(moved = 2, left = 1), CodeMove.move(binder.unit, vault, legacy))
            binder.refreshSnapshot()
            assertTrue(elsewhere in BinderCodes.sealedIn(stored(binder, card)).toList())
            assertTrue(BinderCodes.holdsFormBefore(binder.snapshot.value))
            var forgotten = false
            val holder = LegacyCodes(legacy, keyKept = { true }, forgetKey = { forgotten = true })
            val went = holder.forgetUnlessNeeded(
                stillNeeded = { BinderCodes.holdsFormBefore(binder.snapshot.value) },
                writtenThrough = { binder.store.writtenThrough() },
            )
            assertFalse(went)
            assertFalse(forgotten)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `nothing moves before the keys are ready`() = runBlocking {
        val binder = openBinder()
        try {
            card(binder)
            CodeMove.follow(binder.snapshot.value, binder.unit, vault, legacy, PersistenceLog { failures += it.step })
            binder.refreshSnapshot()
            assertTrue(BinderCodes.sealed(binder.snapshot.value).all { it.startsWith(SealedText.PREFIX) })
            assertTrue(failures.isEmpty())
        } finally {
            binder.close()
        }
    }

    @Test
    fun `the old recovery code moves the codes sealed to its pair to the current one, and its pair stays`() =
        runBlocking {
            val binder = openBinder()
            try {
                vault.prepare(binderHoldsSealedToAPair = false)
                val card = card(binder)
                val old = (vault.recovery.code("Arată codul de recuperare", session) as RecoveryReveal.Shown).code
                phoneKeys.ours().forEach(phoneKeys::lose)
                vault.checkAgain()
                val newCode = checkNotNull(vault.recovery.newCode())
                val before = stored(binder, card)
                assertTrue(BinderCodes.sealedIn(before).all { CodeStanding.of(it, keys()) == CodeStanding.OLDER_PAIR })

                assertEquals(RecoveryOpening.WRONG_CODE, CodeMove.fromOlderPair(newCode, binder.unit, vault, log))
                assertEquals(RecoveryOpening.OPENED, CodeMove.fromOlderPair(old, binder.unit, vault, log))
                binder.refreshSnapshot()
                val after = stored(binder, card)
                val codes = BinderCodes.sealedIn(after).toList()
                assertEquals(2, codes.size)
                assertTrue(codes.all { CodeStanding.of(it, keys()) == CodeStanding.CURRENT_PAIR })
                codes.forEach { assertEquals(PIN, (vault.reveal(it, "PIN", session) as CodeOpening.Opened).code) }
                assertEquals(before.updatedAt, after.updatedAt, "The app's own step")
                assertEquals(2, keys().pairs.size, "The older pair stays for the codes a backup carries")
                assertTrue(failures.isEmpty())
            } finally {
                binder.close()
            }
        }

    @Test
    fun `a damaged code stays sealed to its pair, and the old recovery code still opens the others`() =
        runBlocking {
            val binder = openBinder()
            try {
                vault.prepare(binderHoldsSealedToAPair = false)
                val card = card(binder)
                val old = (vault.recovery.code("Arată codul de recuperare", session) as RecoveryReveal.Shown).code
                val alarm = stored(binder, card).keptFacts.items.single()
                val broken = CustomFact(UUID.randomUUID(), "Cod poartă", damaged(alarm.value), isSecret = true)
                binder.assets.setCustomFacts(stored(binder, card), listOf(alarm, broken))
                phoneKeys.ours().forEach(phoneKeys::lose)
                vault.checkAgain()
                checkNotNull(vault.recovery.newCode())

                assertEquals(RecoveryOpening.OPENED, CodeMove.fromOlderPair(old, binder.unit, vault, log))
                binder.refreshSnapshot()
                val standings = BinderCodes.sealedIn(stored(binder, card)).map { CodeStanding.of(it, keys()) }.toList()
                assertEquals(2, standings.count { it == CodeStanding.CURRENT_PAIR }, "The others moved")
                assertEquals(listOf(CodeStanding.OLDER_PAIR), standings.filter { it != CodeStanding.CURRENT_PAIR })
                assertTrue(failures.isEmpty())
            } finally {
                binder.close()
            }
        }

    /** [sealed] with its last byte changed: still sealed to its pair, opened by no key. */
    private fun damaged(sealed: String): String {
        val bytes = Base64.getDecoder().decode(sealed.removePrefix(SealedText.V2_PREFIX))
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        return SealedText.V2_PREFIX + Base64.getEncoder().encodeToString(bytes)
    }

    private val log = PersistenceLog { failures += it.step }

    private fun keys(): CodeKeys =
        checkNotNull(CodeKeys.read(MachineText.parse(File(folder, "secrets/keys.json").readText())))

    /** An electronic identity card with its PIN and a code under Date importante, sealed as before the keys. */
    private fun card(binder: OpenBinder): Asset {
        val documents = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.DOCUMENTS)
        val values = FieldValues(
            mapOf(
                "document.type" to FieldValue.Text("documentType.idCard"),
                "document.variant" to FieldValue.Text("documentVariant.idCard.electronic"),
                "document.pinAuthentication" to FieldValue.Text(PIN),
            ),
        )
        val card = binder.assets.create("Carte de identitate", documents, values)
        val alarm = CustomFact(UUID.randomUUID(), "Cod alarmă", PIN, isSecret = true)
        binder.assets.setCustomFacts(card, listOf(alarm))
        binder.refreshSnapshot()
        return card
    }

    private fun stored(binder: OpenBinder, asset: Asset): Asset =
        binder.snapshot.value.all(Tables.assets).single { it.id == asset.id }

    private companion object {
        const val PIN = "0000"
        const val FEW_ROUNDS = 1000
    }
}
