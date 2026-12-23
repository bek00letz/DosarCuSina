package com.ar.dosarcusina.app.phone

import java.io.File

/**
 * The temporary copies of a person's pages the app writes to the phone's cache while it works on them
 * (a file picked for a form, a photo or a PDF being read, a capture being saved, a PDF page being
 * drawn), named here once, so what an earlier run left of them is found and removed at launch
 * ([removeLeftovers]), before any form can hold one. Such a copy can be a photo of an identity card;
 * nothing the app keeps names one, so none is needed once the process that wrote it has ended.
 */
object PageCopies {
    /** What a copy is for, by the start of its name. */
    enum class Kind(internal val prefix: String) {
        /** A file picked for a form ([com.ar.dosarcusina.ui.add.PickedFileStorage]). */
        PICKED("picked-"),

        /** A photo read into a page. */
        CAPTURED_PHOTO("capture-"),

        /** A PDF whose pages are drawn to be read. */
        CAPTURED_PDF("capture-pdf-"),

        /** A capture's page on its way into the binder. */
        CAPTURE_SAVE("capture-save-"),

        /** A kept PDF whose page is drawn on a screen. */
        PDF_VIEW("pdf-view-"),

        /** A PDF read for its text and pictures. */
        PDF_READ("dosar_pdf_"),
    }

    /** A new, empty copy of [kind] in [folder], the app's cache, ending in [suffix]. */
    fun create(folder: File, kind: Kind, suffix: String): File = File.createTempFile(kind.prefix, suffix, folder)

    /** Removes from [folder] every copy an earlier run of the app left there, and nothing else. */
    fun removeLeftovers(folder: File) {
        folder.listFiles().orEmpty()
            .filter { file -> file.isFile && isCopy(file.name) }
            .forEach { it.delete() }
    }

    /** Whether [name] is one of these copies' names. */
    fun isCopy(name: String): Boolean = Kind.entries.any { name.startsWith(it.prefix) }
}
