@file:Suppress("MatchingDeclarationName") // DSMoneyField, DSNumberField, and DSStepsStepper live together.

package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.RecurrenceInterval
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.wording.MoneyWording
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import java.math.BigDecimal

/** Validation helper over [RomanianNumber.read] for number & money fields. */
object DSNumberText {
    fun validation(
        text: String,
        kind: NumberKind,
        unit: MeasurementUnit? = null,
        isRequired: Boolean = false,
    ): Pair<DSValidation, BigDecimal?> = when (val outcome = RomanianNumber.read(text, kind, unit = unit)) {
        is RomanianNumber.Outcome.Read -> DSValidation.Valid to outcome.reading.value
        is RomanianNumber.Outcome.Refused -> when (outcome.problem) {
            RomanianNumber.Problem.EMPTY ->
                (if (isRequired) DSValidation.requiredMissing else DSValidation.Valid) to null
            else -> DSValidation.Invalid(AppFieldFormatter.numberProblemMessage(outcome.problem, kind)) to null
        }
    }
}

/**
 * An amount with its currency, as the iOS app's `DSMoneyField`: typed with the decimal keyboard,
 * currency picked from a short list beside it („lei”, never „RON”).
 */
@Composable
fun DSMoneyField(
    title: String,
    amount: BigDecimal?,
    onAmountChange: (BigDecimal?) -> Unit,
    currencyCode: String,
    onCurrencyChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    currencies: List<String> = Money.COMMON_CURRENCIES,
    isRequired: Boolean = false,
    footnote: String? = null,
    validator: ((BigDecimal) -> DSValidation)? = null,
) {
    var text by remember(amount == null) {
        mutableStateOf(amount?.let { RomanianNumber.format(it) }.orEmpty())
    }
    var menuOpen by remember { mutableStateOf(false) }
    val (parsedValidation, parsed) = DSNumberText.validation(text, NumberKind.MONEY, isRequired = isRequired)
    val validation = if (parsed != null) validator?.invoke(parsed) ?: DSValidation.Valid else parsedValidation
    val currencyLabel = Word.app("Monedă").written()

    DSOutlinedField(
        FieldLook(title, validation, footnote, placeholder = "0"),
        value = text,
        onValueChange = { next ->
            text = next
            onAmountChange(RomanianNumber.value(next, NumberKind.MONEY))
        },
        modifier = modifier,
        singleLine = true,
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        trailing = {
            Box {
                Row(
                    modifier = Modifier
                        .sizeIn(minWidth = DSControl.minimumHitTarget, minHeight = DSControl.minimumHitTarget)
                        .clickable(role = Role.DropdownList) { menuOpen = true }
                        .padding(horizontal = DSSpace.xs)
                        .semantics { contentDescription = currencyLabel },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DSSpace.xxs),
                ) {
                    DSText(
                        MoneyWording.currencyName(currencyCode),
                        DSTextStyle.SUBHEADLINE,
                        color = DS.colors.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                    DSIcon(DSSymbol.CHEVRON, DS.colors.tertiaryLabel, size = DSIconSize.small)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    currencies.forEach { code ->
                        DropdownMenuItem(
                            text = { DSText(MoneyWording.currencyName(code), DSTextStyle.BODY) },
                            onClick = {
                                menuOpen = false
                                onCurrencyChange(code)
                            },
                            trailingIcon = if (code == currencyCode) {
                                { DSIcon(DSSymbol.DONE, DS.colors.accent) }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        },
    )
}

/**
 * A numeric reading with an optional unit (`km`, `h`, `cafele`), as the iOS app's `DSMetricField`.
 */
@Composable
fun DSNumberField(
    title: String,
    value: Double?,
    onValueChange: (Double?) -> Unit,
    unit: MeasurementUnit?,
    modifier: Modifier = Modifier,
    fractionDigits: IntRange = 0..1,
    groupsDigits: Boolean = true,
    isRequired: Boolean = false,
    footnote: String? = null,
    placeholder: Double? = null,
    validator: ((Double) -> DSValidation)? = null,
) {
    val kind = NumberKind.forField(unit, allowsDecimals = fractionDigits.last > 0)
    var text by remember(value == null) {
        mutableStateOf(
            value?.let {
                RomanianNumber.format(BigDecimal.valueOf(it), 0, fractionDigits.last, groupsDigits)
            }.orEmpty(),
        )
    }
    val (parsedValidation, parsed) = DSNumberText.validation(text, kind, unit, isRequired)
    val validation = if (parsed != null) {
        validator?.invoke(parsed.toDouble()) ?: DSValidation.Valid
    } else {
        parsedValidation
    }
    val hint = placeholder?.let {
        RomanianNumber.format(BigDecimal.valueOf(it), 0, fractionDigits.last, groupsDigits)
    } ?: "0"

    DSOutlinedField(
        FieldLook(title, validation, footnote, placeholder = hint),
        value = text,
        onValueChange = { next ->
            text = next
            onValueChange(RomanianNumber.value(next, kind, unit = unit)?.toDouble())
        },
        modifier = modifier,
        singleLine = true,
        keyboard = KeyboardOptions(
            keyboardType = if (fractionDigits.last > 0) KeyboardType.Decimal else KeyboardType.Number,
        ),
        trailing = unit?.let { u ->
            {
                DSText(
                    UnitWording.label(u),
                    DSTextStyle.SUBHEADLINE,
                    Modifier.padding(end = DSSpace.s),
                    color = DS.colors.secondaryLabel,
                )
            }
        },
    )
}

/**
 * A count set with `+` and `−` in its unit's own steps ([RepeatChoice.stepped]), as the iOS app's
 * `DSStepsStepper`.
 */
@Composable
fun DSStepsStepper(
    value: Int,
    onValueChange: (Int) -> Unit,
    range: IntRange,
    unit: RecurrenceInterval.Unit,
    label: String,
    valueText: String,
    modifier: Modifier = Modifier,
) {
    DSValueStepper(
        valueText = valueText,
        label = label,
        canStepDown = value > range.first,
        canStepUp = value < range.last,
        onStepDown = { onValueChange(RepeatChoice.stepped(value, up = false, unit = unit, range = range)) },
        onStepUp = { onValueChange(RepeatChoice.stepped(value, up = true, unit = unit, range = range)) },
        modifier = modifier,
    )
}

/**
 * The row behind every `+` and `−` control: [valueText] with its two buttons, read as one by
 * TalkBack („[label], [valueText]”). [DSStepsStepper] steps a count in its unit's steps; the
 * month-and-year picker steps a year ([DSMonthYear]).
 */
@Composable
internal fun DSValueStepper(
    valueText: String,
    label: String,
    canStepDown: Boolean,
    canStepUp: Boolean,
    onStepDown: () -> Unit,
    onStepUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DS.colors
    val buttonColors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = colors.fill,
        contentColor = colors.accent,
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .semantics(mergeDescendants = true) { contentDescription = "$label, $valueText" },
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DSText(valueText, DSTextStyle.HEADLINE, Modifier.weight(1f), numeric = true)
        FilledTonalIconButton(onClick = onStepDown, enabled = canStepDown, colors = buttonColors) {
            DSText("−", DSTextStyle.HEADLINE)
        }
        FilledTonalIconButton(onClick = onStepUp, enabled = canStepUp, colors = buttonColors) {
            DSIcon(DSSymbol.ADD, colors.accent)
        }
    }
}
