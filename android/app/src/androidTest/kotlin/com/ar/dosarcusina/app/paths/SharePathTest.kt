package com.ar.dosarcusina.app.paths

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.ShareReceiveActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Sharing into the app, as another app shares: a PDF and a photo from the phone's Downloads, sent to
 * the share screen, land in De verificat with their files, and De verificat reads each one.
 */
@RunWith(AndroidJUnit4::class)
class SharePathTest {
    @Test
    fun aSharedPdfLandsInDeVerificat() {
        val item = share("factura-exemplu.pdf", "application/pdf", PlaceholderPdf.invoice())
        assertEquals(InboxItem.Payload.PDF, item.payload)
    }

    @Test
    fun aSharedPhotoLandsInDeVerificat() {
        val item = share("factura-exemplu.png", "image/png", OnThePhone.fixture("invoice.png"))
        assertEquals(InboxItem.Payload.IMAGES, item.payload)
    }

    private fun share(name: String, mimeType: String, bytes: ByteArray): InboxItem {
        OnThePhone.binder()
        val graph = OnThePhone.graph
        val before = graph.inbox.waitingItems().orEmpty().map { it.id }.toSet()
        val uri = OnThePhone.download("${UUID.randomUUID()}-$name", mimeType, bytes)
        try {
            val intent = Intent(OnThePhone.app, ShareReceiveActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ActivityScenario.launch<ShareReceiveActivity>(intent).use {
                OnThePhone.waitFor("the shared $mimeType in De verificat") {
                    graph.inbox.waitingItems().orEmpty().any { it.id !in before }
                }
            }
            val item = graph.inbox.waitingItems().orEmpty().first { it.id !in before }
            try {
                val files = graph.inbox.files(item)
                assertTrue(item.toString(), files.isNotEmpty() && files.all { it.isFile && it.length() > 0 })
                graph.intake.refresh()
                OnThePhone.waitFor("De verificat to read the shared $mimeType", state = graph.intake::describe) {
                    graph.intake.state.value.previews.containsKey(item.id)
                }
            } finally {
                graph.inbox.remove(item.id)
                graph.intake.refresh()
            }
            return item
        } finally {
            deleteDownload(uri)
        }
    }

    private fun deleteDownload(uri: Uri) {
        OnThePhone.app.contentResolver.delete(uri, null, null)
    }
}
