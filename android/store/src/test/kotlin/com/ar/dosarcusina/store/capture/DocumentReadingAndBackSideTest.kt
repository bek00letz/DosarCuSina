package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.documents.AddedPages
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.sections.DocumentEdit
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DocumentReadingAndBackSideTest {
    @Test
    fun `DocumentReading extracts back-side MRZ fields onto existing document values`() {
        val mrzBackText = """
            I<ROUEXEMPLU<<TITULAR<<<<<<<<<<<<<<<
            RX123456<9ROU8001014M3108033<<<<<<<8
        """.trimIndent()
        val outcome = DocumentReading.read(
            source = testReadingSource(text = mrzBackText),
            kind = CaptureDocumentKind.IDENTITY_CARD,
            previousValues = FieldValues(
                mapOf(DocumentTypeCatalog.builtIn.typeField to FieldValue.Text("documentType.idCard")),
            ),
        )

        assertTrue(outcome.changes.isNotEmpty())
        assertEquals(
            "RX123456",
            (outcome.keptValues[DocumentFields.NUMBER] as? FieldValue.Text)?.value,
        )
        assertEquals(
            "country.RO",
            (outcome.keptValues[DocumentFields.NATIONALITY] as? FieldValue.Text)?.value,
        )
        assertEquals(
            "2031-08-03",
            (outcome.keptValues[DocumentFields.EXPIRY] as? FieldValue.Day)?.value?.isoString,
        )
    }

    @Test
    fun `DocumentReading throws NothingToRead when back side has no readable content`() {
        assertThrows(DocumentReading.Failure.NothingToRead::class.java) {
            DocumentReading.read(
                source = testReadingSource(text = "   "),
                kind = CaptureDocumentKind.IDENTITY_CARD,
                previousValues = FieldValues(),
            )
        }
    }

    @Test
    fun `AssetActions editDocument saves back-side pages and extracted text atomically and is undoable`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val actions = AssetActions(binder.unit)
        val attachmentActions = AttachmentActions(binder.unit)

        val idDoc = actions.create(
            name = "Carte de identitate",
            template = templates.getValue(BuiltInTemplates.Key.DOCUMENTS),
            values = FieldValues(
                mapOf(
                    DocumentTypeCatalog.builtIn.typeField to FieldValue.Text("documentType.idCard"),
                    DocumentFields.NUMBER to FieldValue.Text("RX 000001"),
                ),
            ),
        )
        val frontAttachment = attachmentActions.file(
            DocumentDraft(
                title = "Carte de identitate",
                fileName = "ci.jpg",
                kind = DocumentKind.IDENTITY,
                contentType = DocumentDraft.CONTENT_JPEG,
                pages = listOf(byteArrayOf(1, 2, 3)),
            ),
            asset = idDoc,
        )

        val editedValues = FieldValues(
            mapOf(
                DocumentTypeCatalog.builtIn.typeField to FieldValue.Text("documentType.idCard"),
                DocumentFields.NUMBER to FieldValue.Text("RX 123456"),
                DocumentFields.NATIONALITY to FieldValue.Text("country.RO"),
            ),
        )
        val undoable = actions.editDocument(
            document = idDoc,
            edit = DocumentEdit(
                name = "Carte de identitate",
                values = editedValues,
                notes = null,
                addedPages = AddedPages(pages = listOf(byteArrayOf(4, 5, 6))),
                readText = "Spate CI IDROU...",
            ),
            picture = frontAttachment,
        )

        val snapAfter = binder.snapshot()
        assertEquals(2, snapAfter.pointingAt(Tables.pages, "attachment", frontAttachment.pk).size)
        assertEquals("Spate CI IDROU...", binder.stored(frontAttachment).extractedText)
        assertEquals(
            "RX 123456",
            (binder.stored(idDoc).keptValues.value[DocumentFields.NUMBER] as? FieldValue.Text)?.value,
        )

        // Undoing rolls back both added page, read text, and edited field value
        undoable.receipt.undo()
        assertEquals(1, binder.snapshot().pointingAt(Tables.pages, "attachment", frontAttachment.pk).size)
        assertEquals(null, binder.stored(frontAttachment).extractedText)
        assertEquals(
            "RX 000001",
            (binder.stored(idDoc).keptValues.value[DocumentFields.NUMBER] as? FieldValue.Text)?.value,
        )
    }

    @Test
    fun `AssetActions editDocument refuses back side on document types without one`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val actions = AssetActions(binder.unit)

        val passport = actions.create(
            name = "Pașaport",
            template = templates.getValue(BuiltInTemplates.Key.DOCUMENTS),
            values = FieldValues(
                mapOf(DocumentTypeCatalog.builtIn.typeField to FieldValue.Text("documentType.passport")),
            ),
        )
        assertThrows(AddedPages.Refusal.NoBackSide::class.java) {
            actions.editDocument(
                document = passport,
                edit = DocumentEdit(
                    name = "Pașaport",
                    values = passport.keptValues.value,
                    notes = null,
                    addedPages = AddedPages(pages = listOf(byteArrayOf(1, 2))),
                ),
            )
        }
    }
}
