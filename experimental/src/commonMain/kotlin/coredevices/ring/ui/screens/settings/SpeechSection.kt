package coredevices.ring.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalUriHandler
import coreapp.ring.generated.resources.Res
import coreapp.ring.generated.resources.settings_speech_cloud_service
import coreapp.ring.generated.resources.settings_speech_cloud_sheet_subtitle
import coreapp.ring.generated.resources.settings_speech_cloud_core
import coreapp.ring.generated.resources.settings_speech_cloud_core_detail
import coreapp.ring.generated.resources.settings_speech_cloud_custom
import coreapp.ring.generated.resources.settings_speech_cloud_custom_detail
import coreapp.ring.generated.resources.settings_speech_custom_endpoint
import coreapp.ring.generated.resources.settings_speech_custom_title
import coreapp.ring.generated.resources.settings_speech_custom_url
import coreapp.ring.generated.resources.settings_speech_custom_url_hint
import coreapp.ring.generated.resources.settings_speech_custom_api_key
import coreapp.ring.generated.resources.settings_speech_custom_model
import coreapp.ring.generated.resources.settings_speech_local_model
import coreapp.ring.generated.resources.settings_speech_local_model_none
import coreapp.ring.generated.resources.settings_speech_local_model_sheet_subtitle
import coreapp.ring.generated.resources.settings_speech_local_model_import
import coreapp.ring.generated.resources.settings_speech_local_model_importing
import coreapp.ring.generated.resources.settings_speech_local_model_size
import coreapp.ring.generated.resources.settings_speech_local_model_delete
import coreapp.ring.generated.resources.settings_speech_agent_model
import coreapp.ring.generated.resources.settings_speech_agent_model_none
import coreapp.ring.generated.resources.settings_speech_agent_model_sheet_subtitle
import coreapp.ring.generated.resources.settings_speech_agent_model_import
import coreapp.ring.generated.resources.settings_speech_agent_model_importing
import coreapp.ring.generated.resources.settings_speech_delete_model
import coreapp.ring.generated.resources.settings_speech_download_lite
import coreapp.ring.generated.resources.settings_speech_download_lite_message
import coreapp.ring.generated.resources.settings_speech_download_message
import coreapp.ring.generated.resources.settings_speech_download_offline
import coreapp.ring.generated.resources.settings_speech_download_required
import coreapp.ring.generated.resources.settings_speech_downloading
import coreapp.ring.generated.resources.settings_speech_engine
import coreapp.ring.generated.resources.settings_speech_engine_download_detail
import coreapp.ring.generated.resources.settings_speech_engine_local_first
import coreapp.ring.generated.resources.settings_speech_engine_local_only
import coreapp.ring.generated.resources.settings_speech_engine_local_only_detail
import coreapp.ring.generated.resources.settings_speech_engine_platform
import coreapp.ring.generated.resources.settings_speech_engine_platform_detail
import coreapp.ring.generated.resources.settings_speech_engine_remote_first
import coreapp.ring.generated.resources.settings_speech_engine_remote_only
import coreapp.ring.generated.resources.settings_speech_engine_remote_only_detail
import coreapp.ring.generated.resources.settings_speech_engine_sheet_subtitle
import coreapp.ring.generated.resources.settings_speech_engine_unsupported
import coreapp.ring.generated.resources.settings_speech_language
import coreapp.ring.generated.resources.settings_speech_language_not_selectable
import coreapp.ring.generated.resources.settings_speech_language_sheet_subtitle
import coreapp.ring.generated.resources.settings_speech_model
import coreapp.ring.generated.resources.settings_speech_model_download_size
import coreapp.ring.generated.resources.settings_speech_model_downloaded
import coreapp.ring.generated.resources.settings_speech_model_sheet_subtitle
import coreapp.ring.generated.resources.settings_speech_search_languages
import coreapp.ring.generated.resources.settings_speech_sign_in_required
import coreapp.ring.generated.resources.settings_speech_wispr
import coreapp.util.generated.resources.automatic
import coreapp.util.generated.resources.cancel
import coredevices.util.models.ModelDownloadStatus
import coredevices.util.models.inProgressSlug
import coredevices.util.models.ModelInfo
import coredevices.util.models.ModelManager
import coredevices.util.models.RecommendedModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.TextButton
import coredevices.ui.M3Dialog
import coredevices.ring.ui.theme.IndexTheme
import coredevices.util.models.CactusSTTMode
import coredevices.util.models.CloudAsrBackend
import coredevices.util.transcription.LocalAsrEngines
import coredevices.util.transcription.LocalLmEngines
import coredevices.util.transcription.LocalModel
import coredevices.util.transcription.PlatformSpeechRecognizer
import coredevices.util.transcription.SpeechModelAvailability
import coredevices.util.transcription.SpokenLanguageOptions
import coredevices.util.transcription.platformModelNeedsDownload
import coredevices.util.transcription.platformModelState
import coredevices.util.transcription.spokenLanguageLabel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import rememberOpenDocumentLauncher
import coreapp.util.generated.resources.Res as UtilRes
import coreapp.util.generated.resources.save

/** Cloud transcription is provided by Wispr Flow; the row is informational. */
private const val WISPR_URL = "https://wispr.ai/"

/** The engines the Index pipeline honours. Rebble modes are routed by STTRouter for the watch
 *  and never reach the ring's transcription service, so they are not offered here. */
internal val indexSpeechModes: List<CactusSTTMode> = listOf(
    CactusSTTMode.PlatformOnly,
    CactusSTTMode.RemoteOnly,
    CactusSTTMode.RemoteFirst,
    CactusSTTMode.LocalFirst,
    CactusSTTMode.LocalOnly,
)

@Composable
internal fun CactusSTTMode.speechEngineName(): String = when (this) {
    CactusSTTMode.PlatformOnly -> stringResource(Res.string.settings_speech_engine_platform)
    CactusSTTMode.RemoteOnly -> stringResource(Res.string.settings_speech_engine_remote_only)
    CactusSTTMode.RemoteFirst -> stringResource(Res.string.settings_speech_engine_remote_first)
    CactusSTTMode.LocalFirst -> stringResource(Res.string.settings_speech_engine_local_first)
    CactusSTTMode.LocalOnly -> stringResource(Res.string.settings_speech_engine_local_only)
    CactusSTTMode.RebbleOnly, CactusSTTMode.RebbleFirst, CactusSTTMode.RebbleFallback -> name
}

@Composable
internal fun CactusSTTMode.speechEngineDetail(): String = when (this) {
    CactusSTTMode.PlatformOnly -> stringResource(Res.string.settings_speech_engine_platform_detail)
    CactusSTTMode.RemoteOnly -> stringResource(Res.string.settings_speech_engine_remote_only_detail)
    CactusSTTMode.RemoteFirst -> stringResource(Res.string.settings_speech_engine_download_detail)
    CactusSTTMode.LocalFirst -> stringResource(Res.string.settings_speech_engine_download_detail)
    CactusSTTMode.LocalOnly -> stringResource(Res.string.settings_speech_engine_local_only_detail)
    CactusSTTMode.RebbleOnly, CactusSTTMode.RebbleFirst, CactusSTTMode.RebbleFallback -> ""
}

/** Cloud transcription runs against the Core account unless a custom endpoint is configured. */
internal fun CactusSTTMode.needsSignIn(cloudBackend: CloudAsrBackend = CloudAsrBackend.Core): Boolean =
    this != CactusSTTMode.LocalOnly &&
        this != CactusSTTMode.PlatformOnly &&
        cloudBackend == CloudAsrBackend.Core

internal fun CactusSTTMode.needsLocalModel(): Boolean =
    this == CactusSTTMode.LocalOnly ||
        this == CactusSTTMode.LocalFirst ||
        this == CactusSTTMode.RemoteFirst

/** Hardware can't run this engine, so picking it would never work. */
internal fun speechEngineBlockedReason(mode: CactusSTTMode, onDeviceSupported: Boolean): StringResource? =
    if (mode != CactusSTTMode.RemoteOnly && mode != CactusSTTMode.PlatformOnly && !onDeviceSupported) {
        Res.string.settings_speech_engine_unsupported
    } else {
        null
    }

/** Selectable, but the speech model has to come down first. */
internal fun speechEngineNeedsDownload(
    mode: CactusSTTMode,
    onDeviceSupported: Boolean,
    hasOfflineModels: Boolean,
    platformModelNeedsDownload: Boolean,
    usesImportedModels: Boolean = false,
): Boolean = when {
    mode == CactusSTTMode.PlatformOnly -> platformModelNeedsDownload
    usesImportedModels -> false
    else -> mode.needsLocalModel() && onDeviceSupported && !hasOfflineModels
}

internal fun platformModelSubtitle(
    spokenLanguage: String?,
    availability: SpeechModelAvailability,
    download: ModelDownloadStatus,
): String = "${spokenLanguageLabel(spokenLanguage)} · ${platformModelState(availability, download)}"


/** The language can only be chosen when the model doing the transcribing understands more than one. */
internal fun spokenLanguageSelectable(mode: CactusSTTMode, model: ModelInfo?): Boolean =
    !mode.needsLocalModel() || model == null || model.supportsMultiLanguage

@Composable
internal fun spokenLanguageRowSubtitle(spokenLanguage: String?, selectable: Boolean): String =
    if (selectable) {
        spokenLanguageLabel(spokenLanguage)
    } else {
        stringResource(Res.string.settings_speech_language_not_selectable)
    }

@Composable
fun SpeechSection(
    mode: CactusSTTMode,
    spokenLanguage: String?,
    cloudBackend: CloudAsrBackend,
    localModelId: String?,
    lmModelId: String?,
    onDeviceSupported: Boolean,
    platformSttAvailable: Boolean,
    signedIn: Boolean,
    onSelectMode: (CactusSTTMode) -> Unit,
    onSelectLanguage: (String?) -> Unit,
    onSelectCloudBackend: (CloudAsrBackend) -> Unit,
    onSelectLocalModel: (String?) -> Unit,
    onSelectLmModel: (String?) -> Unit,
    onRequireSignIn: () -> Unit,
    /** Opens the routed speech model download dialog for the configured engine. */
    onShowModelDownload: () -> Unit,
) {
    var showEngineSheet by remember { mutableStateOf(false) }
    var showCloudSheet by remember { mutableStateOf(false) }
    var showCustomEndpointDialog by remember { mutableStateOf(false) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    val platformSpeechRecognizer = koinInject<PlatformSpeechRecognizer>()
    val localEngines = koinInject<LocalAsrEngines>()
    val localEngine = remember(localEngines) { localEngines.all.firstOrNull() }
    val localEngineAvailable by produceState(false, localEngine) {
        value = localEngine?.isAvailable() == true
    }
    var localModels by remember { mutableStateOf<List<LocalModel>>(emptyList()) }
    var showLocalModelSheet by remember { mutableStateOf(false) }
    var importingModel by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(localEngine, localEngineAvailable) {
        if (localEngineAvailable) localModels = localEngine?.models().orEmpty()
    }
    val importModelLauncher = rememberOpenDocumentLauncher { files ->
        val engine = localEngine
        if (files != null && engine != null) {
            scope.launch {
                importingModel = true
                importError = null
                try {
                    val name = files.firstOrNull()?.fileName?.substringBeforeLast('.')
                        ?.takeIf { it.isNotBlank() } ?: "imported-model"
                    val model = engine.importModel(name, files)
                    localModels = engine.models()
                    onSelectLocalModel(model.id)
                } catch (e: Exception) {
                    importError = e.message ?: "Import failed"
                } finally {
                    importingModel = false
                }
            }
        }
    }
    val lmEngines = koinInject<LocalLmEngines>()
    val lmEngine = remember(lmEngines) { lmEngines.all.firstOrNull() }
    var lmModels by remember { mutableStateOf<List<LocalModel>>(emptyList()) }
    var showLmModelSheet by remember { mutableStateOf(false) }
    var importingLm by remember { mutableStateOf(false) }
    var lmImportError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(lmEngine) {
        if (lmEngine?.isSupported() == true) lmModels = lmEngine.models()
    }
    val importLmLauncher = rememberOpenDocumentLauncher { files ->
        val engine = lmEngine
        if (files != null && engine != null) {
            scope.launch {
                importingLm = true
                lmImportError = null
                try {
                    val name = files.firstOrNull()?.fileName?.substringBeforeLast('.')
                        ?.takeIf { it.isNotBlank() } ?: "agent-model"
                    val model = engine.importModel(name, files)
                    lmModels = engine.models()
                    onSelectLmModel(model.id)
                } catch (e: Exception) {
                    lmImportError = e.message ?: "Import failed"
                } finally {
                    importingLm = false
                }
            }
        }
    }
    val languageSelectable = spokenLanguageSelectable(mode, null)
    val usesImportedModels = localEngine?.supportsModelImport == true
    val localModelReady = localModels.isNotEmpty()
    val platformDownloadStatus by platformSpeechRecognizer.downloadStatus.collectAsState()
    val platformModelAvailability by produceState(
        SpeechModelAvailability.Unsupported,
        spokenLanguage,
        platformDownloadStatus,
        platformSttAvailable,
    ) {
        value = if (platformSttAvailable) {
            withContext(Dispatchers.Default) { platformSpeechRecognizer.modelAvailability(spokenLanguage) }
        } else {
            SpeechModelAvailability.Unsupported
        }
    }
    val platformNeedsDownload = platformModelNeedsDownload(platformModelAvailability, platformDownloadStatus)

    SettingsRow(
        title = stringResource(Res.string.settings_speech_engine),
        subtitle = mode.speechEngineName(),
        onClick = { showEngineSheet = true },
    )
    SettingsRow(
        title = stringResource(Res.string.settings_speech_cloud_service),
        subtitle = when (cloudBackend) {
            CloudAsrBackend.Core -> stringResource(Res.string.settings_speech_cloud_core)
            is CloudAsrBackend.OpenAiCompatible ->
                cloudBackend.url.ifBlank { stringResource(Res.string.settings_speech_cloud_custom) }
        },
        onClick = { showCloudSheet = true },
    )
    if (cloudBackend is CloudAsrBackend.OpenAiCompatible) {
        SettingsRow(
            title = stringResource(Res.string.settings_speech_custom_endpoint),
            subtitle = cloudBackend.model,
            onClick = { showCustomEndpointDialog = true },
        )
    }
    SettingsRow(
        title = stringResource(Res.string.settings_speech_language),
        subtitle = spokenLanguageRowSubtitle(spokenLanguage, languageSelectable),
        enabled = languageSelectable,
        onClick = { showLanguageSheet = true },
    )
    if (localEngineAvailable && usesImportedModels) {
        SettingsRow(
            title = stringResource(Res.string.settings_speech_local_model),
            subtitle = importError
                ?: localModels.firstOrNull { it.id == localModelId }?.displayName
                ?: stringResource(Res.string.settings_speech_local_model_none),
            onClick = { showLocalModelSheet = true },
        )
    }
    if (lmEngine?.isSupported() == true) {
        SettingsRow(
            title = stringResource(Res.string.settings_speech_agent_model),
            subtitle = lmImportError
                ?: lmModels.firstOrNull { it.id == lmModelId }?.displayName
                ?: stringResource(Res.string.settings_speech_agent_model_none),
            onClick = { showLmModelSheet = true },
        )
    }
    if (mode == CactusSTTMode.PlatformOnly) {
        SettingsRow(
            title = stringResource(Res.string.settings_speech_model),
            subtitle = platformModelSubtitle(spokenLanguage, platformModelAvailability, platformDownloadStatus),
            enabled = platformNeedsDownload,
            onClick = onShowModelDownload,
        )
    }
    val uriHandler = LocalUriHandler.current
    if (cloudBackend == CloudAsrBackend.Core) {
        Text(
            stringResource(Res.string.settings_speech_wispr),
            fontSize = 12.sp,
            color = IndexTheme.colors.onSurfaceVariant,
            modifier = Modifier
                .clickable { uriHandler.openUrlSafely(WISPR_URL) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }

    if (showEngineSheet) {
        SpeechEngineSheet(
            current = mode,
            onDeviceSupported = onDeviceSupported,
            platformSttAvailable = platformSttAvailable,
            hasOfflineModels = localModelReady,
            platformModelNeedsDownload = platformNeedsDownload,
            signedIn = signedIn,
            usesImportedModels = usesImportedModels,
            cloudBackend = cloudBackend,
            onSelect = { selected, needsDownload ->
                showEngineSheet = false
                when {
                    selected == CactusSTTMode.PlatformOnly -> {
                        onSelectMode(selected)
                        if (needsDownload) onShowModelDownload()
                    }
                    needsDownload -> {
                        onSelectMode(selected)
                        onShowModelDownload()
                    }
                    else -> onSelectMode(selected)
                }
            },
            onDismiss = { showEngineSheet = false },
        )
    }
    if (showCloudSheet) {
        CloudServiceSheet(
            current = cloudBackend,
            onSelect = { selected ->
                showCloudSheet = false
                if (selected is CloudAsrBackend.OpenAiCompatible) {
                    showCustomEndpointDialog = true
                } else {
                    onSelectCloudBackend(selected)
                }
            },
            onDismiss = { showCloudSheet = false },
        )
    }
    if (showCustomEndpointDialog) {
        CustomCloudEndpointDialog(
            initial = cloudBackend as? CloudAsrBackend.OpenAiCompatible
                ?: CloudAsrBackend.OpenAiCompatible(),
            onSave = { updated ->
                onSelectCloudBackend(updated)
                showCustomEndpointDialog = false
            },
            onDismiss = { showCustomEndpointDialog = false },
        )
    }
    if (showLocalModelSheet) {
        LocalModelSheet(
            title = stringResource(Res.string.settings_speech_local_model),
            subtitle = stringResource(Res.string.settings_speech_local_model_sheet_subtitle),
            importLabel = stringResource(Res.string.settings_speech_local_model_import),
            importingLabel = stringResource(Res.string.settings_speech_local_model_importing),
            models = localModels,
            current = localModelId,
            importing = importingModel,
            onSelect = {
                onSelectLocalModel(it)
                showLocalModelSheet = false
            },
            onImport = { importModelLauncher(listOf("*/*")) },
            onDelete = { model ->
                scope.launch {
                    localEngine?.deleteModel(model.id)
                    localModels = localEngine?.models().orEmpty()
                    if (localModelId == model.id) onSelectLocalModel(null)
                }
            },
            onDismiss = { showLocalModelSheet = false },
        )
    }
    if (showLmModelSheet) {
        LocalModelSheet(
            title = stringResource(Res.string.settings_speech_agent_model),
            subtitle = stringResource(Res.string.settings_speech_agent_model_sheet_subtitle),
            importLabel = stringResource(Res.string.settings_speech_agent_model_import),
            importingLabel = stringResource(Res.string.settings_speech_agent_model_importing),
            models = lmModels,
            current = lmModelId,
            importing = importingLm,
            onSelect = {
                onSelectLmModel(it)
                showLmModelSheet = false
            },
            onImport = { importLmLauncher(listOf("*/*")) },
            onDelete = { model ->
                scope.launch {
                    lmEngine?.deleteModel(model.id)
                    lmModels = lmEngine?.models().orEmpty()
                    if (lmModelId == model.id) onSelectLmModel(null)
                }
            },
            onDismiss = { showLmModelSheet = false },
        )
    }
    if (showLanguageSheet) {
        SpokenLanguageSheet(
            current = spokenLanguage,
            onSelect = { language ->
                onSelectLanguage(language)
                showLanguageSheet = false
                if (mode == CactusSTTMode.PlatformOnly) {
                    scope.launch {
                        val availability = platformSpeechRecognizer.modelAvailability(language)
                        if (platformModelNeedsDownload(availability, platformDownloadStatus)) {
                            onShowModelDownload()
                        }
                    }
                }
            },
            onDismiss = { showLanguageSheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeechEngineSheet(
    current: CactusSTTMode,
    onDeviceSupported: Boolean,
    platformSttAvailable: Boolean,
    hasOfflineModels: Boolean,
    platformModelNeedsDownload: Boolean,
    signedIn: Boolean,
    usesImportedModels: Boolean,
    cloudBackend: CloudAsrBackend,
    onSelect: (CactusSTTMode, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndexTheme.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.sheetSurface) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
                Text(
                    stringResource(Res.string.settings_speech_engine),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    stringResource(Res.string.settings_speech_engine_sheet_subtitle),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            indexSpeechModes.filter {
                it != CactusSTTMode.PlatformOnly || platformSttAvailable
            }.forEach { mode ->
                val selected = mode == current
                val blocked = speechEngineBlockedReason(mode, onDeviceSupported)
                val needsDownload = speechEngineNeedsDownload(
                    mode = mode,
                    onDeviceSupported = onDeviceSupported,
                    hasOfflineModels = hasOfflineModels,
                    platformModelNeedsDownload = platformModelNeedsDownload,
                    usesImportedModels = usesImportedModels,
                )
                val reason = blocked?.let { stringResource(it) }
                    ?: stringResource(Res.string.settings_speech_sign_in_required)
                        .takeIf { !signedIn && mode.needsSignIn(cloudBackend) }
                val selectable = blocked == null || selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .selectedSheetRowBackground(selected)
                        .clickable(enabled = selectable) { onSelect(mode, needsDownload) }
                        .alpha(if (selectable) 1f else 0.38f)
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        when {
                            mode == CactusSTTMode.RemoteOnly -> Icons.Default.Cloud
                            mode == CactusSTTMode.LocalOnly ||
                                mode == CactusSTTMode.PlatformOnly -> Icons.Default.Smartphone
                            else -> Icons.Default.CloudSync
                        },
                        contentDescription = null,
                        tint = if (selected) colors.primary else colors.outline,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(mode.speechEngineName(), fontSize = 15.sp, color = colors.onSurface)
                        Text(
                            reason ?: mode.speechEngineDetail(),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (selected) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CloudServiceSheet(
    current: CloudAsrBackend,
    onSelect: (CloudAsrBackend) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndexTheme.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.sheetSurface) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
                Text(
                    stringResource(Res.string.settings_speech_cloud_service),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    stringResource(Res.string.settings_speech_cloud_sheet_subtitle),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            val options = listOf(
                Triple(
                    CloudAsrBackend.Core,
                    Res.string.settings_speech_cloud_core,
                    Res.string.settings_speech_cloud_core_detail,
                ),
                Triple(
                    CloudAsrBackend.OpenAiCompatible(),
                    Res.string.settings_speech_cloud_custom,
                    Res.string.settings_speech_cloud_custom_detail,
                ),
            )
            options.forEach { (backend, label, detail) ->
                val selected = when (backend) {
                    CloudAsrBackend.Core -> current == CloudAsrBackend.Core
                    is CloudAsrBackend.OpenAiCompatible -> current is CloudAsrBackend.OpenAiCompatible
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .selectedSheetRowBackground(selected)
                        .clickable {
                            onSelect(
                                if (backend is CloudAsrBackend.OpenAiCompatible) {
                                    (current as? CloudAsrBackend.OpenAiCompatible) ?: backend
                                } else {
                                    backend
                                }
                            )
                        }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        if (backend == CloudAsrBackend.Core) Icons.Default.Cloud else Icons.Default.CloudSync,
                        contentDescription = null,
                        tint = if (selected) colors.primary else colors.outline,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(label), fontSize = 15.sp, color = colors.onSurface)
                        Text(stringResource(detail), fontSize = 12.sp, color = colors.onSurfaceVariant)
                    }
                    if (selected) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomCloudEndpointDialog(
    initial: CloudAsrBackend.OpenAiCompatible,
    onSave: (CloudAsrBackend.OpenAiCompatible) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by remember { mutableStateOf(initial.url) }
    var apiKey by remember { mutableStateOf(initial.apiKey.orEmpty()) }
    var model by remember { mutableStateOf(initial.model) }
    M3Dialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_speech_custom_title)) },
        buttons = {
            TextButton(onClick = onDismiss) { Text(stringResource(UtilRes.string.cancel)) }
            TextButton(
                enabled = url.isNotBlank(),
                onClick = {
                    onSave(
                        CloudAsrBackend.OpenAiCompatible(
                            url = url.trim(),
                            apiKey = apiKey.trim().ifBlank { null },
                            model = model.trim().ifBlank { "whisper-1" },
                        )
                    )
                },
            ) { Text(stringResource(UtilRes.string.save)) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(Res.string.settings_speech_custom_url)) },
                placeholder = { Text(stringResource(Res.string.settings_speech_custom_url_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text(stringResource(Res.string.settings_speech_custom_api_key)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text(stringResource(Res.string.settings_speech_custom_model)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalModelSheet(
    title: String,
    subtitle: String,
    importLabel: String,
    importingLabel: String,
    models: List<LocalModel>,
    current: String?,
    importing: Boolean,
    onSelect: (String) -> Unit,
    onImport: () -> Unit,
    onDelete: (LocalModel) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndexTheme.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.sheetSurface) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
                Text(
                    title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            models.forEach { model ->
                val selected = model.id == current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .selectedSheetRowBackground(selected)
                        .clickable { onSelect(model.id) }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.displayName, fontSize = 15.sp, color = colors.onSurface)
                        Text(
                            stringResource(Res.string.settings_speech_local_model_size, (model.sizeBytes / (1024 * 1024)).toInt()),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (selected) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = { onDelete(model) }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(
                                Res.string.settings_speech_local_model_delete,
                                model.displayName,
                            ),
                            tint = colors.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .clickable(enabled = !importing, onClick = onImport)
                    .alpha(if (importing) 0.5f else 1f)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (importing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary,
                    )
                } else {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    if (importing) importingLabel else importLabel,
                    fontSize = 15.sp,
                    color = colors.primary,
                )
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpokenLanguageSheet(
    current: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndexTheme.colors
    var query by remember { mutableStateOf("") }
    val matches = remember(query) {
        SpokenLanguageOptions.filter { it.second.contains(query, ignoreCase = true) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.sheetSurface) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
                Text(
                    stringResource(Res.string.settings_speech_language),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    stringResource(Res.string.settings_speech_language_sheet_subtitle),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(Res.string.settings_speech_search_languages)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp).padding(top = 8.dp)) {
                item {
                    SpokenLanguageRow(
                        label = stringResource(UtilRes.string.automatic),
                        selected = current == null,
                        onClick = { onSelect(null) },
                    )
                }
                items(matches) { (code, label) ->
                    SpokenLanguageRow(
                        label = label,
                        selected = current == code,
                        onClick = { onSelect(code) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SpokenLanguageRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = IndexTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .selectedSheetRowBackground(selected)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, color = colors.onSurface, modifier = Modifier.weight(1f))
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

