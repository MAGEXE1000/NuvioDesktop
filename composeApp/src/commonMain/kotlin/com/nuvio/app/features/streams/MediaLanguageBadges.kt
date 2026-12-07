package com.nuvio.app.features.streams

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Provides the currently inspected movie or show's original language (e.g. `"en"`, `"ja"`, `"es"`)
 * to stream cards so streams without explicit audio tags can still indicate original audio cleanly.
 */
internal val LocalMediaOriginalLanguage = staticCompositionLocalOf<String?> { null }

private val SubtitleAccentColor = Color(0xFFE6C07B)
private val LanguagePillShape = RoundedCornerShape(6.dp)
private const val MAX_VISIBLE_FLAGS_PER_PILL = 3

/**
 * Renders distinct **Audio** and **Subtitles** pills with custom vector mini-flags so users can
 * tell audio tracks apart from subtitle tracks in a fraction of a second.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamLanguageBadgesRow(
    info: StreamLanguageInfo,
    modifier: Modifier = Modifier,
) {
    if (!info.hasAnyInfo) return

    val showAudio = info.audioLanguages.isNotEmpty() || info.isMultiAudio || info.isDualAudio
    val showSubs = info.subtitleLanguages.isNotEmpty() || info.hasEmbeddedSubtitles || info.isMultiSubtitles

    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (showAudio) {
            StreamAudioLanguagePill(info = info)
        }
        if (showSubs) {
            StreamSubtitleLanguagePill(info = info)
        }
    }
}

@Composable
private fun StreamAudioLanguagePill(
    info: StreamLanguageInfo,
    modifier: Modifier = Modifier,
) {
    val isOriginalOnly = info.audioLanguages.size == 1 &&
        info.audioLanguages.first().isOriginal &&
        !info.isMultiAudio &&
        !info.isDualAudio
    val accent = MaterialTheme.colorScheme.primary
    val containerColor = accent.copy(alpha = if (isOriginalOnly) 0.10f else 0.17f)
    val borderColor = accent.copy(alpha = if (isOriginalOnly) 0.28f else 0.45f)
    val dividerColor = accent.copy(alpha = 0.28f)
    val visibleFlags = info.audioLanguages.take(MAX_VISIBLE_FLAGS_PER_PILL)
    val overflowCount = (info.audioLanguages.size - visibleFlags.size).coerceAtLeast(0)

    Row(
        modifier = modifier
            .clip(LanguagePillShape)
            .background(containerColor)
            .border(width = 0.75.dp, color = borderColor, shape = LanguagePillShape)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
            contentDescription = "Audio",
            tint = accent,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = "Audio",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 12.sp,
            ),
            color = accent.copy(alpha = 0.95f),
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(10.dp)
                .background(dividerColor),
        )

        if (visibleFlags.isEmpty()) {
            MediaMiniFlag(flagType = MediaFlagType.MULTI)
            Text(
                text = if (info.isDualAudio && !info.isMultiAudio) "Dual" else "Multi",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 12.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        } else {
            visibleFlags.forEachIndexed { index, badge ->
                if (index > 0) {
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 12.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
                MediaMiniFlag(flagType = badge.flagType)
                Text(
                    text = if (badge.isOriginal) "${badge.code} (Orig)" else badge.code,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface.copy(
                        alpha = if (badge.isOriginal) 0.86f else 1f,
                    ),
                    maxLines = 1,
                )
            }
            if (overflowCount > 0) {
                Text(
                    text = "+$overflowCount",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            } else if (info.isMultiAudio && visibleFlags.size == 1) {
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
                MediaMiniFlag(flagType = MediaFlagType.MULTI)
                Text(
                    text = "Multi",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            } else if (info.isDualAudio && visibleFlags.size == 1) {
                Text(
                    text = "· Dual",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun StreamSubtitleLanguagePill(
    info: StreamLanguageInfo,
    modifier: Modifier = Modifier,
) {
    val containerColor = Color.White.copy(alpha = 0.045f)
    val borderColor = SubtitleAccentColor.copy(alpha = 0.40f)
    val dividerColor = SubtitleAccentColor.copy(alpha = 0.28f)
    val visibleFlags = info.subtitleLanguages.take(MAX_VISIBLE_FLAGS_PER_PILL)
    val overflowCount = (info.subtitleLanguages.size - visibleFlags.size).coerceAtLeast(0)

    Row(
        modifier = modifier
            .clip(LanguagePillShape)
            .background(containerColor)
            .border(width = 0.75.dp, color = borderColor, shape = LanguagePillShape)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Subtitles,
            contentDescription = "Subtitles",
            tint = SubtitleAccentColor,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = "Subs",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 12.sp,
            ),
            color = SubtitleAccentColor.copy(alpha = 0.95f),
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(10.dp)
                .background(dividerColor),
        )

        if (visibleFlags.isEmpty()) {
            if (info.isMultiSubtitles) {
                MediaMiniFlag(flagType = MediaFlagType.MULTI)
                Text(
                    text = "Multi",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                    maxLines = 1,
                )
            } else {
                Text(
                    text = "Embedded",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                    maxLines = 1,
                )
            }
        } else {
            visibleFlags.forEachIndexed { index, badge ->
                if (index > 0) {
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 12.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
                MediaMiniFlag(flagType = badge.flagType)
                Text(
                    text = badge.code,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                    maxLines = 1,
                )
            }
            if (overflowCount > 0) {
                Text(
                    text = "+$overflowCount",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            } else if (info.isMultiSubtitles) {
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
                MediaMiniFlag(flagType = MediaFlagType.MULTI)
                Text(
                    text = "Multi",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 12.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Compact hero/metadata badge for a movie or show's original language (e.g. `[US] English`),
 * designed to sit cleanly beside the age-rating badge in Detail hero rows and Stream side panels.
 */
@Composable
fun MediaOriginalLanguageChip(
    rawLanguage: String?,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    showAudioPrefix: Boolean = false,
) {
    val cleaned = rawLanguage?.trim()?.takeIf { it.isNotEmpty() } ?: return
    val badges = remember(cleaned) { resolveMediaLanguageBadges(cleaned) }
    val primary = badges.firstOrNull()
    val borderColor = contentColor.copy(alpha = 0.50f)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(width = 1.dp, color = borderColor, shape = RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showAudioPrefix) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = "Original Audio",
                tint = contentColor,
                modifier = Modifier.size(12.dp),
            )
        }
        MediaMiniFlag(
            flagType = primary?.flagType ?: MediaFlagType.MULTI,
            width = 16.dp,
            height = 11.dp,
        )
        Text(
            text = primary?.displayName ?: cleaned.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (badges.size > 1) {
            Text(
                text = "+${badges.size - 1}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = contentColor.copy(alpha = 0.8f),
                maxLines = 1,
            )
        }
    }
}

/**
 * Inline row value used in Movie/Show Details (`Original Language` row) to replace plain `"EN"`
 * text with crisp mini vector flag(s) and readable language names (`[US] English (EN)`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaOriginalLanguageInlineValue(
    rawLanguage: String,
    alignEnd: Boolean,
    modifier: Modifier = Modifier,
) {
    val badges = remember(rawLanguage) { resolveMediaLanguageBadges(rawLanguage) }
    val arrangement = if (alignEnd) {
        Arrangement.spacedBy(8.dp, Alignment.End)
    } else {
        Arrangement.spacedBy(8.dp, Alignment.Start)
    }

    FlowRow(
        modifier = modifier,
        horizontalArrangement = arrangement,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (badges.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MediaMiniFlag(flagType = MediaFlagType.MULTI, width = 18.dp, height = 12.dp)
                Text(
                    text = rawLanguage.trim().uppercase(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        } else {
            badges.forEachIndexed { index, badge ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (index > 0) {
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    MediaMiniFlag(flagType = badge.flagType, width = 18.dp, height = 12.dp)
                    val label = if (badges.size == 1) {
                        "${badge.displayName} (${badge.code})"
                    } else {
                        badge.displayName
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Pure Compose [Canvas] vector mini-flag (`16.dp × 11.dp`, `2.5.dp` rounded corners, `0.5.dp` hairline border).
 * Renders crisp, colorful flags on every platform including Windows.
 */
@Composable
fun MediaMiniFlag(
    flagType: MediaFlagType,
    modifier: Modifier = Modifier,
    width: Dp = 16.dp,
    height: Dp = 11.dp,
    cornerRadius: Dp = 2.5.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Canvas(
        modifier = modifier
            .size(width = width, height = height)
            .clip(shape)
            .border(width = 0.5.dp, color = Color.White.copy(alpha = 0.24f), shape = shape),
    ) {
        when (flagType) {
            MediaFlagType.US -> drawUsFlag()
            MediaFlagType.GB -> drawGbFlag()
            MediaFlagType.MX -> drawMxFlag()
            MediaFlagType.ES -> drawEsFlag()
            MediaFlagType.FR -> drawVerticalTricolor(Color(0xFF002395), Color(0xFFFFFFFF), Color(0xFFED2939))
            MediaFlagType.DE -> drawHorizontalTricolor(Color(0xFF141414), Color(0xFFDD0000), Color(0xFFFFCE00))
            MediaFlagType.IT -> drawVerticalTricolor(Color(0xFF009246), Color(0xFFFFFFFF), Color(0xFFCE2B37))
            MediaFlagType.BR -> drawBrFlag()
            MediaFlagType.PT -> drawPtFlag()
            MediaFlagType.JP -> drawJpFlag()
            MediaFlagType.KR -> drawKrFlag()
            MediaFlagType.CN -> drawCnFlag()
            MediaFlagType.TW -> drawTwFlag()
            MediaFlagType.RU -> drawHorizontalTricolor(Color(0xFFFFFFFF), Color(0xFF0039A6), Color(0xFFD52B1E))
            MediaFlagType.IN -> drawInFlag()
            MediaFlagType.PL -> drawHorizontalBicolor(Color(0xFFFFFFFF), Color(0xFFDC143C))
            MediaFlagType.TR -> drawTrFlag()
            MediaFlagType.SA -> drawSaFlag()
            MediaFlagType.NL -> drawHorizontalTricolor(Color(0xFFAE1C28), Color(0xFFFFFFFF), Color(0xFF21468B))
            MediaFlagType.SE -> drawNordicCross(Color(0xFF006AA7), Color(0xFFFECC00))
            MediaFlagType.NO -> drawFimbriatedNordicCross(Color(0xFFBA0C2F), Color(0xFFFFFFFF), Color(0xFF00205B))
            MediaFlagType.DK -> drawNordicCross(Color(0xFFC8102E), Color(0xFFFFFFFF))
            MediaFlagType.FI -> drawNordicCross(Color(0xFFFFFFFF), Color(0xFF003580))
            MediaFlagType.CZ -> drawCzFlag()
            MediaFlagType.HU -> drawHorizontalTricolor(Color(0xFFCD2A3E), Color(0xFFFFFFFF), Color(0xFF436F4D))
            MediaFlagType.RO -> drawVerticalTricolor(Color(0xFF002B7F), Color(0xFFFCD116), Color(0xFFCE1126))
            MediaFlagType.GR -> drawGrFlag()
            MediaFlagType.UA -> drawHorizontalBicolor(Color(0xFF0057B7), Color(0xFFFFD700))
            MediaFlagType.IL -> drawIlFlag()
            MediaFlagType.TH -> drawThFlag()
            MediaFlagType.VN -> drawVnFlag()
            MediaFlagType.ID -> drawHorizontalBicolor(Color(0xFFCE1126), Color(0xFFFFFFFF))
            MediaFlagType.MULTI -> drawMultiGlobeFlag()
        }
    }
}

// ---------------------------------------------------------------------------
// Vector Flag Drawing Primitives
// ---------------------------------------------------------------------------

private fun DrawScope.drawHorizontalBicolor(top: Color, bottom: Color) {
    val halfH = size.height / 2f
    drawRect(top, Offset.Zero, Size(size.width, halfH))
    drawRect(bottom, Offset(0f, halfH), Size(size.width, size.height - halfH))
}

private fun DrawScope.drawHorizontalTricolor(top: Color, middle: Color, bottom: Color) {
    val h = size.height / 3f
    drawRect(top, Offset.Zero, Size(size.width, h))
    drawRect(middle, Offset(0f, h), Size(size.width, h))
    drawRect(bottom, Offset(0f, h * 2f), Size(size.width, size.height - h * 2f))
}

private fun DrawScope.drawVerticalTricolor(left: Color, middle: Color, right: Color) {
    val w = size.width / 3f
    drawRect(left, Offset.Zero, Size(w, size.height))
    drawRect(middle, Offset(w, 0f), Size(w, size.height))
    drawRect(right, Offset(w * 2f, 0f), Size(size.width - w * 2f, size.height))
}

private fun DrawScope.drawNordicCross(bg: Color, cross: Color) {
    drawRect(bg)
    val thickness = size.height * 0.22f
    drawRect(cross, Offset(size.width * 0.30f, 0f), Size(thickness, size.height))
    drawRect(cross, Offset(0f, (size.height - thickness) / 2f), Size(size.width, thickness))
}

private fun DrawScope.drawFimbriatedNordicCross(bg: Color, outer: Color, inner: Color) {
    drawRect(bg)
    val outerT = size.height * 0.30f
    val innerT = size.height * 0.16f
    val crossX = size.width * 0.28f
    drawRect(outer, Offset(crossX, 0f), Size(outerT, size.height))
    drawRect(outer, Offset(0f, (size.height - outerT) / 2f), Size(size.width, outerT))
    drawRect(inner, Offset(crossX + (outerT - innerT) / 2f, 0f), Size(innerT, size.height))
    drawRect(inner, Offset(0f, (size.height - innerT) / 2f), Size(size.width, innerT))
}

private fun DrawScope.drawUsFlag() {
    val red = Color(0xFFB22234)
    val white = Color(0xFFFFFFFF)
    val blue = Color(0xFF3C3B6E)
    val stripeCount = 7
    val stripeH = size.height / stripeCount
    for (i in 0 until stripeCount) {
        drawRect(
            color = if (i % 2 == 0) red else white,
            topLeft = Offset(0f, i * stripeH),
            size = Size(size.width, stripeH + 0.5f),
        )
    }
    val cantonW = size.width * 0.44f
    val cantonH = stripeH * 4f
    drawRect(blue, Offset.Zero, Size(cantonW, cantonH))
    val dotR = (size.height * 0.042f).coerceAtLeast(0.75f)
    for (row in 0..2) {
        for (col in 0..2) {
            val cx = cantonW * (0.22f + col * 0.28f)
            val cy = cantonH * (0.24f + row * 0.26f)
            drawCircle(white, radius = dotR, center = Offset(cx, cy))
        }
    }
}

private fun DrawScope.drawGbFlag() {
    val blue = Color(0xFF012169)
    val white = Color(0xFFFFFFFF)
    val red = Color(0xFFC8102E)
    drawRect(blue)
    drawLine(white, Offset(0f, 0f), Offset(size.width, size.height), strokeWidth = size.height * 0.24f)
    drawLine(white, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = size.height * 0.24f)
    drawLine(red, Offset(0f, 0f), Offset(size.width, size.height), strokeWidth = size.height * 0.10f)
    drawLine(red, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = size.height * 0.10f)
    val whiteCross = size.height * 0.30f
    val redCross = size.height * 0.17f
    drawRect(white, Offset((size.width - whiteCross) / 2f, 0f), Size(whiteCross, size.height))
    drawRect(white, Offset(0f, (size.height - whiteCross) / 2f), Size(size.width, whiteCross))
    drawRect(red, Offset((size.width - redCross) / 2f, 0f), Size(redCross, size.height))
    drawRect(red, Offset(0f, (size.height - redCross) / 2f), Size(size.width, redCross))
}

private fun DrawScope.drawMxFlag() {
    drawVerticalTricolor(Color(0xFF006847), Color(0xFFFFFFFF), Color(0xFFCE1126))
    drawCircle(
        color = Color(0xFF7B4B2A),
        radius = size.height * 0.16f,
        center = Offset(size.width * 0.5f, size.height * 0.5f),
    )
    drawCircle(
        color = Color(0xFF2E7D32),
        radius = size.height * 0.08f,
        center = Offset(size.width * 0.5f, size.height * 0.56f),
    )
}

private fun DrawScope.drawEsFlag() {
    val red = Color(0xFFAA151B)
    val yellow = Color(0xFFF1BF00)
    val band = size.height * 0.25f
    drawRect(red, Offset.Zero, Size(size.width, band))
    drawRect(yellow, Offset(0f, band), Size(size.width, size.height - band * 2f))
    drawRect(red, Offset(0f, size.height - band), Size(size.width, band))
    drawRect(
        color = Color(0xFF8B2E2E),
        topLeft = Offset(size.width * 0.24f, size.height * 0.36f),
        size = Size(size.width * 0.12f, size.height * 0.28f),
    )
}

private fun DrawScope.drawBrFlag() {
    drawRect(Color(0xFF009C3B))
    val diamond = Path().apply {
        moveTo(size.width * 0.5f, size.height * 0.12f)
        lineTo(size.width * 0.88f, size.height * 0.5f)
        lineTo(size.width * 0.5f, size.height * 0.88f)
        lineTo(size.width * 0.12f, size.height * 0.5f)
        close()
    }
    drawPath(diamond, Color(0xFFFFDF00))
    val radius = size.height * 0.23f
    drawCircle(Color(0xFF002776), radius = radius, center = Offset(size.width * 0.5f, size.height * 0.5f))
    drawLine(
        color = Color.White,
        start = Offset(size.width * 0.5f - radius * 0.85f, size.height * 0.47f),
        end = Offset(size.width * 0.5f + radius * 0.85f, size.height * 0.54f),
        strokeWidth = (size.height * 0.06f).coerceAtLeast(0.8f),
    )
}

private fun DrawScope.drawPtFlag() {
    val splitX = size.width * 0.40f
    drawRect(Color(0xFF006600), Offset.Zero, Size(splitX, size.height))
    drawRect(Color(0xFFFF0000), Offset(splitX, 0f), Size(size.width - splitX, size.height))
    drawCircle(
        color = Color(0xFFFFCC00),
        radius = size.height * 0.20f,
        center = Offset(splitX, size.height * 0.5f),
    )
    drawCircle(
        color = Color(0xFFB71C1C),
        radius = size.height * 0.10f,
        center = Offset(splitX, size.height * 0.5f),
    )
}

private fun DrawScope.drawJpFlag() {
    drawRect(Color(0xFFFAFAFA))
    drawCircle(
        color = Color(0xFFBC002D),
        radius = size.height * 0.29f,
        center = Offset(size.width * 0.5f, size.height * 0.5f),
    )
}

private fun DrawScope.drawKrFlag() {
    drawRect(Color(0xFFFAFAFA))
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val r = size.height * 0.24f
    drawCircle(Color(0xFFCD2E3A), radius = r, center = Offset(cx, cy - r * 0.12f))
    drawArc(
        color = Color(0xFF0047A0),
        startAngle = 0f,
        sweepAngle = 180f,
        useCenter = true,
        topLeft = Offset(cx - r, cy - r),
        size = Size(r * 2f, r * 2f),
    )
    val barColor = Color(0xFF1F1F1F)
    val barW = size.width * 0.12f
    val stroke = (size.height * 0.07f).coerceAtLeast(0.9f)
    drawLine(barColor, Offset(size.width * 0.14f, size.height * 0.24f), Offset(size.width * 0.14f + barW, size.height * 0.14f), stroke)
    drawLine(barColor, Offset(size.width * 0.74f, size.height * 0.14f), Offset(size.width * 0.74f + barW, size.height * 0.24f), stroke)
    drawLine(barColor, Offset(size.width * 0.14f, size.height * 0.76f), Offset(size.width * 0.14f + barW, size.height * 0.86f), stroke)
    drawLine(barColor, Offset(size.width * 0.74f, size.height * 0.86f), Offset(size.width * 0.74f + barW, size.height * 0.76f), stroke)
}

private fun DrawScope.drawCnFlag() {
    drawRect(Color(0xFFDE2910))
    val starColor = Color(0xFFFFDE00)
    drawFivePointStar(
        center = Offset(size.width * 0.23f, size.height * 0.32f),
        outerRadius = size.height * 0.19f,
        color = starColor,
    )
    val dotR = (size.height * 0.045f).coerceAtLeast(0.75f)
    drawCircle(starColor, dotR, Offset(size.width * 0.42f, size.height * 0.16f))
    drawCircle(starColor, dotR, Offset(size.width * 0.47f, size.height * 0.28f))
    drawCircle(starColor, dotR, Offset(size.width * 0.47f, size.height * 0.42f))
    drawCircle(starColor, dotR, Offset(size.width * 0.42f, size.height * 0.54f))
}

private fun DrawScope.drawTwFlag() {
    drawRect(Color(0xFFFE0000))
    val cw = size.width * 0.50f
    val ch = size.height * 0.52f
    drawRect(Color(0xFF000095), Offset.Zero, Size(cw, ch))
    drawCircle(Color.White, radius = ch * 0.28f, center = Offset(cw * 0.5f, ch * 0.5f))
}

private fun DrawScope.drawInFlag() {
    drawHorizontalTricolor(Color(0xFFFF9933), Color(0xFFFFFFFF), Color(0xFF138808))
    drawCircle(
        color = Color(0xFF000080),
        radius = size.height * 0.13f,
        center = Offset(size.width * 0.5f, size.height * 0.5f),
        style = Stroke(width = (size.height * 0.06f).coerceAtLeast(0.9f)),
    )
}

private fun DrawScope.drawTrFlag() {
    val red = Color(0xFFE30A17)
    drawRect(red)
    val cy = size.height * 0.5f
    drawCircle(Color.White, radius = size.height * 0.24f, center = Offset(size.width * 0.40f, cy))
    drawCircle(red, radius = size.height * 0.19f, center = Offset(size.width * 0.45f, cy))
    drawFivePointStar(
        center = Offset(size.width * 0.62f, cy),
        outerRadius = size.height * 0.13f,
        color = Color.White,
    )
}

private fun DrawScope.drawSaFlag() {
    drawRect(Color(0xFF006C35))
    val stroke = (size.height * 0.08f).coerceAtLeast(1.0f)
    drawLine(
        color = Color.White,
        start = Offset(size.width * 0.22f, size.height * 0.42f),
        end = Offset(size.width * 0.78f, size.height * 0.42f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = Color.White,
        start = Offset(size.width * 0.28f, size.height * 0.64f),
        end = Offset(size.width * 0.72f, size.height * 0.64f),
        strokeWidth = stroke * 0.75f,
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawCzFlag() {
    drawHorizontalBicolor(Color(0xFFFFFFFF), Color(0xFFD7141A))
    val triangle = Path().apply {
        moveTo(0f, 0f)
        lineTo(size.width * 0.48f, size.height * 0.5f)
        lineTo(0f, size.height)
        close()
    }
    drawPath(triangle, Color(0xFF11457E))
}

private fun DrawScope.drawGrFlag() {
    val blue = Color(0xFF0D5EAF)
    val white = Color(0xFFFFFFFF)
    val stripes = 9
    val stripeH = size.height / stripes
    for (i in 0 until stripes) {
        drawRect(if (i % 2 == 0) blue else white, Offset(0f, i * stripeH), Size(size.width, stripeH + 0.5f))
    }
    val cw = size.width * 0.40f
    val ch = stripeH * 5f
    drawRect(blue, Offset.Zero, Size(cw, ch))
    val crossT = stripeH * 1.05f
    drawRect(white, Offset((cw - crossT) / 2f, 0f), Size(crossT, ch))
    drawRect(white, Offset(0f, (ch - crossT) / 2f), Size(cw, crossT))
}

private fun DrawScope.drawIlFlag() {
    val blue = Color(0xFF0038B8)
    drawRect(Color.White)
    val bandH = size.height * 0.14f
    drawRect(blue, Offset(0f, size.height * 0.12f), Size(size.width, bandH))
    drawRect(blue, Offset(0f, size.height * 0.74f), Size(size.width, bandH))
    val star = Path().apply {
        moveTo(size.width * 0.5f, size.height * 0.34f)
        lineTo(size.width * 0.60f, size.height * 0.5f)
        lineTo(size.width * 0.5f, size.height * 0.66f)
        lineTo(size.width * 0.40f, size.height * 0.5f)
        close()
    }
    drawPath(star, blue, style = Stroke(width = (size.height * 0.06f).coerceAtLeast(0.8f)))
}

private fun DrawScope.drawThFlag() {
    val red = Color(0xFFA51931)
    val white = Color(0xFFF4F5F8)
    val blue = Color(0xFF2D2A4A)
    val unit = size.height / 6f
    drawRect(red, Offset(0f, 0f), Size(size.width, unit))
    drawRect(white, Offset(0f, unit), Size(size.width, unit))
    drawRect(blue, Offset(0f, unit * 2f), Size(size.width, unit * 2f))
    drawRect(white, Offset(0f, unit * 4f), Size(size.width, unit))
    drawRect(red, Offset(0f, unit * 5f), Size(size.width, size.height - unit * 5f))
}

private fun DrawScope.drawVnFlag() {
    drawRect(Color(0xFFDA251D))
    drawFivePointStar(
        center = Offset(size.width * 0.5f, size.height * 0.5f),
        outerRadius = size.height * 0.28f,
        color = Color(0xFFFFFF00),
    )
}

private fun DrawScope.drawMultiGlobeFlag() {
    drawRect(Color(0xFF1D3557))
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val r = size.height * 0.38f
    val lineColor = Color(0xFF7DD3FC)
    val strokeW = (size.height * 0.08f).coerceAtLeast(0.85f)
    drawCircle(lineColor, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeW))
    drawOval(
        color = lineColor,
        topLeft = Offset(cx - r * 0.48f, cy - r),
        size = Size(r * 0.96f, r * 2f),
        style = Stroke(width = strokeW * 0.85f),
    )
    drawLine(
        color = lineColor,
        start = Offset(cx - r, cy),
        end = Offset(cx + r, cy),
        strokeWidth = strokeW * 0.85f,
    )
}

private fun DrawScope.drawFivePointStar(
    center: Offset,
    outerRadius: Float,
    color: Color,
) {
    val innerRadius = outerRadius * 0.40f
    val path = Path()
    for (i in 0 until 10) {
        val radius = if (i % 2 == 0) outerRadius else innerRadius
        val angleRad = (-90.0 + i * 36.0) * PI / 180.0
        val x = center.x + (radius * cos(angleRad)).toFloat()
        val y = center.y + (radius * sin(angleRad)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}
