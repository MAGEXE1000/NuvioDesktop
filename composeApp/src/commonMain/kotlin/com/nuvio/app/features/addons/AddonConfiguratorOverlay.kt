package com.nuvio.app.features.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInfoBadge
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class AddonConfiguratorSession(
    val url: String,
    val addonName: String,
    val logoUrl: String? = null,
    val onInstallUrlCaptured: (String) -> Unit,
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
}

@Composable
internal fun AddonConfiguratorOverlayHost(
    modifier: Modifier = Modifier,
) {
    val activeSession by AddonConfiguratorHostState.session.collectAsStateWithLifecycle()
    val session = activeSession ?: return

    key(session.url) {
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
    val webController = remember(session.url) { EmbeddedAddonWebViewController() }
    val focusRequester = remember { FocusRequester() }
    var isLoading by remember(session.url) { mutableStateOf(true) }
    var canGoBack by remember(session.url) { mutableStateOf(false) }
    var currentUrl by remember(session.url) { mutableStateOf(session.url) }

    LaunchedEffect(session.url) {
        runCatching { focusRequester.requestFocus() }
    }

    val hostLabel = remember(currentUrl) {
        extractHostLabel(currentUrl)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0D0D0D))
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .background(Color(0xFF121214))
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                onClick = onDismiss,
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
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1C1D22)),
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
                        text = session.addonName.ifBlank { "Addon Customizer" },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NuvioInfoBadge(text = "In-App Customizer")
                }
                if (hostLabel.isNotBlank()) {
                    Text(
                        text = hostLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (canGoBack) {
                NuvioIconActionButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Page Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = { webController.goBack() },
                )
            }

            NuvioIconActionButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "Reload",
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = { webController.reload() },
            )

            OutlinedButton(
                onClick = { runCatching { uriHandler.openUri(currentUrl.ifBlank { session.url }) } },
                shape = MaterialTheme.nuvio.shapes.button,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(text = "Open in Browser")
            }

            NuvioIconActionButton(
                icon = Icons.Rounded.Clear,
                contentDescription = "Close Customizer",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = onDismiss,
            )
        }

        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.nuvio.colors.accent,
                trackColor = Color(0xFF1A1A1F),
            )
        } else {
            HorizontalDivider(
                thickness = 1.dp,
                color = Color.White.copy(alpha = 0.08f),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(Color(0xFF16161A))
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Customize your options below — clicking Install or Copy Manifest URL automatically applies to Nuvio.",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFA7B0BE),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        HorizontalDivider(
            thickness = 1.dp,
            color = Color.White.copy(alpha = 0.06f),
        )

        EmbeddedAddonWebView(
            url = session.url,
            controller = webController,
            onInstallUrlCaptured = { capturedUrl ->
                onDismiss()
                session.onInstallUrlCaptured(capturedUrl)
            },
            onNavigationStateChanged = { loading, backEnabled, navUrl ->
                isLoading = loading
                canGoBack = backEnabled
                if (navUrl.isNotBlank()) {
                    currentUrl = navUrl
                }
            },
            onClosed = onDismiss,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
    }
}

internal fun extractHostLabel(url: String): String {
    val trimmed = url.trim()
    val afterScheme = trimmed.substringAfter("://", missingDelimiterValue = trimmed)
    return afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
}
