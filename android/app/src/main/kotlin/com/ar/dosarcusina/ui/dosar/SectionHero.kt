@file:Suppress("TooManyFunctions") // Hero card composables for vehicle, home, pet, member, and standard sections.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.FieldFormatter
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.attention.BoxStatus
import com.ar.dosarcusina.core.urgency.DateUrgency
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSBoxTone
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSContinuousShape
import com.ar.dosarcusina.ui.ds.DSExampleBadge
import com.ar.dosarcusina.ui.ds.DSExpiryBadge
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStatusBadge
import com.ar.dosarcusina.ui.ds.DSStatusLine
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTemplateTint
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.undoToast

private const val ROLE_HERO_IDENTIFIER = "identifier"
private const val ROLE_HERO_LOCATION = "location"
private const val HERO_VEHICLE = "vehicle"
private const val HERO_HOME = "home"
private const val HERO_PET = "pet"
private const val HERO_DOCUMENT = "document"
private const val HERO_PHOTO_SIDE = 240
private const val TINT_WELL_ALPHA = 0.14f
private const val BORDER_ALPHA = 0.2f
private const val SUBTITLE_MAX_LINES = 2
private val HERO_PHOTO_SIZE = 76.dp
private val HERO_ARTWORK_RADIUS = 16.dp
private val PLATE_RADIUS = 8.dp
private val PLATE_BORDER_WIDTH = 1.dp

@Composable
fun SectionHero(
    asset: Asset,
    template: CategoryTemplate?,
    snap: BinderSnapshot,
    locks: BinderLocks,
    /** The page's saves, the section page's own ([SectionScreen]). */
    saves: ScreenSaves,
) {
    val binder = LocalOpenBinder.current
    val fields = remember(snap, asset) { DosarSnapshotQueries.categoryFields(snap, asset) }
    val tint = DSTemplateTint.color(asset.tintOverrideRaw ?: template?.tintRaw, DS.colors)
    val symbol = DSSymbol.of(asset.symbolOverride ?: template?.symbol)
    var photo by remember(asset.photoData) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(asset.photoData) {
        photo = DocumentMedia.loadSectionPhoto(binder, asset.photoData, HERO_PHOTO_SIDE)
    }

    DSCard(padding = DSSpace.l) {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                HeroArtwork(symbol, tint, photo, template?.heroStyleRaw == HERO_PET)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(DSSpace.xxs),
                ) {
                    DSText(asset.name, DSTextStyle.DISPLAY)
                    AssetFacts.subtitle(asset.keptValues.value, fields)?.let {
                        DSText(
                            it,
                            DSTextStyle.SUBHEADLINE,
                            color = DS.colors.secondaryLabel,
                            numeric = true,
                            maxLines = SUBTITLE_MAX_LINES,
                        )
                    }
                    if (asset.isExample) DSExampleBadge()
                }
            }
            HeroStyleDetails(asset, template, fields, snap, locks, saves)
            HeroStatusLine(asset, snap, locks)
        }
    }
}

@Composable
private fun HeroArtwork(symbol: DSSymbol, tint: Color, photo: ImageBitmap?, circular: Boolean) {
    val shape = if (circular) CircleShape else DSContinuousShape(HERO_ARTWORK_RADIUS)
    Box(
        modifier = Modifier
            .size(HERO_PHOTO_SIZE)
            .clip(shape)
            .background(tint.copy(alpha = TINT_WELL_ALPHA)),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            DSIcon(symbol, tint, size = DSIconSize.hero)
        }
    }
}

@Composable
private fun HeroStyleDetails(
    asset: Asset,
    template: CategoryTemplate?,
    fields: List<FieldDefinition>,
    snap: BinderSnapshot,
    locks: BinderLocks,
    saves: ScreenSaves,
) {
    val values = asset.keptValues.value
    when (template?.heroStyleRaw) {
        HERO_VEHICLE -> {
            AssetFacts.text(ROLE_HERO_IDENTIFIER, values, fields)?.let { plate ->
                val formatted = FieldFormatter.formatPlate(plate) ?: plate
                val plateShape = DSContinuousShape(PLATE_RADIUS)
                Box(
                    modifier = Modifier
                        .clip(plateShape)
                        .background(DS.colors.fill)
                        .border(PLATE_BORDER_WIDTH, DS.colors.secondaryLabel.copy(alpha = BORDER_ALPHA), plateShape)
                        .padding(horizontal = DSSpace.s, vertical = DSSpace.xxs),
                ) {
                    DSText(formatted, DSTextStyle.HEADLINE, numeric = true, fontWeight = FontWeight.SemiBold)
                }
            }
            HeroMetricBlock(asset, fields, snap, saves)
        }
        HERO_HOME -> {
            AssetFacts.text(ROLE_HERO_LOCATION, values, fields)?.let {
                DSText(it, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
            }
        }
        HERO_PET -> {
            val today = LocalToday.current.day
            AssetFacts.startDate(values, fields)?.let { born ->
                SectionWording.ageText(born, today)?.let {
                    DSText(it, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel, numeric = true)
                }
            }
        }
        HERO_DOCUMENT -> {
            val today = LocalToday.current.day
            AssetFacts.expiry(values, fields)?.let { expiry ->
                val deadlines = DosarSnapshotQueries.deadlines(snap, locks)
                val rule = DateUrgency.rule(expiry, deadlines.filter { it.sectionId == asset.id })
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DSExpiryBadge(rule.urgency(expiry, today), today.daysTo(expiry), today = today)
                    DSText(PocketWording.validity(expiry, today), DSTextStyle.SUBHEADLINE, numeric = true)
                }
            }
        }
        else -> if (template?.behavior?.role == Role.HOLDER) {
            MemberHeroDetails(asset, fields, snap, locks)
        } else {
            HeroMetricBlock(asset, fields, snap, saves)
        }
    }
}

@Composable
private fun HeroMetricBlock(asset: Asset, fields: List<FieldDefinition>, snap: BinderSnapshot, saves: ScreenSaves) {
    val binder = LocalOpenBinder.current
    val toasts = LocalToastCenter.current
    val heroField = HeroMetric.field(fields)
    val heroValue = HeroMetric.value(asset.keptValues.value, fields)
    val heroUnit = heroField?.unit?.let(MeasurementUnit::of)
    val latestReading = remember(snap, asset) { DosarSnapshotQueries.latestCounterReading(snap, asset) }

    if (heroField != null && heroValue != null) {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
            DSText(heroField.label, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
            DSText(
                UnitWording.written(heroValue, heroUnit, fewestFractionDigits = 0, mostFractionDigits = 0),
                DSTextStyle.DISPLAY,
                numeric = true,
            )
        }
    }
    val reading = latestReading?.first
    if (reading != null && reading.startsCounter) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSText(Word.app("Contor nou").written(), DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
            DSLinkButton(
                title = Word.app("Nu e contor nou").written(),
                onClick = {
                    val title = Word.app("Citirile se socotesc din nou împreună.").written()
                    saves.run(
                        SaveKind.IN_ORDER,
                        binder,
                        save = { binder.assets.notANewCounter(reading) },
                        toast = { receipt -> undoToast(title, receipt) },
                    ) { result ->
                        result.onFailure { error ->
                            toasts?.show(DSToast.failure(SaveFailureWording.message(error, formKept = false)))
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun MemberHeroDetails(
    asset: Asset,
    fields: List<FieldDefinition>,
    snap: BinderSnapshot,
    locks: BinderLocks,
) {
    val values = asset.keptValues.value
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val docs = remember(snap, asset, templates) { SectionPapers.personal(snap, asset, templates) }
    val today = LocalToday.current.day

    fields.firstOrNull { it.key == MemberFields.BONUS_MALUS }?.let { field ->
        values[field.key]?.let { value ->
            val display = com.ar.dosarcusina.app.wording.AppFieldFormatter.display(value, field)
            DSText(
                Word.app("%@ · %@", Word.text(field.label), Word.text(display)).written(),
                DSTextStyle.SUBHEADLINE,
                color = DS.colors.secondaryLabel,
            )
        }
    }
    if (docs.isNotEmpty()) {
        val next = DocumentPageFacts.nextToExpire(snap, docs, templates)
        // The lock of the document it names, as the iPhone's hero: never another document's.
        if (next != null && locks.isLocked(next.first.templateKey)) {
            DSText(LockedWording.nextDocumentLabel, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
        } else {
            if (next != null) {
                val (doc, day) = next
                DSText(
                    Word.app("Următorul act care expiră: %@", Word.text("${doc.name} (${DosarFormat.day(day)})"))
                        .written(),
                    DSTextStyle.SUBHEADLINE,
                    color = DS.colors.secondaryLabel,
                    numeric = true,
                )
            } else {
                DSText(
                    Word.app("Niciun act cu dată de expirare încă.").written(),
                    DSTextStyle.FOOTNOTE,
                    color = DS.colors.secondaryLabel,
                )
            }
        }
    }
    // Check warranty if applicable
    AssetFacts.purchase(values, fields).warrantyUntil?.let { until ->
        val rule = DateUrgency.rule(until, emptyList())
        DSExpiryBadge(rule.urgency(until, today), today.daysTo(until), today = today)
    }
}

@Composable
private fun HeroStatusLine(asset: Asset, snap: BinderSnapshot, locks: BinderLocks) {
    val today = LocalToday.current.day
    val descendants = remember(snap, asset) { DosarSnapshotQueries.descendantIds(snap, asset) }
    val deadlines = remember(snap, locks) { DosarSnapshotQueries.deadlines(snap, locks) }
    val status = remember(asset.id, descendants, deadlines, today) {
        BoxStatus.make(asset.id, descendants, deadlines, today)
    }
    val line = status.heroLine { childSensitive -> childSensitive }
    DSStatusLine(BoxLineWording.statusText(line, today), DSBoxTone.of(status))
}
