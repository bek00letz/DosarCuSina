package com.ar.dosarcusina.archive

import com.ar.dosarcusina.archive.binder.Binder
import com.ar.dosarcusina.archive.binder.BinderAsset
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.DossierV3
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.catalog.Catalog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * The sections' codes in a backup (shared/schemas/dosar-v3.md, "Codes"), as the iOS app's
 * `BackupCodesTests` pin them: carried only inside a password, or as kept in a copy kept on the
 * phone; brought in sealed with the phone's key; a code of the phone's that still opens, one waiting
 * on the recovery code included, always stays the phone's.
 */
class ArchiveCodesTest {
    @TempDir
    lateinit var folder: File

    private val staging by lazy { File(folder, "staging").apply { mkdirs() } }

    private val bucharest: ZoneId = ZoneId.of("Europe/Bucharest")
    private val ios by lazy { File(sharedFolder, "fixtures/golden/ios") }

    /** The iOS household's identity card, whose PIN the golden archive carries, and the home with its alarm code. */
    private val card = UUID.fromString("6533efce-0ca9-4f04-9582-0f5b5c917f38")
    private val home = UUID.fromString("bb0e173e-0bdd-46d6-910c-51c9b4f122f4")
    private val alarmRow = UUID.fromString("a00733a3-34c2-40b5-a44a-802a6e114c03")
    private val pin = "document.pinAuthentication"

    /**
     * A phone's keys for the tests: it seals a code as `sealed:v2:here-<n>-…`, never the same text twice
     * (as real sealing never does, the same code included), and opens what it sealed and any code in
     * [alsoOpens] (one sealed to an older pair it keeps, or one waiting on the recovery code).
     */
    private class TestCodes(private val alsoOpens: Set<String> = emptySet()) : PhoneCodes {
        private var count = 0

        override fun seal(plain: String): String = "$HERE${++count}-$plain"

        override fun opens(sealed: String): Boolean = sealed.startsWith(HERE) || sealed in alsoOpens
    }

    /** The code [sealed] holds, when this phone's test keys sealed it. */
    private fun plain(sealed: String?): String? =
        sealed?.takeIf { it.startsWith(HERE) }?.removePrefix(HERE)?.substringAfter('-')

    private fun service(binder: TestBinder, codes: PhoneCodes = TestCodes()) = DossierArchiveService(
        binder, Catalog.builtIn, clock = Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneOffset.UTC),
        zone = { bucharest }, codes = codes,
    )

    private fun bring(
        name: String,
        binder: TestBinder = testBinder(),
        codes: PhoneCodes = TestCodes(),
        mode: ArchiveImportMode = ArchiveImportMode.REPLACE,
    ): ArchiveImportResult {
        val password = if (name.contains("password")) GoldenContents.PASSWORD else null
        val source = MemoryByteSource(File(ios, name).readBytes())
        return service(binder, codes).importArchive(source, password, mode, staging)
    }

    private fun Binder.section(id: UUID): BinderAsset = assets.first { it.id == id }

    private fun BinderAsset.pin(): String? = values.value[pin]?.textValue

    private fun BinderAsset.alarm(): CustomFact? = customFacts.items.firstOrNull { it.id == alarmRow }

    /** The household with its codes, brought in from the iOS backup with a password. */
    private fun householdWithCodes(codes: PhoneCodes = TestCodes()): TestBinder =
        testBinder().also { bring("household-password.dosar", it, codes) }

    private fun export(binder: TestBinder, password: String?, codes: CodeCarrying): File =
        File(folder, "${UUID.randomUUID()}.dosar").also {
            service(binder).export(it, password, "1.0", codes)
        }

    private fun entriesOf(file: File): Set<String> = ZipInputStream(file.inputStream()).use { zip ->
        generateSequence { zip.nextEntry }.map { it.name }.toSet()
    }

    @Test
    fun aBackupWithAPasswordBringsItsCodesSealedWithThePhonesKey() {
        val binder = householdWithCodes()
        val sealedPin = binder.binder.section(card).pin()
        assertEquals("0000", plain(sealedPin))
        val alarm = checkNotNull(binder.binder.section(home).alarm()) { "The alarm code came in" }
        assertEquals("Cod alarmă", alarm.label)
        assertEquals("0000", plain(alarm.value))
        assertFalse(alarm.value == sealedPin, "The same code is sealed apart each time")
        assertTrue(alarm.isSecret && alarm.isSensitive)
    }

    @Test
    fun aBackupWithoutAPasswordBringsNoCode() {
        val binder = testBinder()
        val result = bring("household.dosar", binder)
        assertNull(binder.binder.section(card).pin())
        assertNull(binder.binder.section(home).alarm())
        assertEquals(0, result.codesNotBack, "A backup without a password carries no code to miss")
    }

    @Test
    fun aCodeThePhoneCantSealIsCountedAndNothingOfItIsKept() {
        val binder = testBinder()
        val result = bring("household-password.dosar", binder, PhoneCodes.NONE)
        assertNull(binder.binder.section(card).pin())
        assertNull(binder.binder.section(home).alarm())
        assertEquals(2, result.codesNotBack)
    }

    @Test
    fun aBackupWithAPasswordCarriesTheCodesOpenedAndTheOthersAsKept() {
        val binder = householdWithCodes()
        val sealedPin = binder.binder.section(card).pin()!!
        val sealedAlarm = binder.binder.section(home).alarm()!!.value
        // The alarm code isn't opened: it goes as it is kept.
        val file = export(binder, GoldenContents.PASSWORD, CodeCarrying.Opened(mapOf(sealedPin to "0000")))
        val pack = DossierArchiveReader.read(
            MemoryByteSource(file.readBytes()), Catalog.builtIn, GoldenContents.PASSWORD, File(staging, "read"),
        )
        val byAsset = pack.secrets.associateBy { it.asset }
        assertEquals("0000", byAsset.getValue(card.toString()).value)
        assertNull(byAsset.getValue(card.toString()).sealed)
        assertEquals(pin, byAsset.getValue(card.toString()).field)
        val alarm = byAsset.getValue(home.toString())
        assertNull(alarm.value)
        assertEquals(sealedAlarm, alarm.sealed)
        assertEquals("", alarm.fact?.value, "A row goes without its code beside it")
        assertEquals(2, pack.manifest.counts.secrets)
    }

    @Test
    fun aBackupWithoutAPasswordNeverCarriesACode() {
        val binder = householdWithCodes()
        val sealedPin = binder.binder.section(card).pin()!!
        for (codes in listOf(CodeCarrying.LeftOut, CodeCarrying.Opened(mapOf(sealedPin to "0000")))) {
            val file = export(binder, null, codes)
            assertFalse(DossierV3.Path.SECRETS in entriesOf(file), "No codes' file without a password")
            val summary = DossierArchiveReader.summary(MemoryByteSource(file.readBytes()), Catalog.builtIn)
            assertNull(summary.counts.secrets)
        }
        // With a password but asked to leave them out, none either.
        val left = export(binder, GoldenContents.PASSWORD, CodeCarrying.LeftOut)
        val pack = DossierArchiveReader.read(
            MemoryByteSource(left.readBytes()), Catalog.builtIn, GoldenContents.PASSWORD, File(staging, "left"),
        )
        assertTrue(pack.secrets.isEmpty())
    }

    @Test
    fun aCopyKeptOnThePhoneCarriesTheCodesAsKeptAndBringsThemBack() {
        val binder = householdWithCodes()
        val sealedPin = binder.binder.section(card).pin()
        val sealedAlarm = binder.binder.section(home).alarm()?.value
        val kept = export(binder, null, CodeCarrying.AsKept)
        assertTrue(DossierV3.Path.SECRETS in entriesOf(kept))
        val pack = DossierArchiveReader.read(
            MemoryByteSource(kept.readBytes()), Catalog.builtIn, null, File(staging, "kept"),
        )
        assertEquals(2, pack.secrets.size)
        assertTrue(pack.secrets.all { it.value == null && it.sealed != null }, "Each code as it is kept, none itself")

        val back = testBinder()
        val result = service(back).importArchive(
            MemoryByteSource(kept.readBytes()), null, ArchiveImportMode.REPLACE, staging,
        )
        assertEquals(sealedPin, back.binder.section(card).pin(), "The same text comes back")
        assertEquals(sealedAlarm, back.binder.section(home).alarm()?.value)
        assertEquals(0, result.codesNotBack)
    }

    @Test
    fun aCodeItselfIsReadOnlyFromABackupWithAPassword() {
        // A plain archive whose codes' file holds a code itself: none of this app's makes one.
        val binder = householdWithCodes()
        val sealedPin = binder.binder.section(card).pin()!!
        val plain = MemoryByteSink().also {
            DossierArchiveWriter("1.0", Instant.parse("2026-12-24T10:00:00Z"), bucharest)
                .write(binder.binder, it, CodeCarrying.Opened(mapOf(sealedPin to "0000")))
        }.data
        val pack = DossierArchiveReader.read(MemoryByteSource(plain), Catalog.builtIn, null, File(staging, "plain"))
        assertEquals(listOf(home.toString()), pack.secrets.map { it.asset }, "Only the one kept sealed")
        assertEquals(1, pack.secretsNotRead)
    }

    @Test
    fun theSummaryNamesTheBackupsSections() {
        val summary = DossierArchiveReader.summary(
            MemoryByteSource(File(ios, "household-password.dosar").readBytes()),
            Catalog.builtIn,
            GoldenContents.PASSWORD,
        )
        val ids = checkNotNull(summary.sectionIds) { "The summary reads the backup's sections" }
        assertTrue(card in ids && home in ids)
        assertEquals(2, summary.counts.secrets)
    }

    /** The household with the card's PIN as [phonePin] and its change time moved to [changedAt]. */
    private fun phoneWith(phonePin: String, changedAt: Instant? = null): TestBinder {
        val start = householdWithCodes().binder
        return testBinder(start.copy(assets = start.assets.map { asset ->
            if (asset.id != card) return@map asset
            asset.copy(
                values = asset.values.replacingValue(asset.values.value.with(pin, FieldValue.Text(phonePin))),
                updatedAt = changedAt ?: asset.updatedAt,
            )
        }))
    }

    @Test
    fun addingABackupOfTheSameVersionMendsOnlyACodeNoKeyOpens() {
        val dead = "sealed:v2:gone-AAAA"
        val binder = phoneWith(dead)
        val result = bring("household-password.dosar", binder, mode = ArchiveImportMode.MERGE)
        assertEquals("0000", plain(binder.binder.section(card).pin()), "The backup's code takes a dead one's place")
        assertEquals(0, result.codesNotBack)
    }

    @Test
    fun aCodeWaitingOnTheRecoveryCodeStaysThePhonesAndStillOpens() {
        val waiting = "sealed:v2:waiting-AAAA"
        val codes = TestCodes(alsoOpens = setOf(waiting))
        val start = householdWithCodes(codes).binder
        val binder = testBinder(start.copy(assets = start.assets.map { asset ->
            if (asset.id != card) return@map asset
            asset.copy(values = asset.values.replacingValue(asset.values.value.with(pin, FieldValue.Text(waiting))))
        }))
        val result = bring("household-password.dosar", binder, codes, ArchiveImportMode.MERGE)
        val after = binder.binder.section(card).pin()
        assertEquals(waiting, after, "The same change time: the phone's copy stays, and so does its code")
        assertTrue(codes.opens(after!!), "It still opens with the recovery code")
        assertEquals(0, result.codesNotBack)
    }

    @Test
    fun aDeadCodeOfANewerCopyStaysAndTheBackupsIsCounted() {
        val dead = "sealed:v2:gone-AAAA"
        val binder = phoneWith(dead, changedAt = Instant.parse("2027-01-01T00:00:00Z"))
        val result = bring("household-password.dosar", binder, mode = ArchiveImportMode.MERGE)
        assertEquals(dead, binder.binder.section(card).pin(), "A newer copy on the phone stays as it is")
        assertEquals(1, result.codesNotBack)
    }

    @Test
    fun anOlderCodeThePhonesKeysStillOpenStaysThePhones() {
        val older = "sealed:v1:OLDER"
        val binder = phoneWith(older)
        bring("household-password.dosar", binder, TestCodes(alsoOpens = setOf(older)), ArchiveImportMode.MERGE)
        assertEquals(older, binder.binder.section(card).pin())
    }

    @Test
    fun aBackupNeverClearsACodeItDoesntCarry() {
        val binder = householdWithCodes()
        val sealedPin = binder.binder.section(card).pin()
        val sealedAlarm = binder.binder.section(home).alarm()?.value
        // The backup's copy is written over the phone's and carries no code: the phone's stay, as they were.
        bring("household.dosar", binder, mode = ArchiveImportMode.REPLACE)
        assertEquals(sealedPin, binder.binder.section(card).pin())
        assertEquals(sealedAlarm, binder.binder.section(home).alarm()?.value)
    }

    @Test
    fun aCodeForASectionOrFieldTheBackupDoesntHaveIsCounted() {
        val pack = DossierArchiveReader.read(
            MemoryByteSource(File(ios, "household-password.dosar").readBytes()), Catalog.builtIn,
            GoldenContents.PASSWORD, File(staging, "pack"),
        )
        val stray = listOf(
            SecretRecord(asset = UUID.randomUUID().toString(), field = pin, value = "0000"),
            SecretRecord(asset = home.toString(), field = "home.notASecret", value = "0000"),
            SecretRecord(asset = home.toString(), field = pin, value = "   "),
        )
        val binder = testBinder()
        val result = service(binder).importPackage(pack.copy(secrets = pack.secrets + stray), ArchiveImportMode.REPLACE)
        assertEquals(2, result.codesNotBack, "An empty code is no code to miss")
        assertNull(binder.binder.section(home).values.value["home.notASecret"])
    }

    @Test
    fun aCodeIsMaskedBeforeItIsSealed() {
        val pack = DossierArchiveReader.read(
            MemoryByteSource(File(ios, "household-password.dosar").readBytes()), Catalog.builtIn,
            GoldenContents.PASSWORD, File(staging, "mask"),
        )
        val withCard = pack.secrets.map {
            if (it.asset == home.toString()) it.copy(value = " 4111 1111 1111 1111 ") else it
        }
        val binder = testBinder()
        service(binder).importPackage(pack.copy(secrets = withCard), ArchiveImportMode.REPLACE)
        val sealed = binder.binder.section(home).alarm()!!.value
        assertFalse(plain(sealed)!!.contains("4111 1111 1111 1111"))
    }

    @Test
    fun aLaidRowKeepsItsPlace() {
        val binder = householdWithCodes()
        val before = binder.binder.section(home).customFacts.items.map { it.id }
        bring("household-password.dosar", binder, mode = ArchiveImportMode.REPLACE)
        assertEquals(before, binder.binder.section(home).customFacts.items.map { it.id })
    }

    private companion object {
        const val HERE = "sealed:v2:here-"
    }
}
