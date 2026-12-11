package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSUndo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * The earlier De verificat, kept switched off ([LegacyAttachmentInbox.LISTS_UNFILED_ATTACHMENTS]): it
 * listed the binder's documents that belong to nothing, which isn't what De verificat is. De verificat
 * now lists what other apps shared ([IntakeInbox], over the share's inbox), as on the iPhone. Kept
 * until that is proven, as a way back.
 */
class LegacyAttachmentInbox {
    private val _leaving = MutableStateFlow<Set<UUID>>(emptySet())
    val leaving: StateFlow<Set<UUID>> = _leaving.asStateFlow()

    fun waiting(snap: BinderSnapshot): List<Attachment> {
        val aside = _leaving.value
        return snap.all(Tables.attachments)
            .filter { attachment ->
                attachment.id !in aside &&
                    attachment.asset == null &&
                    attachment.historyEntry == null &&
                    attachment.obligation == null &&
                    attachment.serviceItem == null &&
                    attachment.measurement == null &&
                    attachment.provider == null
            }
            .sortedByDescending { it.createdAt }
    }

    fun setAside(attachmentId: UUID) {
        _leaving.value = _leaving.value + attachmentId
    }

    fun keep(attachmentId: UUID) {
        _leaving.value = _leaving.value - attachmentId
    }

    fun dismissalToast(
        attachment: Attachment,
        onRemovePermanently: (Attachment) -> Unit,
    ): DSToast {
        val title = rowTitle(attachment)
        setAside(attachment.id)
        return DSToast(
            title = Word.app("Am scos „%@” din De verificat.", Word.text(title)).written(),
            tone = DSToastTone.DELETED,
            undo = object : DSUndo {
                override val canUndo: Boolean get() = attachment.id in _leaving.value
                override fun undo() {
                    keep(attachment.id)
                }
            },
            whenGone = {
                if (attachment.id in _leaving.value) {
                    onRemovePermanently(attachment)
                    _leaving.value = _leaving.value - attachment.id
                }
            },
        )
    }

    companion object {
        /** The way back, switched off: De verificat reads the share's inbox ([IntakeInbox]). */
        const val LISTS_UNFILED_ATTACHMENTS: Boolean = false

        fun rowTitle(attachment: Attachment): String {
            val title = attachment.title?.trim().orEmpty()
            if (title.isNotEmpty()) return title
            val file = attachment.fileName.trim()
            if (file.isNotEmpty()) return file
            return when {
                attachment.contentType.contains("pdf", ignoreCase = true) -> Word.app("Un PDF").written()
                attachment.contentType.contains("text", ignoreCase = true) -> Word.app("Un text").written()
                else -> Word.app("O poză").written()
            }
        }

        fun receivedLabel(
            instant: Instant,
            now: Instant = Instant.now(),
            zone: ZoneId = com.ar.dosarcusina.core.values.DosarCalendar.zone(),
        ): String {
            val day = com.ar.dosarcusina.core.values.CalendarDay.of(instant, zone)
            val today = com.ar.dosarcusina.core.values.CalendarDay.of(now, zone)
            val time = DosarFormat.time(instant.atZone(zone).hour * MINUTES_PER_HOUR + instant.atZone(zone).minute)
            return when {
                day == today -> Word.app("Primit azi la %@", Word.text(time)).written()
                day == today.addingDays(-1) -> Word.app("Primit ieri la %@", Word.text(time)).written()
                else -> Word.app("Primit pe %@", Word.text(DosarFormat.day(day))).written()
            }
        }

        private const val MINUTES_PER_HOUR = 60
    }
}
