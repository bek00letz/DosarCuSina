package com.ar.dosarcusina.core.text

import com.ar.dosarcusina.core.search.SearchPrivacy
import com.ar.dosarcusina.core.values.VectorFolder
import com.ar.dosarcusina.core.values.bool
import com.ar.dosarcusina.core.values.label
import com.ar.dosarcusina.core.values.text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/** The sealed form, in shared/test-vectors/sealed/, written by hand and read by both apps' tests. */
object SealedVectors : VectorFolder(
    folderName = "sealed",
    files = setOf("sealed-forms"),
    writtenBy = "nothing: the file is written by hand",
)

/** A sealed value is recognised whatever its version, as on the iPhone. */
class SealedFormsTest {
    @TestFactory
    fun `a sealed value is recognised whatever its version`(): List<DynamicTest> =
        SealedVectors.tests("sealed-forms", { label(it, "text") }) { case ->
            assertEquals(case.bool("sealed"), SealedText.isSealed(case.text("text")))
        }

    @Test
    fun `search keeps no sealed value of another version`() {
        assertFalse(SearchPrivacy.redacting("PIN sealed:v2:AAAA").contains("sealed"))
        assertFalse(SearchPrivacy.shown("PIN sealed:v12:AAAA").contains("sealed"))
    }
}
