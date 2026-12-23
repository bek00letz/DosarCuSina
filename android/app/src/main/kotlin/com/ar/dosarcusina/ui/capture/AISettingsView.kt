@file:Suppress("TooManyFunctions", "LongMethod", "MaxLineLength", "MatchingDeclarationName")

package com.ar.dosarcusina.ui.capture

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.ai.AIClient
import com.ar.dosarcusina.app.ai.AIKeyStatus
import com.ar.dosarcusina.app.ai.AIModel
import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.app.ai.AIProviderError
import com.ar.dosarcusina.app.ai.AIProviderException
import com.ar.dosarcusina.app.ai.AIReadingMode
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSAnimatedVisibility
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCardNumbers
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSecretField
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import kotlinx.serialization.SerializationException
import java.io.IOException
import com.ar.dosarcusina.ui.settings.DSToggleRow
import com.ar.dosarcusina.ui.settings.SettingsNavigationRow
import com.ar.dosarcusina.ui.settings.SettingsRowDivider
import com.ar.dosarcusina.ui.settings.SettingsSectionBlock
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import kotlinx.coroutines.launch

/** Wording helpers for [AIKeyStatus] and [AIModel] picker summaries. */
object AIKeyWording {
    fun message(status: AIKeyStatus, provider: AIProvider): String? = when (status) {
        AIKeyStatus.Valid -> Word.app("Cheia merge. Documentele scanate vor fi citite mai bine.").written()
        AIKeyStatus.Empty -> null
        is AIKeyStatus.Failed -> if (status.error == AIProviderError.NOT_CONFIGURED &&
            provider == AIProvider.OPEN_AI_COMPATIBLE
        ) {
            Word.app("Scrie adresa serviciului (https://…) și numele modelului.").written()
        } else {
            status.error.message(provider)
        }
    }

    /**
     * The line under the service's address. Android connects only over https, a home server included
     * (android-differs.json words this key so on Android: „Merge doar o adresă https://, și pe rețeaua
     * de acasă.”); an `http://` address shows it as the field's problem.
     */
    val addressFootnote: String
        get() = Word.app("Pe rețeaua de acasă merge și http://, de exemplu un server LM Studio.").written()

    /** An `http://` address is refused under the field, in the footnote's words. */
    fun addressValidation(address: String): DSValidation = if (AISettingsStore.isClearText(address)) {
        DSValidation.Invalid(addressFootnote)
    } else {
        DSValidation.Valid
    }

    val ownServiceRules: String
        get() = Word.app("Serviciul ales are regulile lui pentru ce trimiți. Citește-le înainte să trimiți acte.").written()

    fun modelSummary(model: String, provider: AIProvider): String = when {
        model.isNotEmpty() -> model
        provider.defaultModel.isEmpty() -> Word.app("Alege un model").written()
        else -> Word.app("Recomandat (%@)", Word.text(provider.defaultModel)).written()
    }
}

/**
 * Full BYOK AI settings (`Setări › Citire cu AI`), wired into [MiscSettingsSections.kt]:
 * provider picker, encrypted key input/removal, custom OpenAI-compatible URL, model picker,
 * reading mode (`OFF` / `ON_DEMAND` / `AUTOMATIC_WHEN_WEAK`), live key test, and learned issuers.
 */
@Composable
fun AISettingsContent(
    onOpenLearned: () -> Unit,
    client: AIClient = remember { AIClient() },
) {
    val context = LocalContext.current
    val graph = LocalAppGraph.current
    val toasts = LocalToastCenter.current
    val scope = rememberCoroutineScope()
    val settings = remember(context, graph.preferences) {
        AISettingsStore.forGraph(context, graph.preferences)
    }
    val revision by settings.revision.collectAsState()

    var provider by remember { mutableStateOf(settings.provider) }
    var typedKey by remember { mutableStateOf("") }
    var hasKey by remember(revision, provider) { mutableStateOf(settings.key(provider) != null) }
    var model by remember(revision, provider) { mutableStateOf(settings.customModel(provider)) }
    var baseURL by remember(revision, provider) { mutableStateOf(settings.baseURLText) }
    var readsAutomatically by remember(revision, provider) { mutableStateOf(settings.readsAutomaticallyWhenUnsure) }
    var showsAdvanced by remember(provider, model) {
        mutableStateOf(provider == AIProvider.OPEN_AI_COMPATIBLE || model.isNotEmpty())
    }
    var status by remember { mutableStateOf<AIKeyStatus?>(null) }
    var isTesting by remember { mutableStateOf(false) }
    var pickingModel by remember { mutableStateOf(false) }

    fun reloadFor(target: AIProvider) {
        typedKey = ""
        status = null
        hasKey = settings.key(target) != null
        model = settings.customModel(target)
        baseURL = settings.baseURLText
        readsAutomatically = settings.readsAutomaticallyWhenUnsure
        showsAdvanced = target == AIProvider.OPEN_AI_COMPATIBLE || model.isNotEmpty()
    }

    fun saveAndTest() {
        // An address Android won't connect to is refused before anything is kept.
        if (provider == AIProvider.OPEN_AI_COMPATIBLE && !settings.keepBaseURL(baseURL)) {
            status = AIKeyStatus.Failed(AIProviderError.NOT_CONFIGURED)
            return
        }
        val trimmed = typedKey.trim()
        if (trimmed.isNotEmpty()) {
            if (!settings.saveKey(trimmed, provider)) {
                status = AIKeyStatus.Failed(AIProviderError.BAD_RESPONSE)
                return
            }
            typedKey = ""
            hasKey = true
        }
        settings.setCustomModel(model, provider)
        val config = settings.config(provider)
        if (config == null) {
            status = AIKeyStatus.Failed(AIProviderError.NOT_CONFIGURED)
            return
        }
        isTesting = true
        scope.launch {
            status = client.testKey(config)
            isTesting = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.l)) {
        SettingsSectionBlock(
            header = Word.app("Inteligență artificială (opțional)").written(),
            footer = Word.app(
                "Cheile stau doar pe acest telefon. Un act ajunge la serviciul ales doar când apeși „Citește mai bine” pe el sau, dacă alegi mai sus, când telefonul nu e sigur ce a citit.",
            ).written(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSChoiceField(
                    title = Word.app("Serviciul").written(),
                    options = AIProvider.entries,
                    optionTitle = { it.pickerName },
                    selection = provider,
                    onChoose = { chosen ->
                        val next = chosen ?: return@DSChoiceField
                        provider = next
                        settings.provider = next
                        reloadFor(next)
                    },
                )

                AIKeyInputBlock(
                    provider = provider,
                    hasKey = hasKey,
                    typedKey = typedKey,
                    onTypedKeyChange = { typedKey = it },
                    onDeleteKey = {
                        settings.deleteKey(provider)
                        reloadFor(provider)
                    },
                    onOpenKeyPage = { url -> OtherApps.webPage(context, toasts, url) },
                )

                if (provider == AIProvider.OPEN_AI_COMPATIBLE) {
                    DSTextField(
                        title = Word.app("Adresa serviciului").written(),
                        value = baseURL,
                        onValueChange = {
                            baseURL = it
                            settings.keepBaseURL(it)
                        },
                        validation = AIKeyWording.addressValidation(baseURL),
                        placeholder = Word.app("https://…/v1").written(),
                        footnote = AIKeyWording.addressFootnote,
                        cardNumbers = DSCardNumbers.NOT_KEPT,
                    )
                }

                SettingsRowDivider()
                SettingsNavigationRow(
                    title = Word.app("Avansat").written(),
                    subtitle = AIKeyWording.modelSummary(model, provider),
                    showsChevron = true,
                    onClick = { showsAdvanced = !showsAdvanced },
                )
                DSAnimatedVisibility(visible = showsAdvanced) {
                    SettingsNavigationRow(
                        title = Word.app("Model").written(),
                        subtitle = AIKeyWording.modelSummary(model, provider),
                        onClick = { pickingModel = true },
                    )
                }

                AIActionsBlock(
                    provider = provider,
                    hasKey = hasKey,
                    typedKey = typedKey,
                    readsAutomatically = readsAutomatically,
                    isTesting = isTesting,
                    status = status,
                    onToggleAuto = { enabled ->
                        readsAutomatically = enabled
                        settings.readingMode = if (enabled) {
                            AIReadingMode.AUTOMATIC_WHEN_WEAK
                        } else {
                            AIReadingMode.ON_DEMAND
                        }
                    },
                    onTest = ::saveAndTest,
                    onOpenPolicy = { url -> OtherApps.webPage(context, toasts, url) },
                )
            }
        }

        SettingsSectionBlock {
            SettingsNavigationRow(
                title = Word.app("Ce am învățat").written(),
                symbol = DSSymbol.GRADUATION,
                onClick = onOpenLearned,
            )
        }
    }

    DSSheet(visible = pickingModel, onDismissRequest = { pickingModel = false }) {
        AIModelPickerSheet(
            provider = provider,
            selectedModel = model,
            settings = settings,
            client = client,
            onChooseModel = { chosen ->
                model = chosen
                pickingModel = false
            },
            onDismiss = { pickingModel = false },
        )
    }
}

private sealed interface ModelPickerPhase {
    data object Loading : ModelPickerPhase
    data class Loaded(val models: List<AIModel>) : ModelPickerPhase
    data object NeedsKey : ModelPickerPhase
    data class Failed(val error: AIProviderError) : ModelPickerPhase
}

@Composable
private fun AIModelPickerSheet(
    provider: AIProvider,
    selectedModel: String,
    settings: AISettingsStore,
    client: AIClient,
    onChooseModel: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var phase by remember(provider) { mutableStateOf<ModelPickerPhase>(ModelPickerPhase.Loading) }
    var typed by remember(provider) { mutableStateOf("") }

    suspend fun loadModels() {
        phase = fetchPickerModels(settings, client, provider)
    }

    fun choose(id: String) {
        val saved = if (id == provider.defaultModel) "" else id
        settings.setCustomModel(saved, provider)
        onChooseModel(saved)
    }

    LaunchedEffect(provider) { loadModels() }

    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(
            title = Word.app("Model").written(),
            cancelTitle = Word.app("Închide").written(),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(DSSpace.m)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.l),
        ) {
            if (provider.defaultModel.isNotEmpty()) {
                SettingsSectionBlock(
                    header = Word.app("Recomandat").written(),
                    footer = Word.app("Merge bine pentru acte și facturi, la un cost mic.").written(),
                ) {
                    ModelOptionRow(
                        id = provider.defaultModel,
                        detail = null,
                        chosen = selectedModel.isEmpty() || selectedModel == provider.defaultModel,
                        onClick = { choose("") },
                    )
                }
            }

            SettingsSectionBlock(header = Word.app("Modelele cheii tale").written()) {
                when (val current = phase) {
                    ModelPickerPhase.Loading -> DSDelayedProgress(
                        label = Word.app("Întreb %@ ce modele poți folosi…", Word.text(provider.pickerName)).written(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ModelPickerPhase.NeedsKey -> DSText(
                        text = if (provider == AIProvider.OPEN_AI_COMPATIBLE) {
                            Word.app("Scrie întâi adresa serviciului și apasă „Testează”. Apoi îți arăt modelele lui.").written()
                        } else {
                            Word.app("Pune întâi cheia și apasă „Testează”. Apoi îți arăt modelele pe care le poate folosi.").written()
                        },
                        style = DSTextStyle.FOOTNOTE,
                        color = DS.colors.secondaryLabel,
                    )
                    is ModelPickerPhase.Failed -> Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                        DSText(current.error.message(provider), DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
                        DSSecondaryButton(
                            title = Word.app("Încearcă din nou").written(),
                            onClick = { scope.launch { loadModels() } },
                        )
                    }
                    is ModelPickerPhase.Loaded -> {
                        val options = current.models.filter { it.id != provider.defaultModel }
                        if (options.isEmpty()) {
                            DSText(
                                Word.app(
                                    "Cheia nu are acces la modele care citesc poze. Poți scrie numele unui model mai jos.",
                                ).written(),
                                DSTextStyle.FOOTNOTE,
                                color = DS.colors.secondaryLabel,
                            )
                        } else {
                            Column {
                                options.forEachIndexed { idx, opt ->
                                    if (idx > 0) DSRowSeparator()
                                    ModelOptionRow(
                                        id = opt.id,
                                        detail = opt.displayName,
                                        chosen = selectedModel == opt.id,
                                        onClick = { choose(opt.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SettingsSectionBlock(header = Word.app("Scriu eu numele").written()) {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                    DSTextField(
                        title = Word.app("Numele modelului").written(),
                        value = typed,
                        onValueChange = { typed = it },
                        placeholder = Word.app("de exemplu gemini-3.8-pro").written(),
                        cardNumbers = DSCardNumbers.NOT_KEPT,
                    )
                    DSPrimaryButton(
                        title = Word.app("Folosește acest model").written(),
                        enabled = typed.trim().isNotEmpty(),
                        onClick = { choose(typed.trim()) },
                    )
                }
            }

            DSSecondaryButton(title = Word.app("Închide").written(), onClick = onDismiss)
        }
    }
}

@Composable
private fun ModelOptionRow(
    id: String,
    detail: String?,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    DSListRow(
        title = id,
        subtitle = detail?.takeIf { it != id },
        modifier = Modifier.clickable(onClick = onClick),
        trailing = if (chosen) {
            { DSIcon(DSSymbol.DONE, DS.colors.accent) }
        } else {
            null
        },
    )
}

private suspend fun fetchPickerModels(
    settings: AISettingsStore,
    client: AIClient,
    provider: AIProvider,
): ModelPickerPhase {
    val connection = settings.connection(provider) ?: return ModelPickerPhase.NeedsKey
    return try {
        ModelPickerPhase.Loaded(client.listModels(connection))
    } catch (err: AIProviderException) {
        ModelPickerPhase.Failed(err.error)
    } catch (err: IOException) {
        ModelPickerPhase.Failed(AIProviderError.fromTransport(err))
    } catch (err: SecurityException) {
        ModelPickerPhase.Failed(AIProviderError.fromTransport(err))
    } catch (err: SerializationException) {
        ModelPickerPhase.Failed(AIProviderError.fromTransport(err))
    } catch (err: IllegalArgumentException) {
        ModelPickerPhase.Failed(AIProviderError.fromTransport(err))
    } catch (err: IllegalStateException) {
        ModelPickerPhase.Failed(AIProviderError.fromTransport(err))
    }
}

@Composable
private fun AIKeyInputBlock(
    provider: AIProvider,
    hasKey: Boolean,
    typedKey: String,
    onTypedKeyChange: (String) -> Unit,
    onDeleteKey: () -> Unit,
    onOpenKeyPage: (String) -> Unit,
) {
    if (hasKey) {
        DSListRow(
            title = Word.app("Ai pus o cheie pentru %@", Word.text(provider.pickerName)).written(),
            symbol = DSSymbol.KEY,
            tint = DS.colors.accent,
        )
        DSSecondaryButton(
            title = Word.app("Șterge cheia").written(),
            symbol = DSSymbol.TRASH,
            role = DSButtonRole.DESTRUCTIVE,
            onClick = onDeleteKey,
        )
    } else {
        DSText(
            Word.app(
                "Cu o cheie proprie, aplicația citește mai bine facturile și actele scanate. Fără ea, scanarea merge la fel, direct pe telefon.",
            ).written(),
            DSTextStyle.SUBHEADLINE,
            color = DS.colors.secondaryLabel,
        )
        provider.keyPageURL?.let { url ->
            DSLinkButton(
                title = Word.app("Ia o cheie de la %@", Word.text(provider.pickerName)).written(),
                onClick = { onOpenKeyPage(url) },
            )
        }
        val keyTitle = if (provider.requiresKey) {
            Word.app("Cheia ta").written()
        } else {
            Word.app("Cheia ta (dacă serviciul cere)").written()
        }
        DSSecretField(
            title = keyTitle,
            value = typedKey,
            onValueChange = onTypedKeyChange,
            footnote = Word.app("Lipește cheia aici").written(),
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun AIActionsBlock(
    provider: AIProvider,
    hasKey: Boolean,
    typedKey: String,
    readsAutomatically: Boolean,
    isTesting: Boolean,
    status: AIKeyStatus?,
    onToggleAuto: (Boolean) -> Unit,
    onTest: () -> Unit,
    onOpenPolicy: (String) -> Unit,
) {
    if (hasKey || !provider.requiresKey) {
        SettingsRowDivider()
        DSToggleRow(
            title = Word.app("Citește automat când nu sunt sigur").written(),
            subtitle = Word.app(
                "Dacă telefonul nu citește sigur un act, îl trimite singur la %@, cu cheia ta.",
                Word.text(provider.displayName),
            ).written(),
            checked = readsAutomatically,
            onCheckedChange = onToggleAuto,
        )
    }

    val buttonTitle = if (hasKey || typedKey.isBlank()) {
        Word.app("Testează").written()
    } else {
        Word.app("Salvează și testează").written()
    }
    DSPrimaryButton(
        title = buttonTitle,
        enabled = !isTesting && (!provider.requiresKey || hasKey || typedKey.trim().isNotEmpty()),
        onClick = onTest,
    )

    if (isTesting) {
        DSDelayedProgress(
            label = Word.app("Verific…").written(),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    status?.let { keyStatus ->
        AIKeyWording.message(keyStatus, provider)?.let { msg ->
            DSNotice(
                kind = if (keyStatus == AIKeyStatus.Valid) DSNoticeKind.SUCCESS else DSNoticeKind.WARNING,
                title = msg,
            )
        }
    }

    val policyUrl = provider.dataPolicyURL
    if (policyUrl != null) {
        DSLinkButton(
            title = Word.app("Cum folosește %@ ce trimiți", Word.text(provider.displayName)).written(),
            onClick = { onOpenPolicy(policyUrl) },
        )
    } else {
        DSText(
            AIKeyWording.ownServiceRules,
            DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
    }
}
