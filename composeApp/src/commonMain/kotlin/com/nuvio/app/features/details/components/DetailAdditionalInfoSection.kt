package com.nuvio.app.features.details.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.i18n.localizedMediaStatusLabel
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.streams.MediaOriginalLanguageInlineValue
import com.nuvio.app.isDesktop
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun DetailAdditionalInfoSection(
    meta: MetaDetails,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
) {
    val isSeriesLike = meta.type == "series" || meta.videos.any { it.season != null || it.episode != null }
    val title = if (isSeriesLike) {
        stringResource(Res.string.details_show_details)
    } else {
        stringResource(Res.string.details_movie_details)
    }
    val rows = buildList {
        meta.status?.let {
            add(DetailInfoItem.TextValue(stringResource(Res.string.details_status), localizedMediaStatusLabel(it, isSeriesLike)))
        }
        meta.releaseInfo?.let {
            add(DetailInfoItem.TextValue(stringResource(Res.string.details_release_info), formatReleaseDateForDisplay(it)))
        }
        formatRuntimeForDisplay(meta.runtime)?.let {
            add(DetailInfoItem.TextValue(stringResource(Res.string.details_runtime), it))
        }
        meta.ageRating?.let {
            add(DetailInfoItem.TextValue(stringResource(Res.string.details_certification), it))
        }
        meta.country?.let {
            add(DetailInfoItem.TextValue(stringResource(Res.string.details_origin_country), it))
        }
        meta.language?.takeIf { it.isNotBlank() }?.let {
            add(DetailInfoItem.LanguageValue(stringResource(Res.string.details_original_language), it))
        }
    }
    if (rows.isEmpty()) return

    DetailSection(
        title = title,
        modifier = modifier,
        showHeader = showHeader,
    ) {
        Column(
            modifier = if (isDesktop) Modifier.widthIn(max = 720.dp) else Modifier,
        ) {
            rows.forEachIndexed { index, item ->
                DetailInfoRow(
                    item = item,
                    showDivider = index < rows.lastIndex,
                )
            }
        }
    }
}

private sealed interface DetailInfoItem {
    val label: String

    data class TextValue(override val label: String, val value: String) : DetailInfoItem
    data class LanguageValue(override val label: String, val rawLanguage: String) : DetailInfoItem
}

@Composable
private fun DetailInfoRow(
    item: DetailInfoItem,
    showDivider: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = if (isDesktop) {
                Arrangement.Start
            } else {
                Arrangement.SpaceBetween
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = item.label,
                modifier = if (isDesktop) Modifier.width(176.dp) else Modifier,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                fontWeight = FontWeight.SemiBold,
            )
            when (item) {
                is DetailInfoItem.TextValue -> {
                    Text(
                        text = item.value,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        textAlign = if (isDesktop) TextAlign.Start else TextAlign.End,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                is DetailInfoItem.LanguageValue -> {
                    MediaOriginalLanguageInlineValue(
                        rawLanguage = item.rawLanguage,
                        alignEnd = !isDesktop,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 16.dp),
                    )
                }
            }
        }

        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
            )
        }
    }
}
