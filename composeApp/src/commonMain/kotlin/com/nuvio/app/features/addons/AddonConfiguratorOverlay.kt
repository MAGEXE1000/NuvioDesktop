package com.nuvio.app.features.addons

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInfoBadge
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioConsumePointerEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AddonConfiguratorSession(
    val url: String,
    val manifestUrl: String? = null,
    val existingManifest: AddonManifest? = null,
    val addonName: String,
    val logoUrl: String? = null,
    val isReconfiguring: Boolean = false,
    val replacingManifestUrl: String? = null,
    val onInstallUrlCaptured: (String) -> Unit = {},
    val onApplyManifestUrl: (suspend (String) -> AddAddonResult)? = null,
    val onTrackingConsentRequired: (AddonManifest) -> Unit = {},
)

internal object AddonConfiguratorHostState {
    private val _session = MutableStateFlow<AddonConfiguratorSession?>(null)
    val session: StateFlow<AddonConfiguratorSession?> = _session.asStateFlow()

    fun open(session: AddonConfiguratorSession) {
        _session.value = session
    }

    fun dismiss() {
        _session.value = null
    }

    /**
     * Dismisses an open configurator session when an external `stremio://` / `nuvio://`
     * deep-link install completes for the same addon host.
     */
    fun onExternalAddonInstalled(installedManifestUrl: String) {
        val active = _session.value ?: return
        val installedHost = extractHostLabel(installedManifestUrl).lowercase()
        if (installedHost.isBlank()) return
        val activeHost = extractHostLabel(active.manifestUrl ?: active.url).lowercase()
        val configureHost = extractHostLabel(active.url).lowercase()
        if (installedHost == activeHost || installedHost == configureHost) {
            _session.value = null
        }
    }
}

private data class ResolvedConfiguratorState(
    val badgeLabel: String,
    val sectionTitle: String,
    val sectionSubtitle: String,
    val fields: List<AddonConfigField> = emptyList(),
    val encoding: AddonConfigEncoding = AddonConfigEncoding.StremioJsonPath,
    val decoded: DecodedAddonConfig,
    val isTorrentioPreset: Boolean = false,
    val isOfficialManifestConfig: Boolean = false,
    val directInstallLinks: List<AddonDirectInstallLink> = emptyList(),
    val isCloudflareChallenge: Boolean = false,
    val isSpaShell: Boolean = false,
    val fetchNote: String? = null,
)

private val CONFIGURE_HTML_HEADERS = mapOf(
    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36",
    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
)

@Composable
internal fun AddonConfiguratorOverlayHost(
    modifier: Modifier = Modifier,
) {
    val activeSession by AddonConfiguratorHostState.session.collectAsStateWithLifecycle()
    val session = activeSession ?: return

    key(session.url, session.manifestUrl) {
        AddonConfiguratorOverlayScreen(
            session = session,
            onDismiss = { AddonConfiguratorHostState.dismiss() },
            modifier = modifier,
        )
    }
}

@Composable
private fun AddonConfiguratorOverlayScreen(
    session: AddonConfiguratorSession,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val scrollState = rememberScrollState()
    val embeddedWebViewSupported = remember { isEmbeddedAddonConfiguratorSupported() }
    val webController = remember(session.url) { EmbeddedAddonWebViewController() }

    val initialSourceUrl = remember(session.manifestUrl, session.url) {
        session.manifestUrl?.takeIf { it.isNotBlank() } ?: session.url
    }
    val initialDecoded = remember(initialSourceUrl) {
        decodeAddonConfigFromUrl(initialSourceUrl)
    }
    val initialState = remember(session, initialDecoded) {
        buildInstantInitialConfiguratorState(session, initialDecoded)
    }

    var resolvedState by remember(session) { mutableStateOf(initialState) }
    var isLoading by remember(session) { mutableStateOf(!initialState.isOfficialManifestConfig) }
    var reloadNonce by remember(session) { mutableIntStateOf(0) }
    val useEmbeddedWebView = embeddedWebViewSupported
    var webCanGoBack by remember(session.url) { mutableStateOf(false) }
    var currentUrl by remember(session.url) { mutableStateOf(session.url) }

    val fieldValues = remember(session) {
        mutableStateMapOf<String, String>().apply {
            if (initialState.fields.isNotEmpty()) {
                putAll(
                    buildInitialConfigValues(
                        fields = initialState.fields,
                        decoded = initialState.decoded,
                        isTorrentioPreset = initialState.isTorrentioPreset,
                    ),
                )
            }
        }
    }
    var userEditedAnyField by remember(session) { mutableStateOf(false) }
    var fieldErrors by remember(session) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var isSaving by remember(session) { mutableStateOf(false) }
    var applyError by remember(session) { mutableStateOf<String?>(null) }

    var pastedUrl by remember(session) { mutableStateOf("") }
    var pasteUrlError by remember(session) { mutableStateOf<String?>(null) }
    var openedExternalBrowser by remember(session) { mutableStateOf(false) }

    val initialClipboardSnapshot = remember(session) {
        runCatching { clipboardManager.getText()?.text?.trim().orEmpty() }.getOrDefault("")
    }
    var detectedClipboardUrl by remember(session) { mutableStateOf<String?>(null) }
    var dismissedClipboardUrl by remember(session) { mutableStateOf<String?>(null) }

    LaunchedEffect(session.url) {
        runCatching { focusRequester.requestFocus() }
    }

    // Background manifest.config + /configure HTML inspection (never blocks AWT EDT).
    LaunchedEffect(session, reloadNonce) {
        if (reloadNonce == 0 && initialState.isOfficialManifestConfig) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        val fetched = withContext(Dispatchers.Default) {
            resolveConfiguratorStateInBackground(
                session = session,
                initialDecoded = initialDecoded,
            )
        }
        resolvedState = fetched
        if (fetched.fields.isNotEmpty() && (!userEditedAnyField || reloadNonce > 0)) {
            fieldValues.clear()
            fieldValues.putAll(
                buildInitialConfigValues(
                    fields = fetched.fields,
                    decoded = fetched.decoded,
                    isTorrentioPreset = fetched.isTorrentioPreset,
                ),
            )
            fieldErrors = emptyMap()
        }
        isLoading = false
    }

    // Live clipboard detection while the configurator overlay is open.
    LaunchedEffect(session, dismissedClipboardUrl) {
        val targetHost = extractHostLabel(session.manifestUrl ?: session.url).lowercase()
        val configureHost = extractHostLabel(session.url).lowercase()
        while (isActive) {
            val rawClip = runCatching { clipboardManager.getText()?.text?.trim().orEmpty() }.getOrDefault("")
            val candidate = extractInstallableAddonManifestUrl(rawClip)
            val isSameAsInstalled = candidate != null &&
                session.manifestUrl != null &&
                canonicalMarketplaceUrlKey(candidate) == canonicalMarketplaceUrlKey(session.manifestUrl)
            val candidateHost = candidate?.let { extractHostLabel(it).lowercase() }.orEmpty()
            val matchesThisAddon = candidateHost.isNotBlank() &&
                (candidateHost == targetHost || candidateHost == configureHost)
            val changedAfterOpen = rawClip.isNotBlank() && rawClip != initialClipboardSnapshot

            detectedClipboardUrl = if (
                candidate != null &&
                !isSameAsInstalled &&
                candidate != dismissedClipboardUrl &&
                (matchesThisAddon || changedAfterOpen)
            ) {
                candidate
            } else {
                null
            }
            delay(1_200L)
        }
    }

    val hostLabel = remember(currentUrl) { extractHostLabel(currentUrl) }
    val generatedManifestUrl = remember(resolvedState, fieldValues.toMap()) {
        if (resolvedState.fields.isEmpty()) {
            null
        } else {
            encodeAddonConfigToManifestUrl(
                baseUrl = resolvedState.decoded.baseUrl,
                encoding = resolvedState.encoding,
                fields = resolvedState.fields,
                values = fieldValues.toMap(),
                existingDecoded = resolvedState.decoded,
                isTorrentioPreset = resolvedState.isTorrentioPreset,
            )
        }
    }

    fun applyManifestUrl(rawManifestUrl: String) {
        if (isSaving) return
        val normalized = normalizeStremioInstallUrl(rawManifestUrl)
        if (normalized == null) {
            applyError = "Invalid addon manifest URL. Expected https://.../manifest.json or stremio://..."
            return
        }
        val suspendHandler = session.onApplyManifestUrl
        if (suspendHandler == null) {
            onDismiss()
            session.onInstallUrlCaptured(normalized)
            return
        }
        isSaving = true
        applyError = null
        coroutineScope.launch {
            when (val result = suspendHandler(normalized)) {
                is AddAddonResult.Success -> {
                    isSaving = false
                    onDismiss()
                    val msg = if (result.updated) {
                        "Updated ${result.manifest.name} configuration"
                    } else {
                        "Installed ${result.manifest.name}"
                    }
                    NuvioToastController.show(msg)
                }

                is AddAddonResult.TrackingConsentRequired -> {
                    isSaving = false
                    onDismiss()
                    session.onTrackingConsentRequired(result.manifest)
                }

                is AddAddonResult.Error -> {
                    isSaving = false
                    applyError = result.message
                }
            }
        }
    }

    fun openExternalBrowser() {
        val safeUrl = currentUrl.ifBlank { session.url }.encodeUnsafeHttpUrlCharacters()
        val opened = runCatching {
            uriHandler.openUri(safeUrl)
            true
        }.getOrDefault(false)
        if (opened) {
            openedExternalBrowser = true
            NuvioToastController.show("Opened in browser — click Install or copy the manifest URL to apply")
        } else {
            NuvioToastController.show("Could not launch external browser — copy the URL or configure below")
        }
    }

    val tokens = MaterialTheme.nuvio

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0A0B0F))
            .nuvioConsumePointerEvents()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    if (!isSaving) onDismiss()
                    true
                } else {
                    false
                }
            },
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .background(Color(0xFF111319))
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                onClick = { if (!isSaving) onDismiss() },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to Addons",
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Back to Addons",
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1B1E28)),
                contentAlignment = Alignment.Center,
            ) {
                val logo = session.logoUrl?.takeIf { it.isNotBlank() }
                if (logo != null) {
                    NuvioAsyncImage(
                        model = logo,
                        contentDescription = session.addonName,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Extension,
                        contentDescription = null,
                        tint = Color(0xFF71BDE8),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = session.addonName.ifBlank { "Addon Configurator" },
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NuvioInfoBadge(
                        text = if (useEmbeddedWebView) "In-App WebView" else resolvedState.badgeLabel,
                    )
                }
                if (hostLabel.isNotBlank()) {
                    Text(
                        text = hostLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (useEmbeddedWebView && webCanGoBack) {
                NuvioIconActionButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Page Back",
                    tint = tokens.colors.textPrimary,
                    onClick = { webController.goBack() },
                )
            }

            NuvioIconActionButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "Reload",
                tint = tokens.colors.textPrimary,
                onClick = {
                    if (useEmbeddedWebView) {
                        webController.reload()
                    } else {
                        reloadNonce += 1
                    }
                },
            )

            OutlinedButton(
                onClick = ::openExternalBrowser,
                shape = tokens.shapes.button,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "Open in Browser")
            }

            NuvioIconActionButton(
                icon = Icons.Rounded.Clear,
                contentDescription = "Close Configurator",
                tint = tokens.colors.textMuted,
                onClick = { if (!isSaving) onDismiss() },
            )
        }

        if (isLoading || isSaving) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = tokens.colors.accent,
                trackColor = Color(0xFF191B23),
            )
        } else {
            HorizontalDivider(
                thickness = 1.dp,
                color = Color.White.copy(alpha = 0.08f),
            )
        }

        if (useEmbeddedWebView) {
            EmbeddedAddonWebView(
                url = session.url,
                controller = webController,
                onInstallUrlCaptured = { capturedUrl ->
                    applyManifestUrl(capturedUrl)
                },
                onNavigationStateChanged = { loading, backEnabled, navUrl ->
                    isLoading = loading
                    webCanGoBack = backEnabled
                    if (navUrl.isNotBlank()) {
                        currentUrl = navUrl
                    }
                },
                onClosed = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 780.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Live Clipboard Capture Banner
                    detectedClipboardUrl?.let { clipUrl ->
                        ConfiguratorGlassCard(
                            borderColor = tokens.colors.accent.copy(alpha = 0.55f),
                            containerColor = Color(0xFF121A24),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = tokens.colors.accent,
                                    modifier = Modifier.size(22.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = "Configured Addon Link Detected in Clipboard",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = tokens.colors.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = clipUrl,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        dismissedClipboardUrl = clipUrl
                                        detectedClipboardUrl = null
                                    },
                                    enabled = !isSaving,
                                    shape = tokens.shapes.button,
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text("Dismiss")
                                }
                                Button(
                                    onClick = { applyManifestUrl(clipUrl) },
                                    enabled = !isSaving,
                                    shape = tokens.shapes.button,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.colors.accent,
                                        contentColor = tokens.colors.onAccent,
                                    ),
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text(if (session.isReconfiguring) "Apply Update" else "Install")
                                }
                            }
                        }
                    }

                    // Inline Apply / Server Error Banner
                    applyError?.let { errorText ->
                        ConfiguratorGlassCard(
                            borderColor = Color(0xFFE05263).copy(alpha = 0.55f),
                            containerColor = Color(0xFF231318),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Could not apply addon configuration",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color(0xFFFFB3BC),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = errorText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFF3CED3),
                                    )
                                }
                                NuvioIconActionButton(
                                    icon = Icons.Rounded.Clear,
                                    contentDescription = "Dismiss error",
                                    tint = Color(0xFFFFB3BC),
                                    onClick = { applyError = null },
                                )
                            }
                        }
                    }

                    // Tier 1 / Tier 2 Native Compose Configuration Form
                    if (resolvedState.fields.isNotEmpty()) {
                        ConfiguratorGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(tokens.colors.accent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = null,
                                        tint = tokens.colors.accent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = resolvedState.sectionTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = tokens.colors.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = resolvedState.sectionSubtitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = tokens.colors.textMuted,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        val defaults = buildInitialConfigValues(
                                            fields = resolvedState.fields,
                                            decoded = null,
                                            isTorrentioPreset = resolvedState.isTorrentioPreset,
                                        )
                                        fieldValues.clear()
                                        fieldValues.putAll(defaults)
                                        fieldErrors = emptyMap()
                                        userEditedAnyField = true
                                    },
                                    enabled = !isSaving,
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text("Reset Defaults")
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = Color.White.copy(alpha = 0.08f),
                            )

                            resolvedState.fields.forEach { field ->
                                NativeConfigFieldRow(
                                    field = field,
                                    value = fieldValues[field.key].orEmpty(),
                                    errorText = fieldErrors[field.key],
                                    enabled = !isSaving,
                                    onValueChange = { updated ->
                                        fieldValues[field.key] = updated
                                        userEditedAnyField = true
                                        if (field.key in fieldErrors) {
                                            fieldErrors = fieldErrors - field.key
                                        }
                                        applyError = null
                                    },
                                    onPasteFromClipboard = {
                                        val clip = clipboardManager.getText()?.text?.trim().orEmpty()
                                        if (clip.isNotEmpty()) {
                                            fieldValues[field.key] = clip
                                            userEditedAnyField = true
                                            fieldErrors = fieldErrors - field.key
                                            applyError = null
                                        } else {
                                            NuvioToastController.show("Clipboard is empty")
                                        }
                                    },
                                )
                            }

                            generatedManifestUrl?.let { previewUrl ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFF0B0D13),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = "Generated Manifest URL",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.colors.textMuted,
                                            )
                                            Text(
                                                text = previewUrl,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                ),
                                                color = Color(0xFFB7C3D6),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        NuvioIconActionButton(
                                            icon = Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy generated manifest URL",
                                            tint = tokens.colors.textMuted,
                                            onClick = {
                                                clipboardManager.setText(AnnotatedString(previewUrl))
                                                NuvioToastController.show("Copied manifest URL")
                                            },
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = {
                                        val validation = validateAddonConfig(
                                            fields = resolvedState.fields,
                                            values = fieldValues.toMap(),
                                        )
                                        fieldErrors = validation
                                        if (validation.isEmpty() && generatedManifestUrl != null) {
                                            applyManifestUrl(generatedManifestUrl)
                                        }
                                    },
                                    enabled = !isSaving && generatedManifestUrl != null,
                                    shape = tokens.shapes.button,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.colors.accent,
                                        contentColor = tokens.colors.onAccent,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    if (isSaving) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = tokens.colors.onAccent,
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = "Verifying & Saving…",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    } else {
                                        Text(
                                            text = if (session.isReconfiguring) {
                                                "Save & Update Addon"
                                            } else {
                                                "Save & Install Addon"
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                if (!resolvedState.isOfficialManifestConfig) {
                                    OutlinedButton(
                                        onClick = ::openExternalBrowser,
                                        enabled = !isSaving,
                                        shape = tokens.shapes.button,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Full Web Page")
                                    }
                                }
                            }
                        }
                    } else {
                        // Web Companion Card (for SPAs / Cloudflare-protected configurators)
                        ConfiguratorGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(tokens.colors.accent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        tint = tokens.colors.accent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = if (isLoading) {
                                            "Inspecting Addon Configuration…"
                                        } else {
                                            resolvedState.sectionTitle
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                        color = tokens.colors.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = if (isLoading) {
                                            "Checking manifest schema and configuration fields…"
                                        } else {
                                            resolvedState.sectionSubtitle
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = tokens.colors.textMuted,
                                    )
                                }
                            }

                            resolvedState.fetchNote?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFD6A85A),
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF0E1017),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CompanionStepRow(
                                        step = "1",
                                        text = "Open the addon's web configurator in your browser.",
                                    )
                                    CompanionStepRow(
                                        step = "2",
                                        text = "Choose your Debrid, language, or catalog options and click Install (stremio://) or Copy Manifest URL.",
                                    )
                                    CompanionStepRow(
                                        step = "3",
                                        text = "Nuvio automatically captures the link — or paste it in the quick-bar below.",
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = ::openExternalBrowser,
                                    enabled = !isSaving,
                                    shape = tokens.shapes.button,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.colors.accent,
                                        contentColor = tokens.colors.onAccent,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Open Web Configurator in Browser",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }

                            if (openedExternalBrowser) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(tokens.colors.accent.copy(alpha = 0.10f))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = tokens.colors.accent,
                                    )
                                    Text(
                                        text = "Listening for stremio:// install link or copied manifest URL…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.colors.textPrimary,
                                    )
                                }
                            }
                        }
                    }

                    // Direct Preset Install Links discovered from /configure HTML
                    if (resolvedState.directInstallLinks.isNotEmpty()) {
                        ConfiguratorGlassCard {
                            Text(
                                text = "Quick Install Presets Found on Addon Page",
                                style = MaterialTheme.typography.titleMedium,
                                color = tokens.colors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            resolvedState.directInstallLinks.take(6).forEach { link ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF0E1017))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = link.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = tokens.colors.textPrimary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = link.manifestUrl,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { applyManifestUrl(link.manifestUrl) },
                                        enabled = !isSaving,
                                        shape = tokens.shapes.button,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Text("Install")
                                    }
                                }
                            }
                        }
                    }

                    // Always-Available "Paste Configured Manifest URL" Quick-Bar
                    ConfiguratorGlassCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                                tint = tokens.colors.accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Paste Configured Manifest URL",
                                style = MaterialTheme.typography.titleMedium,
                                color = tokens.colors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "Already configured in a browser? Paste an https://.../manifest.json, stremio://, or web.stremio.com install link to apply immediately.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                NuvioInputField(
                                    value = pastedUrl,
                                    onValueChange = {
                                        pastedUrl = it
                                        pasteUrlError = null
                                    },
                                    placeholder = "stremio://... or https://.../manifest.json",
                                    trailingContent = {
                                        if (pastedUrl.isBlank()) {
                                            IconButton(
                                                onClick = {
                                                    val clip = clipboardManager.getText()?.text?.trim().orEmpty()
                                                    if (clip.isNotEmpty()) {
                                                        pastedUrl = clip
                                                        pasteUrlError = null
                                                    } else {
                                                        NuvioToastController.show("Clipboard is empty")
                                                    }
                                                },
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ContentPaste,
                                                    contentDescription = "Paste from clipboard",
                                                    tint = tokens.colors.accent,
                                                )
                                            }
                                        } else {
                                            IconButton(
                                                onClick = {
                                                    pastedUrl = ""
                                                    pasteUrlError = null
                                                },
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Clear,
                                                    contentDescription = "Clear URL",
                                                    tint = tokens.colors.textMuted,
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                            Button(
                                onClick = {
                                    val normalized = normalizeStremioInstallUrl(pastedUrl)
                                    if (normalized == null) {
                                        pasteUrlError = "Enter a valid manifest.json or stremio:// link."
                                    } else {
                                        pasteUrlError = null
                                        applyManifestUrl(normalized)
                                    }
                                },
                                enabled = !isSaving && pastedUrl.isNotBlank(),
                                shape = tokens.shapes.button,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = tokens.colors.accent,
                                    contentColor = tokens.colors.onAccent,
                                ),
                                modifier = Modifier
                                    .height(54.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Text(
                                    text = if (session.isReconfiguring) "Apply" else "Install",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        pasteUrlError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ConfiguratorGlassCard(
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0xFF13151D),
    borderColor: Color = Color.White.copy(alpha = 0.08f),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
private fun CompanionStepRow(
    step: String,
    text: String,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(tokens.colors.accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = step,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.colors.accent,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textPrimary,
        )
    }
}

@Composable
private fun NativeConfigFieldRow(
    field: AddonConfigField,
    value: String,
    errorText: String?,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (field.type) {
            AddonConfigFieldType.Checkbox -> {
                val checked = isTruthyConfigValue(value)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF181B25))
                        .clickable(enabled = enabled) {
                            onValueChange(if (checked) "false" else "true")
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .pointerHoverIcon(PointerIcon.Hand),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        FieldTitleLabel(title = field.title, required = field.required)
                        field.description?.let { desc ->
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                            )
                        }
                    }
                    Switch(
                        checked = checked,
                        onCheckedChange = { next ->
                            if (enabled) onValueChange(if (next) "true" else "false")
                        },
                        enabled = enabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = tokens.colors.onAccent,
                            checkedTrackColor = tokens.colors.accent,
                            uncheckedThumbColor = tokens.colors.textMuted,
                            uncheckedTrackColor = Color(0xFF282C3A),
                        ),
                    )
                }
            }

            AddonConfigFieldType.Select -> {
                FieldTitleLabel(title = field.title, required = field.required)
                val dropdownOptions = remember(field.options, value) {
                    val base = field.options.map { NuvioDropdownOption(key = it.value, label = it.label) }
                    if (value.isNotEmpty() && base.none { it.key == value }) {
                        base + NuvioDropdownOption(key = value, label = value)
                    } else {
                        base
                    }
                }
                val selectedLabel = dropdownOptions.firstOrNull { it.key == value }?.label
                    ?: value.ifBlank { field.placeholder ?: "Select an option" }
                NuvioDropdownChip(
                    title = field.title,
                    label = selectedLabel,
                    selectedKey = value,
                    options = dropdownOptions,
                    enabled = enabled && dropdownOptions.isNotEmpty(),
                    onSelected = { option -> onValueChange(option.key) },
                    fillWidth = true,
                )
                field.description?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
            }

            AddonConfigFieldType.Password -> {
                var revealSecret by remember(field.key) { mutableStateOf(false) }
                FieldTitleLabel(title = field.title, required = field.required)
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    isError = errorText != null,
                    visualTransformation = if (revealSecret) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    placeholder = {
                        Text(
                            text = field.placeholder ?: "Enter ${field.title.lowercase()}",
                            color = tokens.colors.textMuted,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = tokens.colors.textPrimary),
                    shape = tokens.shapes.compactCard,
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (value.isBlank()) {
                                IconButton(onClick = onPasteFromClipboard, enabled = enabled) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentPaste,
                                        contentDescription = "Paste",
                                        tint = tokens.colors.accent,
                                    )
                                }
                            } else {
                                IconButton(onClick = { revealSecret = !revealSecret }) {
                                    Icon(
                                        imageVector = if (revealSecret) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (revealSecret) "Hide" else "Show",
                                        tint = tokens.colors.textMuted,
                                    )
                                }
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tokens.colors.borderFocus,
                        unfocusedBorderColor = tokens.colors.borderDefault,
                        focusedContainerColor = tokens.colors.surfaceCard,
                        unfocusedContainerColor = tokens.colors.surfaceCard,
                        cursorColor = tokens.colors.accent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                field.description?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
            }

            AddonConfigFieldType.Number -> {
                FieldTitleLabel(title = field.title, required = field.required)
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    isError = errorText != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = {
                        Text(
                            text = field.placeholder ?: "Enter number",
                            color = tokens.colors.textMuted,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = tokens.colors.textPrimary),
                    shape = tokens.shapes.compactCard,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tokens.colors.borderFocus,
                        unfocusedBorderColor = tokens.colors.borderDefault,
                        focusedContainerColor = tokens.colors.surfaceCard,
                        unfocusedContainerColor = tokens.colors.surfaceCard,
                        cursorColor = tokens.colors.accent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                field.description?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
            }

            AddonConfigFieldType.Text -> {
                FieldTitleLabel(title = field.title, required = field.required)
                NuvioInputField(
                    value = value,
                    onValueChange = { if (enabled) onValueChange(it) },
                    placeholder = field.placeholder ?: "Enter ${field.title.lowercase()}",
                    trailingContent = if (value.isBlank()) {
                        {
                            IconButton(onClick = onPasteFromClipboard, enabled = enabled) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = "Paste",
                                    tint = tokens.colors.textMuted,
                                )
                            }
                        }
                    } else {
                        null
                    },
                )
                field.description?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
            }
        }

        errorText?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun FieldTitleLabel(
    title: String,
    required: Boolean,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.nuvio.colors.textPrimary,
            fontWeight = FontWeight.Medium,
        )
        if (required) {
            Text(
                text = "*",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.nuvio.colors.accent,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun buildInstantInitialConfiguratorState(
    session: AddonConfiguratorSession,
    decoded: DecodedAddonConfig,
): ResolvedConfiguratorState {
    val existingConfig = session.existingManifest?.config.orEmpty()
    if (existingConfig.isNotEmpty()) {
        return ResolvedConfiguratorState(
            badgeLabel = "Native Configurator",
            sectionTitle = "Official Addon Configuration",
            sectionSubtitle = if (session.isReconfiguring) {
                "Your current settings are pre-filled below. Save to update this addon in place."
            } else {
                "Configure options directly in Nuvio and install in one click."
            },
            fields = existingConfig,
            encoding = if (decoded.hasConfigSegment) decoded.encoding else AddonConfigEncoding.StremioJsonPath,
            decoded = decoded,
            isOfficialManifestConfig = true,
        )
    }

    val preset = resolveBuiltInAddonConfigPreset(
        addonId = session.existingManifest?.id,
        url = session.manifestUrl ?: session.url,
    )
    if (preset != null) {
        return ResolvedConfiguratorState(
            badgeLabel = "Built-In Config",
            sectionTitle = preset.title,
            sectionSubtitle = preset.subtitle,
            fields = preset.fields,
            encoding = preset.encoding,
            decoded = decoded,
            isTorrentioPreset = preset.isTorrentio,
            isOfficialManifestConfig = false,
        )
    }

    val decodedFields = buildEditableFieldsFromDecodedConfig(decoded)
    if (decodedFields.isNotEmpty()) {
        return ResolvedConfiguratorState(
            badgeLabel = "URL Parameters",
            sectionTitle = "Current Configuration Parameters",
            sectionSubtitle = "Decoded from your installed addon URL. Edit values below or open the web page for full options.",
            fields = decodedFields,
            encoding = decoded.encoding,
            decoded = decoded,
        )
    }

    return ResolvedConfiguratorState(
        badgeLabel = "In-App Configurator",
        sectionTitle = "Custom Web Configurator",
        sectionSubtitle = "This addon uses a custom web configurator. Open it in your browser or paste a configured manifest URL below.",
        decoded = decoded,
    )
}

private suspend fun resolveConfiguratorStateInBackground(
    session: AddonConfiguratorSession,
    initialDecoded: DecodedAddonConfig,
): ResolvedConfiguratorState {
    val candidateManifestUrls = buildList {
        session.manifestUrl?.takeIf { it.isNotBlank() }?.let { add(normalizeManifestUrl(it)) }
        val rootManifest = "${initialDecoded.baseUrl}/manifest.json".encodeUnsafeHttpUrlCharacters()
        if (none { it.equals(rootManifest, ignoreCase = true) }) {
            add(rootManifest)
        }
        val fromConfigure = runCatching { normalizeManifestUrl(session.url) }.getOrNull()
        if (fromConfigure != null && none { it.equals(fromConfigure, ignoreCase = true) }) {
            add(fromConfigure)
        }
    }

    var fetchedManifest: AddonManifest? = session.existingManifest
    for (candidateUrl in candidateManifestUrls) {
        if (fetchedManifest?.config?.isNotEmpty() == true) break
        val parsed = runCatching {
            val payload = fetchAddonResponseText(candidateUrl, forceRefresh = false)
            AddonManifestParser.parse(candidateUrl, payload)
        }.getOrNull()
        if (parsed != null) {
            if (parsed.config.isNotEmpty()) {
                fetchedManifest = parsed
                break
            }
            if (fetchedManifest == null) {
                fetchedManifest = parsed
            }
        }
    }

    // Tier 1: Official Stremio manifest.config array
    val manifestConfig = fetchedManifest?.config.orEmpty()
    if (manifestConfig.isNotEmpty()) {
        return ResolvedConfiguratorState(
            badgeLabel = "Native Configurator",
            sectionTitle = "Official Addon Configuration",
            sectionSubtitle = if (session.isReconfiguring) {
                "Your current settings are pre-filled below. Save to update this addon in place."
            } else {
                "Configure options directly in Nuvio and install in one click."
            },
            fields = manifestConfig,
            encoding = if (initialDecoded.hasConfigSegment) initialDecoded.encoding else AddonConfigEncoding.StremioJsonPath,
            decoded = initialDecoded,
            isOfficialManifestConfig = true,
        )
    }

    // Tier 1.5: Built-in native preset for top custom addons (Torrentio, TMDB)
    val preset = resolveBuiltInAddonConfigPreset(
        addonId = fetchedManifest?.id ?: session.existingManifest?.id,
        url = session.manifestUrl ?: session.url,
    )
    if (preset != null) {
        return ResolvedConfiguratorState(
            badgeLabel = "Built-In Config",
            sectionTitle = preset.title,
            sectionSubtitle = preset.subtitle,
            fields = preset.fields,
            encoding = preset.encoding,
            decoded = initialDecoded,
            isTorrentioPreset = preset.isTorrentio,
        )
    }

    // Tier 2: Inspect the addon's /configure HTML page for static forms & direct install links
    val htmlResult = runCatching {
        val response = httpRequestRaw(
            method = "GET",
            url = session.url.encodeUnsafeHttpUrlCharacters(),
            headers = CONFIGURE_HTML_HEADERS,
            body = "",
            followRedirects = true,
            maxResponseBodyBytes = 512 * 1024,
        )
        if (response.status in 200..299) {
            parseAddonConfigureHtml(response.url.ifBlank { session.url }, response.body)
        } else {
            ParsedConfigurePage()
        }
    }.getOrNull() ?: ParsedConfigurePage()

    val effectiveEncoding = htmlResult.detectedEncoding
        ?: if (initialDecoded.hasConfigSegment) initialDecoded.encoding else null
    if (!htmlResult.isCloudflareChallenge && htmlResult.fields.isNotEmpty() && effectiveEncoding != null) {
        return ResolvedConfiguratorState(
            badgeLabel = "Parsed Form",
            sectionTitle = htmlResult.pageTitle?.takeIf { it.isNotBlank() } ?: "Addon Configuration",
            sectionSubtitle = "Detected configuration form from this addon's page. Review options and click Save to verify and apply.",
            fields = htmlResult.fields,
            encoding = effectiveEncoding,
            decoded = initialDecoded,
            directInstallLinks = htmlResult.directInstallLinks,
        )
    }

    // Tier 2 fallback: Editable decoded parameters from an already-configured installed addon URL
    val decodedFields = buildEditableFieldsFromDecodedConfig(initialDecoded)
    if (decodedFields.isNotEmpty()) {
        return ResolvedConfiguratorState(
            badgeLabel = "URL Parameters",
            sectionTitle = "Current Configuration Parameters",
            sectionSubtitle = "Decoded from your installed addon URL. Edit values below or open the full web configurator in your browser.",
            fields = decodedFields,
            encoding = initialDecoded.encoding,
            decoded = initialDecoded,
            directInstallLinks = htmlResult.directInstallLinks,
            isCloudflareChallenge = htmlResult.isCloudflareChallenge,
            isSpaShell = htmlResult.isSpaShell,
        )
    }

    val companionSubtitle = when {
        htmlResult.isCloudflareChallenge ->
            "This addon's configurator uses Cloudflare verification. Open it in your browser, then click Install or copy the manifest link."
        htmlResult.isSpaShell ->
            "This addon uses an interactive JavaScript web configurator. Open it in your browser, then click Install or copy the manifest link."
        else ->
            "Open this addon's web configurator in your browser, then click Install or copy the manifest link to apply automatically."
    }

    return ResolvedConfiguratorState(
        badgeLabel = "Web Companion",
        sectionTitle = "Configure ${session.addonName.ifBlank { "Addon" }}",
        sectionSubtitle = companionSubtitle,
        decoded = initialDecoded,
        directInstallLinks = htmlResult.directInstallLinks,
        isCloudflareChallenge = htmlResult.isCloudflareChallenge,
        isSpaShell = htmlResult.isSpaShell,
    )
}

internal fun extractHostLabel(url: String): String {
    val trimmed = url.trim()
    val afterScheme = trimmed.substringAfter("://", missingDelimiterValue = trimmed)
    return afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
}
