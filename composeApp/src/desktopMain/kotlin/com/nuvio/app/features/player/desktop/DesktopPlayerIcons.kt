package com.nuvio.app.features.player.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

internal object DesktopPlayerIcons {
    private val WhiteBrush = SolidColor(Color.White)

    private fun filled(
        name: String,
        viewport: Float = 24f,
        fillType: PathFillType = PathFillType.NonZero,
        vararg paths: String,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = viewport,
        viewportHeight = viewport,
    ).apply {
        paths.forEach { d ->
            addPath(
                pathData = addPathNodes(d),
                pathFillType = fillType,
                fill = WhiteBrush,
            )
        }
    }.build()

    private fun stroked(
        name: String,
        strokeWidth: Float = 2f,
        vararg paths: String,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        paths.forEach { d ->
            addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = WhiteBrush,
                strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    val Play: ImageVector by lazy {
        filled(
            "PlayerPlay",
            24f,
            PathFillType.NonZero,
            "M21.4086 9.35258C23.5305 10.5065 23.5305 13.4935 21.4086 14.6474L8.59662 21.6145C6.53435 22.736 4 21.2763 4 18.9671L4 5.0329C4 2.72368 6.53435 1.26402 8.59661 2.38548L21.4086 9.35258Z",
        )
    }

    val Pause: ImageVector by lazy {
        filled(
            "PlayerPause",
            24f,
            PathFillType.NonZero,
            "M2 6C2 4.11438 2 3.17157 2.58579 2.58579C3.17157 2 4.11438 2 6 2C7.88562 2 8.82843 2 9.41421 2.58579C10 3.17157 10 4.11438 10 6V18C10 19.8856 10 20.8284 9.41421 21.4142C8.82843 22 7.88562 22 6 22C4.11438 22 3.17157 22 2.58579 21.4142C2 20.8284 2 19.8856 2 18V6Z",
            "M14 6C14 4.11438 14 3.17157 14.5858 2.58579C15.1716 2 16.1144 2 18 2C19.8856 2 20.8284 2 21.4142 2.58579C22 3.17157 22 4.11438 22 6V18C22 19.8856 22 20.8284 21.4142 21.4142C20.8284 22 19.8856 22 18 22C16.1144 22 15.1716 22 14.5858 21.4142C14 20.8284 14 19.8856 14 18V6Z",
        )
    }

    val Aspect: ImageVector by lazy {
        filled(
            "PlayerAspect",
            24f,
            PathFillType.NonZero,
            "M19,3 C20.5976809,3 21.9036609,4.24891996 21.9949073,5.82372721 L22,6 L22,18 C22,19.5976809 20.75108,20.9036609 19.1762728,20.9949073 L19,21 L5,21 C3.40231912,21 2.09633912,19.75108 2.00509269,18.1762728 L2,18 L2,6 C2,4.40231912 3.24891996,3.09633912 4.82372721,3.00509269 L5,3 L19,3 Z M19,5 L5,5 C4.48716416,5 4.06449284,5.38604019 4.00672773,5.88337887 L4,6 L4,18 C4,18.5128358 4.38604019,18.9355072 4.88337887,18.9932723 L5,19 L19,19 C19.5128358,19 19.9355072,18.6139598 19.9932723,18.1166211 L20,18 L20,6 C20,5.48716416 19.6139598,5.06449284 19.1166211,5.00672773 L19,5 Z M17,12 C17.5128358,12 17.9355072,12.3860402 17.9932723,12.8833789 L18,13 L18,16 C18,16.5128358 17.6139598,16.9355072 17.1166211,16.9932723 L17,17 L14,17 C13.4477153,17 13,16.5522847 13,16 C13,15.4871642 13.3860402,15.0644928 13.8833789,15.0067277 L14,15 L16,15 L16,13 C16,12.4871642 16.3860402,12.0644928 16.8833789,12.0067277 L17,12 Z M10,7 C10.5522847,7 11,7.44771525 11,8 C11,8.51283584 10.6139598,8.93550716 10.1166211,8.99327227 L10,9 L8,9 L8,11 C8,11.5128358 7.61395981,11.9355072 7.11662113,11.9932723 L7,12 C6.48716416,12 6.06449284,11.6139598 6.00672773,11.1166211 L6,11 L6,8 C6,7.48716416 6.38604019,7.06449284 6.88337887,7.00672773 L7,7 L10,7 Z",
        )
    }

    val Speed: ImageVector by lazy {
        filled(
            "PlayerSpeed",
            24f,
            PathFillType.NonZero,
            "M20.38 8.57l-1.23 1.85A8 8 0 0 1 18.93 18H5.07A8 8 0 0 1 15.58 6.85l1.85-1.23A10 10 0 0 0 3.35 19a2 2 0 0 0 1.72 1h13.85a2 2 0 0 0 1.74-1 10 10 0 0 0-.27-10.44Z",
            "M10.59 15.41a2 2 0 0 0 2.83 0l5.66-8.49-8.49 5.66a2 2 0 0 0 0 2.83Z",
        )
    }

    val Subtitles: ImageVector by lazy {
        stroked(
            "PlayerSubtitles",
            strokeWidth = 2f,
            "M1,12 C1,5 2.5,4 12,4 C21.5,4 23,5 23,12 C23,19 21.5,20 12,20 C2.5,20 1,19 1,12 Z M5.25,14 C5.25,15.5 6,16 7.75,16 C9.5,16 10.25,15.5 10.25,14 L9.97861679,14 C9.97861671,15.25 8.97905547,16 7.75,16 C6.52094453,16 5.52138329,15.25 5.52138321,14 L5.52138321,10 C5.5,8.75 6.5,8 7.75,8 C9,8 10,8.75 9.97861679,10 L10.25,10 C10.25,8.75 9.2286998,8 7.75,8 C6.2713002,8 5.25,8.75 5.25,10 L5.25,14 Z M13.25,14 C13.25,15.5 14,16 15.75,16 C17.5,16 18.25,15.5 18.25,14 L17.9786168,14 C17.9786167,15.25 16.9790555,16 15.75,16 C14.5209445,16 13.5213833,15.25 13.5213832,14 L13.5213832,10 C13.5,8.75 14.5,8 15.75,8 C17,8 18,8.75 17.9786168,10 L18.25,10 C18.25,8.75 17.2286998,8 15.75,8 C14.2713002,8 13.25,8.75 13.25,10 L13.25,14 Z",
        )
    }

    val Audio: ImageVector by lazy {
        filled(
            "PlayerAudio",
            24f,
            PathFillType.EvenOdd,
            "M12 6.25C11.3096 6.25 10.75 6.80964 10.75 7.5C10.75 8.19036 11.3096 8.75 12 8.75C12.6904 8.75 13.25 8.19036 13.25 7.5C13.25 6.80964 12.6904 6.25 12 6.25Z",
            "M9.75 15.5C9.75 14.2574 10.7574 13.25 12 13.25C13.2426 13.25 14.25 14.2574 14.25 15.5C14.25 16.7426 13.2426 17.75 12 17.75C10.7574 17.75 9.75 16.7426 9.75 15.5Z",
            "M4 10C4 6.22876 4 4.34315 5.17157 3.17157C6.34315 2 8.22876 2 12 2C15.7712 2 17.6569 2 18.8284 3.17157C20 4.34315 20 6.22876 20 10V14C20 17.7712 20 19.6569 18.8284 20.8284C17.6569 22 15.7712 22 12 22C8.22876 22 6.34315 22 5.17157 20.8284C4 19.6569 4 17.7712 4 14V10ZM9.25 7.5C9.25 5.98122 10.4812 4.75 12 4.75C13.5188 4.75 14.75 5.98122 14.75 7.5C14.75 9.01878 13.5188 10.25 12 10.25C10.4812 10.25 9.25 9.01878 9.25 7.5ZM12 11.75C9.92893 11.75 8.25 13.4289 8.25 15.5C8.25 17.5711 9.92893 19.25 12 19.25C14.0711 19.25 15.75 17.5711 15.75 15.5C15.75 13.4289 14.0711 11.75 12 11.75Z",
        )
    }

    val Sources: ImageVector by lazy {
        stroked(
            "PlayerSources",
            strokeWidth = 2f,
            "M3 13.6493C3 16.6044 5.41766 19 8.4 19L16.5 19C18.9853 19 21 16.9839 21 14.4969C21 12.6503 19.8893 10.9449 18.3 10.25C18.1317 7.32251 15.684 5 12.6893 5C10.3514 5 8.34694 6.48637 7.5 8.5C4.8 8.9375 3 11.2001 3 13.6493Z",
        )
    }

    val Episodes: ImageVector by lazy {
        filled(
            "PlayerEpisodes",
            24f,
            PathFillType.EvenOdd,
            "M4,8 L14,8 C15.1045695,8 16,8.8954305 16,10 L16,20 C16,21.1045695 15.1045695,22 14,22 L4,22 C2.8954305,22 2,21.1045695 2,20 L2,10 C2,8.8954305 2.8954305,8 4,8 Z M4,10 L4,20 L14,20 L14,10 L4,10 Z M17,19 L17,8 C17,7.44771525 16.5522847,7 16,7 L5,7 C5,5.8954305 5.8954305,5 7,5 L17,5 C18.1045695,5 19,5.8954305 19,7 L19,17 C19,18.1045695 18.1045695,19 17,19 Z M20,16 L20,5 C20,4.44771525 19.5522847,4 19,4 L8,4 C8,2.8954305 8.8954305,2 10,2 L20,2 C21.1045695,2 22,2.8954305 22,4 L22,14 C22,15.1045695 21.1045695,16 20,16 Z",
        )
    }

    val Chapters: ImageVector by lazy {
        filled(
            "PlayerChapters",
            24f,
            PathFillType.NonZero,
            "M3 9h14V7H3v2Zm0 4h14v-2H3v2Zm0 4h14v-2H3v2Zm16 0h2v-2h-2v2Zm0-10v2h2V7h-2Zm0 6h2v-2h-2v2Z",
        )
    }

    val Info: ImageVector by lazy {
        filled(
            "PlayerInfo",
            24f,
            PathFillType.NonZero,
            "M11 7h2v2h-2V7Zm0 4h2v6h-2v-6Zm1-9C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2Zm0 18c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8Z",
        )
    }

    val Volume: ImageVector by lazy {
        filled(
            "PlayerVolume",
            24f,
            PathFillType.NonZero,
            "M4 9.5C4 8.67 4.67 8 5.5 8H8l4.29-4.29A1 1 0 0 1 14 4.41v15.18a1 1 0 0 1-1.71.7L8 16H5.5C4.67 16 4 15.33 4 14.5v-5Z",
            "M17.2 8.2a1 1 0 0 1 1.4 0 5.37 5.37 0 0 1 0 7.6 1 1 0 0 1-1.4-1.42 3.36 3.36 0 0 0 0-4.76 1 1 0 0 1 0-1.42Z",
            "M19.9 5.5a1 1 0 0 1 1.41 0 9.19 9.19 0 0 1 0 13 1 1 0 0 1-1.41-1.42 7.18 7.18 0 0 0 0-10.16 1 1 0 0 1 0-1.42Z",
        )
    }

    val VolumeMuted: ImageVector by lazy {
        ImageVector.Builder(
            name = "PlayerVolumeMuted",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = addPathNodes("M4 9.5C4 8.67 4.67 8 5.5 8H8l4.29-4.29A1 1 0 0 1 14 4.41v15.18a1 1 0 0 1-1.71.7L8 16H5.5C4.67 16 4 15.33 4 14.5v-5Z"),
                fill = WhiteBrush,
            )
            addPath(
                pathData = addPathNodes("M18 9l4 4m0-4-4 4"),
                stroke = WhiteBrush,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
            )
        }.build()
    }

    val Party: ImageVector by lazy {
        filled(
            "PlayerParty",
            24f,
            PathFillType.NonZero,
            "M12 12.75c1.63 0 3.07.39 4.24.9 1.08.48 1.76 1.56 1.76 2.73V17c0 .55-.45 1-1 1H7c-.55 0-1-.45-1-1v-.61c0-1.18.68-2.26 1.76-2.73 1.17-.52 2.61-.91 4.24-.91ZM4 13c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2Zm1.13 1.1c-.37-.06-.74-.1-1.13-.1-.99 0-1.93.21-2.78.58C.48 14.9 0 15.62 0 16.43V17c0 .55.45 1 1 1h3.5v-1.61c0-.83.23-1.61.63-2.29ZM20 13c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2Zm4 3.43c0-.81-.48-1.53-1.22-1.85-.85-.37-1.79-.58-2.78-.58-.39 0-.76.04-1.13.1.4.68.63 1.46.63 2.29V18H23c.55 0 1-.45 1-1v-.57ZM12 6c1.66 0 3 1.34 3 3s-1.34 3-3 3-3-1.34-3-3 1.34-3 3-3Z",
        )
    }

    val Pip: ImageVector by lazy {
        filled(
            "PlayerPip",
            24f,
            PathFillType.NonZero,
            "M19 11h-8v6h8v-6zm4-8H1c-.55 0-1 .45-1 1v16c0 .55.45 1 1 1h22c.55 0 1-.45 1-1V4c0-.55-.45-1-1-1zm-2 16H3V6h18v13z",
        )
    }

    val Fullscreen: ImageVector by lazy {
        stroked(
            "PlayerFullscreen",
            strokeWidth = 1.65f,
            "M8 2H4C2.89543 2 2 2.89543 2 4V8",
            "M22 8L22 4C22 2.89543 21.1046 2 20 2H16",
            "M16 22L20 22C21.1046 22 22 21.1046 22 20L22 16",
            "M8 22L4 22C2.89543 22 2 21.1046 2 20V16",
        )
    }

    val FullscreenExit: ImageVector by lazy {
        filled(
            "PlayerFullscreenExit",
            viewport = 385.331f,
            PathFillType.NonZero,
            "M264.943 156.665h108.273c6.833 0 11.934-5.39 11.934-12.211 0-6.833-5.101-11.85-11.934-11.838h-96.242V36.181c0-6.833-5.197-12.03-12.03-12.03s-12.03 5.197-12.03 12.03v108.273c0 .036.012.06.012.084 0 .036-.012.06-.012.096-.001 6.713 5.316 12.043 12.029 12.031z",
            "M120.291 24.247c-6.821 0-11.838 5.113-11.838 11.934v96.242H12.03c-6.833 0-12.03 5.197-12.03 12.03 0 6.833 5.197 12.03 12.03 12.03h108.273c.036 0 .06-.012.084-.012.036 0 .06.012.096.012 6.713 0 12.03-5.317 12.03-12.03V36.181c.001-6.821-5.389-11.922-12.222-11.934z",
            "M120.387 228.666H12.115C5.282 228.678.181 234.056.181 240.889s5.101 11.85 11.934 11.838h96.242v96.423c0 6.833 5.197 12.03 12.03 12.03s12.03-5.197 12.03-12.03V240.877c0-.036-.012-.06-.012-.084 0-.036.012-.06.012-.096.001-6.714-5.317-12.031-12.03-12.031z",
            "M373.3 228.666H265.028c-.036 0-.06.012-.084.012-.036 0-.06-.012-.096-.012-6.713 0-12.03 5.317-12.03 12.03v108.273c0 6.833 5.39 11.922 12.223 11.934 6.821.012 11.838-5.101 11.838-11.922v-96.242H373.3c6.833 0 12.03-5.197 12.03-12.03s-5.196-12.031-12.03-12.043z",
        )
    }

    val Close: ImageVector by lazy {
        stroked(
            "PlayerClose",
            strokeWidth = 2.25f,
            "M6 6L18 18",
            "M18 6L6 18",
        )
    }

    val Lock: ImageVector by lazy {
        filled(
            "PlayerLock",
            24f,
            PathFillType.NonZero,
            "M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z",
        )
    }

    val LockOpen: ImageVector by lazy {
        filled(
            "PlayerLockOpen",
            24f,
            PathFillType.NonZero,
            "M12 17c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6-9h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6h1.9c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm0 12H6V10h12v10z",
        )
    }

    val SkipNext: ImageVector by lazy {
        filled(
            "PlayerSkipNext",
            24f,
            PathFillType.NonZero,
            "M5 4.9c0-.78.86-1.26 1.53-.84L15 9.36V5a1 1 0 1 1 2 0v14a1 1 0 1 1-2 0v-4.36l-8.47 5.3A1 1 0 0 1 5 19.1V4.9Z",
        )
    }

    val Flag: ImageVector by lazy {
        filled(
            "PlayerFlag",
            24f,
            PathFillType.NonZero,
            "M5 21V4.6c0-.38.21-.72.55-.89 2.15-1.08 4.18.32 6.12.32 1.58 0 3.1-.72 5.26-.72.55 0 1 .45 1 1v9.72c0 .41-.25.78-.63.93-2.03.8-3.79.1-5.46.1-1.94 0-3.55 1.13-5.84.38V21H5Z",
        )
    }

    val Build: ImageVector by lazy {
        filled(
            "PlayerBuild",
            24f,
            PathFillType.NonZero,
            "M22 19.59 12.41 10 14 8.41l1.17 1.17 2.83-2.83-1.17-1.17L19.66 2.75A6 6 0 0 0 12.2 10.2L2.3 20.1a1 1 0 0 0 0 1.41l.19.19a1 1 0 0 0 1.41 0l9.9-9.9A6 6 0 0 0 21.25 4.34l-2.83 2.83 1.17 1.17-2.83 2.83L15.59 10 14 11.59 20.41 18 22 19.59Z",
        )
    }

    val Check: ImageVector by lazy {
        filled(
            "PlayerCheck",
            24f,
            PathFillType.NonZero,
            "M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4L9 16.2Z",
        )
    }

    val Copy: ImageVector by lazy {
        filled(
            "PlayerCopy",
            24f,
            PathFillType.NonZero,
            "M15 20H5V7c0-.55-.45-1-1-1s-1 .45-1 1v13c0 1.1.9 2 2 2h10c.55 0 1-.45 1-1s-.45-1-1-1Zm5-4V4c0-1.1-.9-2-2-2H9c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h9c1.1 0 2-.9 2-2Zm-2 0H9V4h9v12Z",
        )
    }

    val Chat: ImageVector by lazy {
        filled(
            "PlayerChat",
            24f,
            PathFillType.EvenOdd,
            "M20 2H4c-1.1 0-2 .9-2 2v17.59c0 .89 1.08 1.34 1.71.71L6 18h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2ZM20 16H6l-2 2V4h16v12Z",
        )
    }

    val Back: ImageVector by lazy {
        filled(
            "PlayerBack",
            24f,
            PathFillType.NonZero,
            "M19 11H7.83l4.88-4.88c-.39-.39-.39-1.02 0-1.41-.39-.39-1.02-.39-1.41 0l-6.59 6.59a.996.996 0 0 0 0 1.41l6.59 6.59c.39.39 1.02.39 1.41 0 .39-.39.39-1.02 0-1.41L7.83 13H19c.55 0 1-.45 1-1s-.45-1-1-1Z",
        )
    }

    val Tune: ImageVector by lazy {
        filled(
            "PlayerTune",
            24f,
            PathFillType.NonZero,
            "M3 17v2h6v-2H3ZM3 5v2h10V5H3Zm10 16v-2h8v-2h-8v-2h-2v6h2ZM7 9v2H3v2h4v2h2V9H7Zm14 4v-2H11v2h10Zm-6-4h2V7h4V5h-4V3h-2v6Z",
        )
    }

    val SleepTimer: ImageVector by lazy {
        stroked(
            "PlayerSleepTimer",
            1.9f,
            "M20.35 15.65A9 9 0 0 1 8.35 3.65a9 9 0 1 0 12 12Z",
        )
    }

    val Replay: ImageVector by lazy {
        stroked(
            "PlayerReplay",
            1.9f,
            "M3 12a9 9 0 1 0 3-6.7L3 8",
            "M3 3v5h5",
        )
    }

    val Camera: ImageVector by lazy {
        stroked(
            "PlayerCamera",
            1.85f,
            "M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2z",
            "M12 17a4 4 0 1 0 0-8 4 4 0 0 0 0 8z",
        )
    }

    val AutoSync: ImageVector by lazy {
        stroked(
            "PlayerAutoSync",
            1.9f,
            "M21 12a9 9 0 0 0-15.5-6.3L3 8",
            "M3 3v5h5",
            "M3 12a9 9 0 0 0 15.5 6.3L21 16",
            "M16 16h5v5",
        )
    }

    val More: ImageVector by lazy {
        filled(
            "PlayerMore",
            24f,
            PathFillType.NonZero,
            "M5 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4Z",
            "M12 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4Z",
            "M19 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4Z",
        )
    }

    val ExternalPlayer: ImageVector by lazy {
        filled(
            "PlayerExternal",
            24f,
            PathFillType.NonZero,
            "M14 3h7v7h-2V6.4l-9.3 9.3-1.4-1.4L17.6 5H14V3ZM5 5h6v2H5v12h12v-6h2v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Z",
        )
    }
}
