package com.ar.dosarcusina.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.codes.RecoveryWording
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSControl
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconWell
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.shell.SettingsSection

const val PREF_REMINDER_MINUTE: String = "notifications.reminderMinute"

/** Pages in Settings, ordered as iOS `SettingsPage` without iOS-only iCloud/Spotlight sections. */
enum class SettingsPage(val section: SettingsSection?) {
    NOTIFICATIONS(SettingsSection.NOTIFICATIONS),
    PROTECTION(SettingsSection.PRIVACY),

    /** Protecție's „Cod de recuperare”: opened from Protecție, never listed on the hub. */
    RECOVERY_CODE(SettingsSection.RECOVERY_CODE),
    DOSAR_SCREEN(SettingsSection.CATEGORIES),
    BACKUP(SettingsSection.BACKUP),
    AI(SettingsSection.AI),
    LEARNED(null),
    REPAIRS(SettingsSection.REPAIRS),
    EXAMPLES(SettingsSection.EXAMPLES),
    ABOUT(SettingsSection.ABOUT),

    /** Despre's „Probleme la primire”: opened from Despre, never listed on the hub. */
    SHARE_PROBLEMS(null),
    ;

    val title: String
        get() = when (this) {
            NOTIFICATIONS -> Word.app("Notificări").written()
            PROTECTION -> Word.app("Protecție").written()
            RECOVERY_CODE -> RecoveryWording.pageTitle
            DOSAR_SCREEN -> Word.app("Ecranul Dosar").written()
            BACKUP -> Word.app("Copie de siguranță").written()
            AI -> Word.app("Citire cu AI").written()
            LEARNED -> Word.app("Ce am învățat").written()
            REPAIRS -> Word.app("De corectat").written()
            EXAMPLES -> Word.app("Exemple").written()
            ABOUT -> Word.app("Despre").written()
            SHARE_PROBLEMS -> Word.app("Probleme la primire").written()
        }

    /** Whether the hub lists it: the pages opened from another page aren't. */
    private val isListed: Boolean get() = this != SHARE_PROBLEMS && this != RECOVERY_CODE

    val symbol: DSSymbol
        get() = when (this) {
            NOTIFICATIONS -> DSSymbol.SOON
            PROTECTION -> DSSymbol.LOCK
            RECOVERY_CODE -> DSSymbol.KEY
            DOSAR_SCREEN -> DSSymbol.BINDER
            BACKUP -> DSSymbol.FOLDER
            AI -> DSSymbol.DOCUMENT
            LEARNED -> DSSymbol.GRADUATION
            REPAIRS -> DSSymbol.WRENCH
            EXAMPLES -> DSSymbol.STAR
            ABOUT -> DSSymbol.INFO
            SHARE_PROBLEMS -> DSSymbol.WARNING
        }

    companion object {
        /**
         * The pages open in Setări, first opened first, kept by their names in the sheet's saved state;
         * none open (the hub) is kept too, so the sheet never comes back on the page it was opened at.
         */
        val openPagesSaver: Saver<SnapshotStateList<SettingsPage>, ArrayList<String>> = Saver(
            save = { pages -> ArrayList(pages.map { it.name }) },
            restore = { names -> names.mapNotNull(::named).toMutableStateList() },
        )

        private fun named(name: String): SettingsPage? = entries.firstOrNull { it.name == name }

        /** The pages a link to [section] opens, the page it is reached from first. */
        fun opening(section: SettingsSection?): List<SettingsPage> = when (val page = of(section)) {
            null -> emptyList()
            RECOVERY_CODE -> listOf(PROTECTION, RECOVERY_CODE)
            else -> listOf(page)
        }

        fun of(section: SettingsSection?): SettingsPage? =
            section?.let { target -> entries.firstOrNull { it.section == target } }

        fun groups(hasExamples: Boolean): List<List<SettingsPage>> {
            val active = entries.filter { (it != EXAMPLES || hasExamples) && it.isListed }.toSet()
            return listOf(
                listOf(NOTIFICATIONS, PROTECTION),
                listOf(DOSAR_SCREEN, BACKUP),
                listOf(AI, LEARNED),
                listOf(REPAIRS, EXAMPLES),
                listOf(ABOUT),
            ).map { group -> group.filter { it in active } }.filter { it.isNotEmpty() }
        }
    }
}

/** Short status subtitles on the Settings hub, matching iOS `SettingsStatus`. */
object SettingsStatus {
    fun notifications(systemAllowed: Boolean, isOn: Boolean, minuteOfDay: Int): String = when {
        !systemAllowed -> Word.app("Oprite din Configurări").written()
        !isOn -> Word.app("Oprite pe acest telefon").written()
        else -> Word.app("Pornite, la %@", Word.text(DosarFormat.time(minuteOfDay))).written()
    }

    fun protection(
        appLock: Boolean,
        lockedCategories: Int,
        unlockName: String,
        needsChoosingAgain: Boolean,
    ): String = when {
        needsChoosingAgain ->
            Word.app("Totul cere %@ până alegi din nou", Word.text(unlockName)).written()
        appLock ->
            Word.app("Toată aplicația cere %@", Word.text(unlockName)).written()
        lockedCategories <= 0 ->
            Word.app("Oprită").written()
        else -> {
            val cats = Word.app("%lld categorii", Word.count(lockedCategories)).written()
            Word.app("%@ pentru %@", Word.text(unlockName), Word.text(cats)).written()
        }
    }

    fun dosarScreen(hiddenCategories: Int): String = if (hiddenCategories <= 0) {
        Word.app("Toate categoriile se văd").written()
    } else {
        Word.app("%lld categorii ascunse", Word.count(hiddenCategories)).written()
    }

    fun backup(): String = Word.app("Doar pe telefon").written()

    fun ai(): String = Word.app("Oprită, citesc pe telefon").written()

    fun learned(issuersCount: Int): String = if (issuersCount <= 0) {
        Word.app("Nimic încă").written()
    } else {
        Word.app("De la %lld firme", Word.count(issuersCount)).written()
    }

    fun repairs(count: Int): String = if (count <= 0) {
        Word.app("Nimic de corectat").written()
    } else {
        Word.app("%lld lucruri de corectat", Word.count(count)).written()
    }

    fun examples(): String = Word.app("Sunt în dosar").written()

    fun about(versionName: String, versionCode: Int): String = Word.app(
        "Versiunea %@ (build %@)",
        Word.text(versionName),
        Word.text(versionCode.toString()),
    ).written()
}

/** Shared toggle row meeting minimum 48 dp touch target and TalkBack semantics. */
@Composable
fun DSToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    symbol: DSSymbol? = null,
    tint: androidx.compose.ui.graphics.Color? = null,
    enabled: Boolean = true,
) {
    val colors = DS.colors
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = ripple(),
            ) { next ->
                haptics.performHapticFeedback(
                    if (next) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
                )
                onCheckedChange(next)
            }
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (symbol != null) {
            DSIconWell(symbol, tint ?: colors.accent)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2)) {
            DSText(title, DSTextStyle.BODY, color = if (enabled) colors.label else colors.tertiaryLabel)
            if (subtitle != null) {
                DSText(subtitle, DSTextStyle.FOOTNOTE, color = colors.secondaryLabel)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
        )
    }
}

/** Section card with optional header and footer matching Settings layout. */
@Composable
fun SettingsSectionBlock(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        if (header != null) {
            DSSectionHeader(header)
        }
        DSCard {
            content()
        }
        if (footer != null) {
            DSText(
                footer,
                DSTextStyle.FOOTNOTE,
                Modifier.padding(horizontal = DSSpace.xxs),
                color = DS.colors.secondaryLabel,
            )
        }
    }
}

/** Reusable Settings navigation/action row inside a [SettingsSectionBlock]. */
@Composable
fun SettingsNavigationRow(
    title: String,
    subtitle: String? = null,
    symbol: DSSymbol? = null,
    tint: androidx.compose.ui.graphics.Color? = null,
    showsChevron: Boolean = true,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = DS.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (symbol != null) {
            DSIconWell(symbol, tint ?: colors.accent)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2)) {
            DSText(title, DSTextStyle.HEADLINE, color = if (enabled) colors.label else colors.tertiaryLabel)
            if (subtitle != null) {
                DSText(subtitle, DSTextStyle.SUBHEADLINE, color = colors.secondaryLabel)
            }
        }
        if (showsChevron) {
            DSIcon(DSSymbol.CHEVRON, colors.tertiaryLabel)
        }
    }
}

@Composable
fun SettingsRowDivider() {
    DSRowSeparator()
}
