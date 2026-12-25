package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureSuggestion
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.LockLowering
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Whether a review heads for a protected place, as the iOS app's `CaptureSendingTests` pin it: the
 * section it goes to and what it is under, the category the paper is filed in there, a new section's
 * and a new person's category, the section that already keeps the same paper, and, while no place is
 * chosen, the categories the reading suggests. Each by the one lock rule.
 */
class CapturePlaceTest {
    private val binder = TestBinderStore().also { it.launch.installBuiltIns(it.now) }

    private fun template(key: String) = binder.snapshot().all(Tables.templates).byKey().getValue(key)

    private fun lock(key: String) {
        val locked = binder.locks.setLock(template(key), locked = true, lowering = null, now = binder.now)
        binder.unit.perform { step -> step.update(locked) }
    }

    /** Opens a category that starts locked (a person's documents), as the person does after the phone's unlock. */
    private fun open(key: String) {
        val confirmation = object : LockLowering.Confirmation() {
            override suspend fun confirmed(reason: String): Boolean = true
        }
        val lowering = runBlocking { confirmation.confirmLowering("Confirmă că ești tu.") }
        val opened = binder.locks.setLock(template(key), locked = false, lowering = lowering, now = binder.now)
        binder.unit.perform { step -> step.update(opened) }
    }

    private fun locks(): BinderLocks = binder.snapshot().let { snap ->
        binder.locks.binder(snap.all(Tables.templates), snap.all(Tables.assets).map { it.templateKey })
    }

    private fun section(name: String, key: String, parent: Asset? = null): Asset =
        AssetActions(binder.unit).create(name = name, template = template(key), values = FieldValues(), parent = parent)

    private fun review(kind: CaptureDocumentKind, destination: CaptureReview.Destination): CaptureReview =
        CaptureReview.build(testCaptureResult(kind, fields = emptyList()), binder.snapshot()).also {
            it.destination = destination
        }

    private fun isProtected(review: CaptureReview) = CapturePlace.isProtected(review, binder.snapshot(), locks())

    @Test
    fun `nothing locked is an open place wherever the paper goes`() {
        val car = section("VW Golf 2018", BuiltInTemplates.Key.VEHICLE)
        assertFalse(isProtected(review(CaptureDocumentKind.RCA_POLICY, CaptureReview.Destination.Section(car))))
        assertFalse(isProtected(review(CaptureDocumentKind.RCA_POLICY, CaptureReview.Destination.AttachOnly)))
    }

    @Test
    fun `with no place chosen the categories the reading suggests decide`() {
        val result = testCaptureResult(CaptureDocumentKind.RCA_POLICY, fields = emptyList())
        assertTrue(BuiltInTemplates.Key.VEHICLE in CaptureSuggestion.templateKeys(result.suggestions))
        lock(BuiltInTemplates.Key.VEHICLE)
        assertTrue(isProtected(review(CaptureDocumentKind.RCA_POLICY, CaptureReview.Destination.AttachOnly)))
    }

    @Test
    fun `with no place chosen and no suggestion the kind's own category decides`() {
        val noSuggestion = testCaptureResult(CaptureDocumentKind.RCA_POLICY, fields = emptyList())
            .copy(suggestions = emptyList())
        val review = CaptureReview.build(noSuggestion, binder.snapshot()).also {
            it.destination = CaptureReview.Destination.AttachOnly
        }
        assertFalse(isProtected(review))
        lock(requireNotNull(CaptureDocumentKind.RCA_POLICY.profile.templateKey))
        assertTrue(isProtected(review))
    }

    @Test
    fun `a section under a locked one is protected`() {
        val home = section("Acasă", BuiltInTemplates.Key.HOME)
        val plant = section("Ficus", BuiltInTemplates.Key.PLANTS, parent = home)
        lock(BuiltInTemplates.Key.HOME)
        assertTrue(isProtected(review(CaptureDocumentKind.FISCAL_RECEIPT, CaptureReview.Destination.Section(plant))))
    }

    @Test
    fun `a personal document is protected by the category it is filed in under an open person`() {
        // A person's documents start locked: opened here, so the lock below is the one that decides.
        open(BuiltInTemplates.Key.DOCUMENTS)
        val person = section("Ana", BuiltInTemplates.Key.MEMBER)
        val underPerson = review(
            CaptureDocumentKind.IDENTITY_CARD,
            CaptureReview.Destination.NewSection(BuiltInTemplates.Key.DOCUMENTS, "Carte de identitate"),
        ).also { it.selectedHolder = person }
        assertFalse(isProtected(underPerson))
        lock(BuiltInTemplates.Key.DOCUMENTS)
        assertTrue(isProtected(underPerson))
    }

    @Test
    fun `a personal document for a new person is protected by the person's category`() {
        open(BuiltInTemplates.Key.DOCUMENTS)
        val forNewPerson = review(
            CaptureDocumentKind.IDENTITY_CARD,
            CaptureReview.Destination.NewSection(BuiltInTemplates.Key.DOCUMENTS, "Carte de identitate"),
        ).also { it.newHolderName = "Ana" }
        assertFalse(isProtected(forNewPerson))
        lock(BuiltInTemplates.Key.MEMBER)
        assertTrue(isProtected(forNewPerson))
    }

    @Test
    fun `a bill under an open home is protected by the subscriptions' category`() {
        val home = section("Acasă", BuiltInTemplates.Key.HOME)
        val bill = review(
            CaptureDocumentKind.UTILITY_INVOICE,
            CaptureReview.Destination.UnderHome(home, BuiltInTemplates.Key.SUBSCRIPTION, "ENGIE Romania S.A."),
        )
        assertFalse(isProtected(bill))
        lock(BuiltInTemplates.Key.SUBSCRIPTION)
        assertTrue(isProtected(bill))
    }

    @Test
    fun `a new section of a locked category is protected`() {
        lock(BuiltInTemplates.Key.VEHICLE)
        assertTrue(
            isProtected(
                review(
                    CaptureDocumentKind.RCA_POLICY,
                    CaptureReview.Destination.NewSection(BuiltInTemplates.Key.VEHICLE, "VW Golf 2018"),
                ),
            ),
        )
    }

    @Test
    fun `the same paper kept in a locked section is protected wherever the review goes`() {
        val car = section("VW Golf 2018", BuiltInTemplates.Key.VEHICLE)
        val home = section("Acasă", BuiltInTemplates.Key.HOME)
        val kept = binder.unit.perform { step ->
            step.insert(
                Attachment(fileName = "polita.pdf", contentType = "com.adobe.pdf", asset = car.pk, assetID = car.id),
            )
        }
        lock(BuiltInTemplates.Key.VEHICLE)
        val result = testCaptureResult(
            CaptureDocumentKind.RCA_POLICY,
            fields = emptyList(),
            document = StoreDocumentRef.Kept(kept.id).toCore("polita.pdf", "pdf", 1),
        )
        val review = CaptureReview.build(result, binder.snapshot()).also {
            it.destination = CaptureReview.Destination.Section(home)
        }
        assertTrue(isProtected(review))
    }

    @Test
    fun `the categories a paper is headed for are the ones that will cover it, and none are known for a lost place`() {
        fun categories(review: CaptureReview) = CapturePlace.categories(review, binder.snapshot())
        val home = section("Acasă", BuiltInTemplates.Key.HOME)
        val plant = section("Ficus", BuiltInTemplates.Key.PLANTS, parent = home)
        val receipt = CaptureDocumentKind.FISCAL_RECEIPT
        assertEquals(
            setOf(BuiltInTemplates.Key.PLANTS, BuiltInTemplates.Key.HOME),
            categories(review(receipt, CaptureReview.Destination.Section(plant))),
        )
        val bill = CaptureReview.Destination.UnderHome(home, BuiltInTemplates.Key.SUBSCRIPTION, "ENGIE Romania S.A.")
        assertEquals(
            setOf(BuiltInTemplates.Key.HOME, BuiltInTemplates.Key.SUBSCRIPTION),
            categories(review(CaptureDocumentKind.UTILITY_INVOICE, bill)),
        )
        val lost = CaptureReview.Destination.Section(Asset(pk = 999, name = "Dacia", templateKey = "vehicle"))
        assertNull(categories(review(receipt, lost)))
    }

    @Test
    fun `a kept paper that can't be found and a section that can't be found count as locked`() {
        val lost = testCaptureResult(
            CaptureDocumentKind.RCA_POLICY,
            fields = emptyList(),
            document = StoreDocumentRef.Kept(UUID.randomUUID()).toCore("polita.pdf", "pdf", 1),
        )
        val car = section("VW Golf 2018", BuiltInTemplates.Key.VEHICLE)
        assertTrue(
            isProtected(
                CaptureReview.build(lost, binder.snapshot()).also {
                    it.destination = CaptureReview.Destination.Section(car)
                },
            ),
        )
        val gone = Asset(name = "VW Golf 2018", templateKey = BuiltInTemplates.Key.VEHICLE, pk = Long.MAX_VALUE)
        assertTrue(isProtected(review(CaptureDocumentKind.RCA_POLICY, CaptureReview.Destination.Section(gone))))
    }
}
