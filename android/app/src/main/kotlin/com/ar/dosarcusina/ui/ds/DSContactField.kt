@file:Suppress("MatchingDeclarationName") // DSContactValue, ContactCursorReader, and DSContactField live together.

package com.ar.dosarcusina.ui.ds

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.ar.dosarcusina.core.wording.Word

/**
 * A person picked from the phone's Contacts app (`DSContactField`). The picker runs out of
 * process, so the app needs no `READ_CONTACTS` permission and only sees the chosen person.
 */
data class DSContactValue(
    val name: String,
    val phone: String? = null,
    val email: String? = null,
    val contactIdentifier: String? = null,
)

/** Pure cursor-row projection so contact reading stays unit-testable on the JVM. */
object ContactCursorReader {
    fun read(displayName: String?, number: String?, lookupKey: String?): DSContactValue? {
        val cleanName = displayName?.trim().orEmpty()
        val cleanPhone = number?.trim()?.takeIf { it.isNotEmpty() }
        val cleanLookup = lookupKey?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedName = cleanName.ifEmpty { cleanPhone.orEmpty() }
        if (resolvedName.isEmpty()) return null
        return DSContactValue(
            name = resolvedName,
            phone = cleanPhone,
            email = null,
            contactIdentifier = cleanLookup,
        )
    }

    fun fromUri(context: Context, uri: Uri): DSContactValue? = runCatching {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
        )
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val phoneIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val lookupIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
            read(
                displayName = if (nameIdx >= 0) cursor.getString(nameIdx) else null,
                number = if (phoneIdx >= 0) cursor.getString(phoneIdx) else null,
                lookupKey = if (lookupIdx >= 0) cursor.getString(lookupIdx) else null,
            )
        }
    }.getOrNull()
}

/**
 * Picks a contact from the system Contacts picker without requesting `READ_CONTACTS`.
 */
@Composable
fun DSContactField(
    title: String,
    contact: DSContactValue?,
    onContactChange: (DSContactValue?) -> Unit,
    modifier: Modifier = Modifier,
    footnote: String? = null,
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        ContactCursorReader.fromUri(context, uri)?.let(onContactChange)
    }

    fun launchPicker() {
        val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
        runCatching { picker.launch(intent) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
    ) {
        DSText(title, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
        if (contact != null) {
            PickedContactRow(
                contact = contact,
                menuOpen = menuOpen,
                onOpenMenu = { menuOpen = true },
                onDismissMenu = { menuOpen = false },
                onPickAnother = {
                    menuOpen = false
                    launchPicker()
                },
                onRemove = {
                    menuOpen = false
                    onContactChange(null)
                },
            )
        } else {
            DSSecondaryButton(
                title = Word.app("Alege din Contacte").written(),
                onClick = ::launchPicker,
                symbol = DSSymbol.PERSON_CIRCLE,
            )
        }
        if (footnote != null) {
            DSText(footnote, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
        }
    }
}

@Composable
private fun PickedContactRow(
    contact: DSContactValue,
    menuOpen: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onPickAnother: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2)) {
            DSText(contact.name, DSTextStyle.BODY)
            val detail = contact.phone ?: contact.email
            if (!detail.isNullOrBlank()) {
                DSText(detail, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel, numeric = true)
            }
        }
        Box {
            val optionsLabel = Word.app("Opțiuni contact").written()
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = DSControl.minimumHitTarget, minHeight = DSControl.minimumHitTarget)
                    .clickable(onClick = onOpenMenu)
                    .semantics { contentDescription = optionsLabel },
                contentAlignment = Alignment.Center,
            ) {
                DSIcon(DSSymbol.MORE, tint = DS.colors.accent)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(
                    text = { DSText(Word.app("Alege alt contact").written(), DSTextStyle.BODY) },
                    onClick = onPickAnother,
                )
                DropdownMenuItem(
                    text = {
                        DSText(
                            Word.app("Elimină contactul").written(),
                            DSTextStyle.BODY,
                            color = DS.colors.statusText.overdue,
                        )
                    },
                    onClick = onRemove,
                )
            }
        }
    }
}
