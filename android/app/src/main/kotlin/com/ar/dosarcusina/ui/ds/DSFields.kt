package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.ar.dosarcusina.core.wording.Word

// The fields, one per kind of value, as the iPhone app's DS…Field controls: Android's own outlined
// field, its label above the value, the problem or a footnote under it, a focus ring in the accent,
// at least 56 dp tall and growing with the text. A field's problem shows once the person leaves it,
// or at once after a refused save (DSRevealsValidation), which can take the person to it.

/** A field for words: a name, a note, a plate. [singleLine] false for a note that grows. */
@Composable
fun DSTextField(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    validation: DSValidation = DSValidation.Valid,
    footnote: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    keyboard: KeyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
) {
    DSOutlinedField(
        FieldLook(title, validation, footnote, placeholder),
        value,
        onValueChange,
        modifier,
        singleLine = singleLine,
        keyboard = keyboard,
    )
}

/**
 * A field for a secret such as an API key or a PIN code, as the iPhone app's `DSSecureField`:
 * hidden while typing unless the person shows it, never corrected or suggested.
 */
@Composable
fun DSSecretField(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    validation: DSValidation = DSValidation.Valid,
    footnote: String? = null,
) {
    var isShown by rememberSaveable { mutableStateOf(false) }
    val toggle = Word.app(if (isShown) "Ascunde" else "Arată").written()
    val chrome = rememberFieldChrome(
        FieldLook(title, validation, footnote, placeholder = null),
        value,
        onValueChange,
        modifier,
    )
    OutlinedSecureTextField(
        state = chrome.state,
        modifier = chrome.modifier,
        label = { DSText(title, DSTextStyle.SUBHEADLINE, color = null) },
        supportingText = chrome.supportingText,
        isError = chrome.isError,
        textObfuscationMode = if (isShown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(
                onClick = { isShown = !isShown },
                modifier = Modifier.semantics { contentDescription = toggle },
            ) {
                DSIcon(if (isShown) DSSymbol.HIDE else DSSymbol.SHOW, DS.colors.secondaryLabel)
            }
        },
        shape = DSShapes.control,
        colors = chrome.colors,
    )
}

/** What a field says around its value. */
internal data class FieldLook(
    val title: String,
    val validation: DSValidation,
    val footnote: String?,
    val placeholder: String?,
)

private class FieldChrome(
    val state: TextFieldState,
    val modifier: Modifier,
    val isError: Boolean,
    val placeholder: (@Composable () -> Unit)?,
    val supportingText: (@Composable () -> Unit)?,
    val colors: TextFieldColors,
)

@Composable
private fun rememberFieldChrome(
    look: FieldLook,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
): FieldChrome {
    val colors = DS.colors
    var hadFocus by remember { mutableStateOf(false) }
    var hasLeft by rememberSaveable { mutableStateOf(false) }
    val shown = DSValidationVisibility.shown(look.validation, hasLeft, LocalRevealsValidation.current)
    val focus = remember { FocusRequester() }
    val state = rememberSyncedTextFieldState(value, onValueChange)
    val hint = look.placeholder
    val line = shown.message ?: look.footnote
    val fieldModifier = modifier
        .fillMaxWidth()
        .heightIn(min = DSControl.minimumHitTarget)
        .onFocusChanged { focusState ->
            if (hadFocus && !focusState.isFocused) hasLeft = true
            hadFocus = focusState.isFocused
        }
        .dsValidationTarget((shown as? DSValidation.Invalid)?.message, focus)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.accent,
        unfocusedBorderColor = colors.separator,
        errorBorderColor = colors.status.overdue,
        cursorColor = colors.accent,
        focusedLabelColor = colors.accent,
    )
    return FieldChrome(
        state = state,
        modifier = fieldModifier,
        isError = shown is DSValidation.Invalid,
        placeholder = if (hint != null) {
            { DSText(hint, DSTextStyle.BODY, color = colors.tertiaryLabel) }
        } else {
            null
        },
        supportingText = if (line != null) {
            { FieldMessage(line, shown) }
        } else {
            null
        },
        colors = fieldColors,
    )
}

@Composable
private fun rememberSyncedTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = rememberTextFieldState(value)
    val latestValue by rememberUpdatedState(value)
    val latestOnChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { current ->
            if (current != latestValue) latestOnChange(current)
        }
    }
    return state
}

/** The outlined field every DS text field draws, with its problem's visibility and the reveal's target. */
@Composable
internal fun DSOutlinedField(
    look: FieldLook,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    singleLine: Boolean,
    keyboard: KeyboardOptions,
    readOnly: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val chrome = rememberFieldChrome(look, value, onValueChange, modifier)
    OutlinedTextField(
        state = chrome.state,
        modifier = chrome.modifier,
        readOnly = readOnly,
        label = { DSText(look.title, DSTextStyle.SUBHEADLINE, color = null) },
        placeholder = chrome.placeholder,
        trailingIcon = trailing,
        supportingText = chrome.supportingText,
        isError = chrome.isError,
        keyboardOptions = keyboard,
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(),
        shape = DSShapes.control,
        colors = chrome.colors,
        interactionSource = interactionSource,
    )
}

/** The line under a field: its problem with a symbol, or its footnote. */
@Composable
private fun FieldMessage(line: String, shown: DSValidation) {
    val colors = DS.colors
    val ink = when (shown) {
        is DSValidation.Invalid -> colors.statusText.overdue
        is DSValidation.Warning -> colors.statusText.soon
        DSValidation.Valid -> colors.secondaryLabel
    }
    DSText(line, DSTextStyle.FOOTNOTE, color = ink)
}
