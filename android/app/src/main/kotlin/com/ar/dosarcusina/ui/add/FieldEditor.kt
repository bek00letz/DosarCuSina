@file:Suppress("MatchingDeclarationName") // FieldValuesCheck and FieldEditor live together.

package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.app.wording.FieldValidation
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BlueprintRules
import com.ar.dosarcusina.catalog.FieldRules
import com.ar.dosarcusina.catalog.drivingField
import com.ar.dosarcusina.catalog.dueRemindersFor
import com.ar.dosarcusina.core.urgency.UrgencyRule
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSMoneyField
import com.ar.dosarcusina.ui.ds.DSMultiChoiceField
import com.ar.dosarcusina.ui.ds.DSNumberField
import com.ar.dosarcusina.ui.ds.DSSecretField
import com.ar.dosarcusina.ui.ds.DSSecretKind
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSToggleField
import com.ar.dosarcusina.ui.ds.DSValidation
import java.math.BigDecimal

/** Validation & classification helpers for dynamic template fields (`FieldDefinition`). */
object FieldValuesCheck {
    private const val YEAR_TYPE = "year"
    private const val TEXT_TYPE = "text"
    private const val LONG_TEXT_TYPE = "longText"
    private const val URL_TYPE = "url"
    private const val PHONE_TYPE = "phone"
    private const val EMAIL_TYPE = "email"
    private const val ADDRESS_TYPE = "address"
    private const val PLATE_TYPE = "plate"
    private const val VIN_TYPE = "vin"
    private const val MICROCHIP_TYPE = "microchip"
    private const val IBAN_TYPE = "iban"
    private const val SECRET_TYPE = "secret"
    private const val NUMBER_TYPE = "number"
    private const val METRIC_TYPE = "metric"
    private const val MONEY_TYPE = "money"
    private const val DATE_TYPE = "date"
    private const val EXPIRY_DATE_TYPE = "expiryDate"
    private const val TOGGLE_TYPE = "toggle"

    internal enum class Kind {
        TEXT,
        SECRET,
        NUMBER,
        YEAR,
        MONEY,
        DATE,
        EXPIRY_DATE,
        TOGGLE,
        CHOICE,
        MULTI_CHOICE,
    }

    internal fun kindOf(type: String): Kind = when (type) {
        SECRET_TYPE -> Kind.SECRET
        NUMBER_TYPE, METRIC_TYPE -> Kind.NUMBER
        YEAR_TYPE -> Kind.YEAR
        MONEY_TYPE -> Kind.MONEY
        DATE_TYPE -> Kind.DATE
        EXPIRY_DATE_TYPE -> Kind.EXPIRY_DATE
        TOGGLE_TYPE -> Kind.TOGGLE
        FieldDefinition.CHOICE -> Kind.CHOICE
        FieldDefinition.MULTI_CHOICE -> Kind.MULTI_CHOICE
        else -> Kind.TEXT
    }

    internal fun keyboardFor(type: String): KeyboardOptions = when (type) {
        URL_TYPE -> KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
        PHONE_TYPE -> KeyboardOptions(keyboardType = KeyboardType.Phone)
        EMAIL_TYPE -> KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false)
        PLATE_TYPE, VIN_TYPE, IBAN_TYPE -> KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
        )
        MICROCHIP_TYPE -> KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false)
        ADDRESS_TYPE -> KeyboardOptions(capitalization = KeyboardCapitalization.Words)
        LONG_TEXT_TYPE, TEXT_TYPE -> KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
        else -> KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    }

    internal fun isMultiLine(type: String): Boolean = type == LONG_TEXT_TYPE

    fun validation(result: FieldValidation): DSValidation = when (result) {
        FieldValidation.Empty, FieldValidation.Valid -> DSValidation.Valid
        is FieldValidation.Warning -> DSValidation.Warning(result.message)
        is FieldValidation.Invalid -> DSValidation.Invalid(result.message)
    }

    fun textValidation(raw: String, type: String, isRequired: Boolean): DSValidation {
        if (isRequired && raw.trim().isEmpty()) return DSValidation.requiredMissing
        return validation(AppFieldFormatter.validate(raw, type))
    }

    fun yearValidation(year: Double): DSValidation {
        val text = RomanianNumber.format(BigDecimal.valueOf(year), 0, 0, groupsDigits = false)
        return validation(AppFieldFormatter.validate(text, YEAR_TYPE))
    }

    fun canSave(values: FieldValues, fields: List<FieldDefinition>): Boolean = fields.all { field ->
        if (!field.applies(values)) {
            true
        } else {
            val text = values[field.key]?.textValue
            val number = (values[field.key] as? FieldValue.Number)?.value
            when (kindOf(field.type)) {
                Kind.TEXT -> text == null || AppFieldFormatter.validate(text, field.type).allowsSaving
                Kind.YEAR -> number == null || yearValidation(number) !is DSValidation.Invalid
                else -> true
            }
        }
    }

    fun urgencyRuleForField(
        fieldKey: String,
        values: FieldValues,
        blueprints: List<ObligationBlueprint>,
    ): UrgencyRule {
        val blueprint = blueprints.firstOrNull {
            it.drivingField == fieldKey && BlueprintRules.applies(it, values)
        } ?: return UrgencyRule.NO_REMINDERS
        return blueprint.dueRemindersFor(values).urgencyRule
    }
}

/**
 * Renders the design-system control for one [FieldDefinition], bound into [values].
 */
@Composable
fun FieldEditor(
    field: FieldDefinition,
    values: FieldValues,
    onValuesChange: (FieldValues) -> Unit,
    isRequired: Boolean = false,
    urgencyRule: UrgencyRule = UrgencyRule.NO_REMINDERS,
) {
    when (FieldValuesCheck.kindOf(field.type)) {
        FieldValuesCheck.Kind.TEXT -> TextFieldEditor(field, values, onValuesChange, isRequired)
        FieldValuesCheck.Kind.SECRET -> SecretFieldEditor(field, values, onValuesChange, isRequired)
        FieldValuesCheck.Kind.NUMBER -> DSNumberField(
            title = field.label,
            value = (values[field.key] as? FieldValue.Number)?.value,
            onValueChange = { next -> onValuesChange(values.with(field.key, next?.let(FieldValue::Number))) },
            unit = MeasurementUnit.of(field.unit),
            isRequired = isRequired,
            footnote = field.footnote,
        )
        FieldValuesCheck.Kind.YEAR -> DSNumberField(
            title = field.label,
            value = (values[field.key] as? FieldValue.Number)?.value,
            onValueChange = { next -> onValuesChange(values.with(field.key, next?.let(FieldValue::Number))) },
            unit = null,
            fractionDigits = 0..0,
            groupsDigits = false,
            isRequired = isRequired,
            footnote = field.footnote,
            validator = FieldValuesCheck::yearValidation,
        )
        FieldValuesCheck.Kind.MONEY -> MoneyFieldEditor(field, values, onValuesChange, isRequired)
        FieldValuesCheck.Kind.DATE -> DSDateField(
            title = field.label,
            day = (values[field.key] as? FieldValue.Day)?.value,
            onDayChange = { next -> onValuesChange(values.with(field.key, next?.let(FieldValue::Day))) },
            isRequired = isRequired,
            footnote = field.footnote,
        )
        FieldValuesCheck.Kind.EXPIRY_DATE -> DSDateField(
            title = field.label,
            day = (values[field.key] as? FieldValue.Day)?.value,
            onDayChange = { next -> onValuesChange(values.with(field.key, next?.let(FieldValue::Day))) },
            isRequired = isRequired,
            urgencyRule = urgencyRule,
            footnote = field.footnote,
        )
        FieldValuesCheck.Kind.TOGGLE -> DSToggleField(
            title = field.label,
            isOn = (values[field.key] as? FieldValue.Toggle)?.value ?: false,
            onToggle = { next -> onValuesChange(values.with(field.key, FieldValue.Toggle(next))) },
            footnote = field.footnote,
        )
        FieldValuesCheck.Kind.CHOICE -> ChoiceFieldEditor(field, values, onValuesChange, isRequired)
        FieldValuesCheck.Kind.MULTI_CHOICE -> MultiChoiceFieldEditor(field, values, onValuesChange)
    }
}

/** A section's secret field (an electronic identity card's codes): a PIN, typed on the number pad. */
@Composable
private fun SecretFieldEditor(
    field: FieldDefinition,
    values: FieldValues,
    onValuesChange: (FieldValues) -> Unit,
    isRequired: Boolean,
) {
    val current = values[field.key]?.textValue.orEmpty()
    DSSecretField(
        title = field.label,
        value = current,
        onValueChange = { next ->
            onValuesChange(values.with(field.key, if (next.isEmpty()) null else FieldValue.Text(next)))
        },
        validation = if (isRequired && current.isBlank()) DSValidation.requiredMissing else DSValidation.Valid,
        footnote = field.footnote,
        kind = DSSecretKind.PIN,
    )
}

@Composable
private fun TextFieldEditor(
    field: FieldDefinition,
    values: FieldValues,
    onValuesChange: (FieldValues) -> Unit,
    isRequired: Boolean,
) {
    val current = values[field.key]?.textValue.orEmpty()
    DSTextField(
        title = field.label,
        value = current,
        onValueChange = { next ->
            onValuesChange(values.with(field.key, if (next.isEmpty()) null else FieldValue.Text(next)))
        },
        validation = FieldValuesCheck.textValidation(current, field.type, isRequired),
        footnote = field.footnote,
        placeholder = field.placeholder,
        singleLine = !FieldValuesCheck.isMultiLine(field.type),
        keyboard = FieldValuesCheck.keyboardFor(field.type),
        type = field.type,
    )
}

@Composable
private fun MoneyFieldEditor(
    field: FieldDefinition,
    values: FieldValues,
    onValuesChange: (FieldValues) -> Unit,
    isRequired: Boolean,
) {
    val storedMoney = (values[field.key] as? FieldValue.Amount)?.value
    var currency by remember(field.key) { mutableStateOf(storedMoney?.currency ?: Money.DEFAULT_CURRENCY) }
    DSMoneyField(
        title = field.label,
        amount = storedMoney?.amount,
        onAmountChange = { amount ->
            onValuesChange(values.with(field.key, amount?.let { FieldValue.Amount(Money(it, currency)) }))
        },
        currencyCode = currency,
        onCurrencyChange = { nextCode ->
            currency = nextCode
            val existing = (values[field.key] as? FieldValue.Amount)?.value?.amount
            if (existing != null) {
                onValuesChange(values.with(field.key, FieldValue.Amount(Money(existing, nextCode))))
            }
        },
        isRequired = isRequired,
        footnote = field.footnote,
    )
}

@Composable
private fun ChoiceFieldEditor(
    field: FieldDefinition,
    values: FieldValues,
    onValuesChange: (FieldValues) -> Unit,
    isRequired: Boolean,
) {
    val options = field.options.orEmpty().filter { FieldRules.isOffered(it, values) }.map { it.key }
    val selected = values[field.key]?.textValue?.let(field::choiceKey)
    DSChoiceField(
        title = field.label,
        options = options,
        optionTitle = { AppFieldFormatter.choiceLabel(field, it) },
        selection = selected,
        onChoose = { key -> onValuesChange(values.with(field.key, key?.let(FieldValue::Text))) },
        validation = if (isRequired && selected == null) DSValidation.requiredMissing else DSValidation.Valid,
        footnote = field.footnote,
        allowsNone = !isRequired,
    )
}

@Composable
private fun MultiChoiceFieldEditor(
    field: FieldDefinition,
    values: FieldValues,
    onValuesChange: (FieldValues) -> Unit,
) {
    val allOptions = field.options.orEmpty()
    val current = (values[field.key] as? FieldValue.Choices)?.value.orEmpty().toSet()
    DSMultiChoiceField(
        title = field.label,
        options = allOptions.map { it.key },
        optionTitle = { AppFieldFormatter.choiceLabel(field, it) },
        selection = current,
        onSelectionChange = { next ->
            val ordered = allOptions.map { it.key }.filter { it in next }
            onValuesChange(
                values.with(field.key, if (ordered.isEmpty()) null else FieldValue.Choices(ordered)),
            )
        },
        footnote = field.footnote,
    )
}
