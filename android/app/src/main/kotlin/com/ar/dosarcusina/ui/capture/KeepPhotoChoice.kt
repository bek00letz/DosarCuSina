package com.ar.dosarcusina.ui.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle

/**
 * The one place a document whose photo is kept only on request asks whether to keep it:
 * a bank card or any page that shows a whole card number. Off until the person turns it on.
 */
@Composable
fun KeepPhotoChoice(
    keepsPhoto: Boolean,
    onKeepsPhotoChange: (Boolean) -> Unit,
    kind: CaptureDocumentKind,
    modifier: Modifier = Modifier,
) {
    val subject = PhotoOnRequest.of(kind)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(subject.header)
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSCheckRow(
                    title = subject.keep,
                    isOn = keepsPhoto,
                    onToggle = onKeepsPhotoChange,
                )
                DSText(
                    text = subject.note(keepsPhoto),
                    style = DSTextStyle.FOOTNOTE,
                    color = DS.colors.secondaryLabel,
                )
            }
        }
    }
}
