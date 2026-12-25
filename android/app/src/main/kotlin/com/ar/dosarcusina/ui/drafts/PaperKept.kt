package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.drafts.DraftReader
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.ui.capture.ReadPaper
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What a form's draft says of the paper the form holds: what it was read as and whether the person asked to
 * keep its photo. The file waits beside the draft ([com.ar.dosarcusina.app.drafts.FormDrafts.keepPaper]),
 * unless its photo is kept only on request and nobody asked: then the form says, when the
 * draft is put back, that the photo must be added again.
 */
internal data class PaperKept(val read: ReadPaper?, val keepsPhoto: Boolean) {
    fun toJson(): JsonObject = buildJsonObject {
        put(KIND, read?.kind?.raw)
        put(ON_REQUEST, read?.photoIsOnRequest ?: false)
        put(KEEPS_PHOTO, keepsPhoto)
    }

    companion object {
        private const val KIND = "kind"
        private const val ON_REQUEST = "photoIsOnRequest"
        private const val KEEPS_PHOTO = "keepsPhoto"

        fun of(read: DraftReader): PaperKept = PaperKept(
            read = read.text(KIND)?.let { CaptureDocumentKind.ofRaw(it) }?.let { ReadPaper(it, read.flag(ON_REQUEST)) },
            keepsPhoto = read.flag(KEEPS_PHOTO),
        )
    }
}
