package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StreamLanguageParserTest {
    private fun stream(
        name: String? = null,
        title: String? = null,
        description: String? = null,
        filename: String? = null,
        subtitles: List<StreamSubtitle> = emptyList(),
        parsedLanguages: List<String> = emptyList(),
    ): StreamItem = StreamItem(
        name = name,
        title = title,
        description = description,
        url = "https://example.com/video.mkv",
        addonName = "Torrentio",
        addonId = "addon:torrentio",
        behaviorHints = StreamBehaviorHints(filename = filename),
        externalSubtitles = subtitles,
        clientResolve = if (parsedLanguages.isNotEmpty()) {
            StreamClientResolve(
                stream = StreamClientResolveStream(
                    raw = StreamClientResolveRaw(
                        parsed = StreamClientResolveParsed(languages = parsedLanguages),
                    ),
                ),
            )
        } else {
            null
        },
    )

    @Test
    fun parsesMultiTrueFrenchAsMultiAudioFrenchWithoutPollutingSubtitles() {
        val item = stream(
            name = "Torrentio\n1080p",
            description = "Backrooms.2026.1080p.MULTi.TRUEFRENCH.WEB-DL.x264-GROUP\n👤 84 💾 4.2 GB",
        )
        val info = parseStreamLanguages(item)

        assertTrue(info.isMultiAudio)
        assertEquals(listOf(MediaFlagType.FR), info.audioLanguages.map { it.flagType })
        assertEquals(listOf("FR"), info.audioLanguages.map { it.code })
        assertTrue(info.subtitleLanguages.isEmpty())
        assertFalse(info.hasEmbeddedSubtitles)
    }

    @Test
    fun parsesDualLatEngIntoLatamMxAndEnglishUsAudioTracks() {
        val item = stream(
            name = "Torrentio\n1080p",
            description = "Dune.Part.Two.2024.1080p.DUAL.LAT.ENG.BluRay.x264.mkv",
        )
        val info = parseStreamLanguages(item)

        assertTrue(info.isDualAudio)
        assertFalse(info.isMultiAudio)
        assertEquals(listOf("LAT", "EN"), info.audioLanguages.map { it.code })
        assertEquals(listOf(MediaFlagType.MX, MediaFlagType.US), info.audioLanguages.map { it.flagType })
        assertTrue(info.subtitleLanguages.isEmpty())
    }

    @Test
    fun parsesVostfrAsFrenchSubtitlesOnlyAndUsesOriginalLanguageForAudio() {
        val item = stream(
            name = "Torrentio\n1080p",
            description = "Attack.on.Titan.S01E01.1080p.VOSTFR.WEB-DL.x264.mkv",
        )

        val withoutOriginal = parseStreamLanguages(item)
        assertTrue(withoutOriginal.audioLanguages.isEmpty(), "VOSTFR must never pollute audio languages")
        assertEquals(listOf(MediaFlagType.FR), withoutOriginal.subtitleLanguages.map { it.flagType })
        assertTrue(withoutOriginal.hasEmbeddedSubtitles)

        val withOriginal = parseStreamLanguages(item, originalLanguage = "ja")
        assertEquals(listOf(MediaFlagType.JP), withOriginal.audioLanguages.map { it.flagType })
        assertTrue(withOriginal.audioLanguages.single().isOriginal)
        assertEquals(listOf(MediaFlagType.FR), withOriginal.subtitleLanguages.map { it.flagType })
    }

    @Test
    fun parsesTorrentioEmojiFlagsIntoDistinctVectorFlags() {
        val item = stream(
            name = "Torrentio\n4K HDR",
            description = "Backrooms.2026.2160p.WEB-DL.mkv\n👤 312 💾 14.2 GB ⚙️ YTS\n🇬🇧 / 🇲🇽 / 🇫🇷",
        )
        val info = parseStreamLanguages(item)

        assertTrue(info.isMultiAudio)
        assertEquals(
            listOf(MediaFlagType.GB, MediaFlagType.MX, MediaFlagType.FR),
            info.audioLanguages.map { it.flagType },
        )
        assertEquals(listOf("EN", "LAT", "FR"), info.audioLanguages.map { it.code })
        assertTrue(info.subtitleLanguages.isEmpty())
    }

    @Test
    fun separatesExplicitAudioAndSubtitlesLinesAndInlineEmojiSections() {
        val labeled = stream(
            name = "Comet 1080p",
            description = "Movie.2025.1080p.WEB-DL\nAudio: EN, ES-MX\nSubtitles: EN, ES, FR",
        )
        val labeledInfo = parseStreamLanguages(labeled)
        assertEquals(listOf("EN", "LAT"), labeledInfo.audioLanguages.map { it.code })
        assertEquals(listOf("EN", "ES", "FR"), labeledInfo.subtitleLanguages.map { it.code })
        assertTrue(labeledInfo.hasEmbeddedSubtitles)

        val emojiSeparated = stream(
            name = "AIOStreams 4K",
            description = "🔊 🇬🇧 / 🇲🇽 | 💬 🇪🇸 / 🇫🇷 / 🇩🇪",
        )
        val emojiInfo = parseStreamLanguages(emojiSeparated)
        assertEquals(listOf(MediaFlagType.GB, MediaFlagType.MX), emojiInfo.audioLanguages.map { it.flagType })
        assertEquals(
            listOf(MediaFlagType.ES, MediaFlagType.FR, MediaFlagType.DE),
            emojiInfo.subtitleLanguages.map { it.flagType },
        )
    }

    @Test
    fun subtitleOnlyMarkersNeverPolluteAudioOrMultiAudio() {
        val espSub = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.ESPSUB.WEB-DL.mkv"),
        )
        assertTrue(espSub.audioLanguages.isEmpty())
        assertEquals(listOf("ES"), espSub.subtitleLanguages.map { it.code })
        assertTrue(espSub.hasEmbeddedSubtitles)
        assertFalse(espSub.isMultiAudio)

        val latSub = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.SUB.LAT.x264.mkv"),
        )
        assertTrue(latSub.audioLanguages.isEmpty())
        assertEquals(listOf(MediaFlagType.MX), latSub.subtitleLanguages.map { it.flagType })

        val multiSub = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.MULTISUB.WEB-DL.mkv"),
        )
        assertTrue(multiSub.audioLanguages.isEmpty())
        assertFalse(multiSub.isMultiAudio, "MULTISUB must not trigger isMultiAudio")
        assertTrue(multiSub.isMultiSubtitles)
        assertTrue(multiSub.hasEmbeddedSubtitles)

        val hindiWithEsub = parseStreamLanguages(
            stream(description = "Bollywood.Hit.2025.1080p.Hindi.ESub.x264.mkv"),
        )
        assertEquals(listOf(MediaFlagType.IN), hindiWithEsub.audioLanguages.map { it.flagType })
        assertEquals(listOf(MediaFlagType.US), hindiWithEsub.subtitleLanguages.map { it.flagType })

        val hardsub = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.HC.HARDSUB.mkv"),
        )
        assertTrue(hardsub.audioLanguages.isEmpty())
        assertTrue(hardsub.hasEmbeddedSubtitles)
    }

    @Test
    fun parsesExternalStreamSubtitlesAndStremioJsonSubtitlesField() {
        val jsonPayload = """
            {
              "streams": [
                {
                  "name": "Direct 1080p",
                  "title": "Backrooms.2026.1080p.ENG.mkv",
                  "url": "https://cdn.example.com/backrooms.mp4",
                  "subtitles": [
                    { "id": "1", "url": "https://cdn.example.com/en.vtt", "lang": "eng" },
                    { "id": "2", "url": "https://cdn.example.com/es-mx.vtt", "lang": "es-MX", "name": "Spanish (LATAM)" },
                    { "id": "3", "url": "https://cdn.example.com/pt-br.vtt", "language": "pt-BR" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsedStreams = StreamParser.parse(jsonPayload, addonName = "TestAddon", addonId = "addon:test")
        assertEquals(1, parsedStreams.size)
        assertEquals(3, parsedStreams.single().externalSubtitles.size)

        val info = parseStreamLanguages(parsedStreams.single())
        assertEquals(listOf(MediaFlagType.US), info.audioLanguages.map { it.flagType })
        assertEquals(
            listOf(MediaFlagType.US, MediaFlagType.MX, MediaFlagType.BR),
            info.subtitleLanguages.map { it.flagType },
        )
        assertTrue(info.hasEmbeddedSubtitles)
    }

    @Test
    fun distinguishesRegionalVariantsAndAvoidsDuplicates() {
        val latamCompound = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.SPANISH.LATINO.WEB-DL.mkv"),
        )
        assertEquals(listOf("LAT"), latamCompound.audioLanguages.map { it.code })
        assertEquals(listOf(MediaFlagType.MX), latamCompound.audioLanguages.map { it.flagType })

        val bothSpanish = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.CASTELLANO.LATINO.mkv"),
        )
        assertEquals(listOf("LAT", "ES"), bothSpanish.audioLanguages.map { it.code }.sortedBy { if (it == "LAT") 0 else 1 })

        val ptBr = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.DUBLADO.PT-BR.mkv"),
        )
        assertEquals(listOf(MediaFlagType.BR), ptBr.audioLanguages.map { it.flagType })
        assertEquals(listOf("PT-BR"), ptBr.audioLanguages.map { it.code })

        val dedupedEnglish = parseStreamLanguages(
            stream(
                name = "🇺🇸 English",
                description = "Movie.2025.1080p.ENG.ENGLISH.mkv",
                filename = "Movie.2025.1080p.EN-US.mkv",
            ),
        )
        assertEquals(1, dedupedEnglish.audioLanguages.size)
        assertEquals("EN", dedupedEnglish.audioLanguages.single().code)
    }

    @Test
    fun resistsFalsePositivesOnRegularReleaseNames() {
        val item = stream(
            name = "Torrentio\n1080p",
            description = "The.Avengers.Into.The.Dark.2012.1080p.WEB-DL.DDP5.1.Atmos.H.264-NOGRP.mkv\n👤 99 💾 5.1 GB",
            filename = "The.Avengers.Into.The.Dark.2012.1080p.WEB-DL.DDP5.1.H264-NOGRP.mkv",
        )
        val info = parseStreamLanguages(item)

        assertTrue(info.audioLanguages.isEmpty(), "Expected no false audio hits, got: ${info.audioLanguages}")
        assertTrue(info.subtitleLanguages.isEmpty(), "Expected no false subtitle hits, got: ${info.subtitleLanguages}")
        assertFalse(info.isMultiAudio)
        assertFalse(info.isDualAudio)
        assertFalse(info.hasEmbeddedSubtitles)
    }

    @Test
    fun parsesGermanDlAndPreParsedResolverLanguagesAndGlobalEmojiFlags() {
        val germanDl = parseStreamLanguages(
            stream(description = "Movie.2025.1080p.German.DL.BluRay.x264.mkv"),
        )
        assertEquals(listOf(MediaFlagType.DE), germanDl.audioLanguages.map { it.flagType })
        assertTrue(germanDl.isDualAudio)

        val resolverParsed = parseStreamLanguages(
            stream(
                name = "AIOStreams",
                description = "Movie.2025.2160p.mkv",
                parsedLanguages = listOf("Multi", "Japanese", "Korean"),
            ),
        )
        assertTrue(resolverParsed.isMultiAudio)
        assertEquals(listOf(MediaFlagType.JP, MediaFlagType.KR), resolverParsed.audioLanguages.map { it.flagType })

        val globalEmojis = parseStreamLanguages(
            stream(description = "🇯🇵 / 🇰🇷 / 🇨🇳 / 🇷🇺 / 🇮🇳 / 🇵🇱 / 🇹🇷 / 🇸🇦 / 🇳🇱 / 🇸🇪"),
        )
        assertEquals(
            listOf(
                MediaFlagType.JP,
                MediaFlagType.KR,
                MediaFlagType.CN,
                MediaFlagType.RU,
                MediaFlagType.IN,
                MediaFlagType.PL,
                MediaFlagType.TR,
                MediaFlagType.SA,
                MediaFlagType.NL,
                MediaFlagType.SE,
            ),
            globalEmojis.audioLanguages.map { it.flagType },
        )
    }

    @Test
    fun resolvesMetadataOriginalLanguagesIncludingCommaSeparatedLists() {
        val en = resolveMediaLanguageBadge("en")
        assertNotNull(en)
        assertEquals(MediaFlagType.US, en.flagType)
        assertEquals("English", en.displayName)

        val ja = resolveMediaLanguageBadge("ja")
        assertNotNull(ja)
        assertEquals(MediaFlagType.JP, ja.flagType)
        assertEquals("Japanese", ja.displayName)

        val lat = resolveMediaLanguageBadge("es-MX")
        assertNotNull(lat)
        assertEquals(MediaFlagType.MX, lat.flagType)

        val multi = resolveMediaLanguageBadges("English, Spanish, French")
        assertEquals(
            listOf(MediaFlagType.US, MediaFlagType.ES, MediaFlagType.FR),
            multi.map { it.flagType },
        )
    }
}
