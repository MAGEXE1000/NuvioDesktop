package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.AddonSubtitle
import com.nuvio.app.features.player.SubtitleLanguageMatching
import com.nuvio.app.features.player.SubtitleSyncCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopLatAmSubtitleTranslatorTest {

    @Test
    fun `subtitle language matching maps Mexican and LatAm variants to es-419 while keeping Spain es`() {
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("es-MX"))
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("es_mx"))
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("es-AR"))
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("es-CO"))
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("es-LATAM"))
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("Spanish (Mexico)"))
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("Español México"))
        assertEquals("es-419", SubtitleLanguageMatching.normalizeLanguageCode("Español Latino"))
        assertEquals("es", SubtitleLanguageMatching.normalizeLanguageCode("es-ES"))
        assertEquals("es", SubtitleLanguageMatching.normalizeLanguageCode("Spanish (Castellano)"))
        assertEquals(
            "es-419",
            SubtitleLanguageMatching.detectTrackLanguageVariant("spa", "Español (México)", null),
        )
    }

    @Test
    fun `naturalizer converts Spain vosotros and Castilianisms to natural Mexican LatAm Spanish`() {
        val vos = LatAmMexicanSubtitleNaturalizer.naturalize(
            sourceText = "How are you guys doing?",
            translatedEs = "¿Cómo estáis vosotros? ¿Tenéis el coche y el ordenador?",
        )
        assertTrue(vos.contains("están"), "expected 'están' in '$vos'")
        assertTrue(vos.contains("ustedes"), "expected 'ustedes' in '$vos'")
        assertTrue(vos.contains("Tienen"), "expected 'Tienen' in '$vos'")
        assertTrue(vos.contains("carro"), "expected 'carro' in '$vos'")
        assertTrue(vos.contains("computadora"), "expected 'computadora' in '$vos'")

        val slang = LatAmMexicanSubtitleNaturalizer.naturalize(
            sourceText = "Grab your phone and glasses.",
            translatedEs = "Coge el teléfono, el móvil y tus gafas.",
        )
        assertTrue(slang.contains("Contesta el teléfono"), "got: $slang")
        assertTrue(slang.contains("celular"), "got: $slang")
        assertTrue(slang.contains("lentes"), "got: $slang")
    }

    @Test
    fun `naturalizer upgrades stiff English idioms and preserves italics and dialogue dashes`() {
        val noWay = LatAmMexicanSubtitleNaturalizer.naturalize("No way!", "¡De ninguna manera!")
        assertEquals("¡No manches!", noWay)

        val formatted = LatAmMexicanSubtitleNaturalizer.naturalize(
            sourceText = "<i>- What the hell?</i>",
            translatedEs = "<i>- ¿Qué diablos?</i>",
        )
        assertTrue(formatted.startsWith("<i>- "), "expected preserved leading <i>- , got '$formatted'")
        assertTrue(formatted.endsWith("</i>"), "expected preserved trailing </i>, got '$formatted'")
    }

    @Test
    fun `planTranslationBatches starts at current playback timestamp then moves forward and wraps back`() {
        val cues = (0 until 75).map { idx ->
            SubtitleSyncCue(
                startTimeMs = idx * 4_000L,
                endTimeMs = idx * 4_000L + 3_000L,
                text = "Line $idx",
            )
        }
        // 160,000 ms -> cue #40 -> batch 1 covers 36..55 (batchSize = 20), then 56..74, then 0..35
        val batches = planTranslationBatches(cues = cues, currentPositionMs = 160_000L, batchSize = 20)
        assertEquals(36..55, batches.first())
        assertEquals(56..74, batches[1])

        val covered = batches.flatMap { it.toList() }
        assertEquals(cues.size, covered.size)
        assertEquals(cues.indices.toSet(), covered.toSet())
    }

    @Test
    fun `detectSubtitleAiProvider identifies Gemini Groq OpenRouter OpenAI and free fallback`() {
        assertEquals(SubtitleAiProvider.FREE_NATURAL, detectSubtitleAiProvider(""))
        assertEquals(SubtitleAiProvider.GEMINI, detectSubtitleAiProvider("AIzaSyDummyTestKey123"))
        assertEquals(SubtitleAiProvider.GROQ, detectSubtitleAiProvider("gsk_test123"))
        assertEquals(SubtitleAiProvider.OPENROUTER, detectSubtitleAiProvider("sk-or-v1-test123"))
        assertEquals(SubtitleAiProvider.OPENAI, detectSubtitleAiProvider("sk-proj-test123"))
    }

    @Test
    fun `pickTranslationSourceSubtitle prefers non-HI English over Spanish or HI tracks`() {
        val addons = listOf(
            AddonSubtitle(id = "es", url = "https://subs.test/es.srt", language = "es", display = "Spanish"),
            AddonSubtitle(id = "en_hi", url = "https://subs.test/en_hi.srt", language = "en", display = "English SDH", title = "English [CC]"),
            AddonSubtitle(id = "en_clean", url = "https://subs.test/en.srt", language = "en", display = "English"),
        )
        val picked = pickTranslationSourceSubtitle(lastExternalUrl = "https://subs.test/es.srt", addonSubtitles = addons)
        assertEquals("https://subs.test/en.srt" to "en", picked)

        val autosyncedEn = pickTranslationSourceSubtitle(
            lastExternalUrl = "C:/cache/autosync_eng.srt",
            addonSubtitles = addons,
        )
        assertEquals("C:/cache/autosync_eng.srt", autosyncedEn?.first)
        assertNotEquals("https://subs.test/es.srt", picked?.first)
    }

    @Test
    fun `shouldResetTranslationStateOnCancel resets translating and priority ready states only`() {
        assertTrue(shouldResetTranslationStateOnCancel(DesktopSubtitleTranslationPhase.TRANSLATING))
        assertTrue(shouldResetTranslationStateOnCancel(DesktopSubtitleTranslationPhase.PRIORITY_READY))
        assertTrue(!shouldResetTranslationStateOnCancel(DesktopSubtitleTranslationPhase.IDLE))
        assertTrue(!shouldResetTranslationStateOnCancel(DesktopSubtitleTranslationPhase.COMPLETED))
        assertTrue(!shouldResetTranslationStateOnCancel(DesktopSubtitleTranslationPhase.FAILED))
    }

    @Test
    fun `serializeSrt produces valid sequential SRT blocks with fallback for untranslated cues`() {
        val cues = listOf(
            SubtitleSyncCue(startTimeMs = 1_250L, endTimeMs = 3_500L, text = "First English line"),
            SubtitleSyncCue(startTimeMs = 65_000L, endTimeMs = 68_050L, text = "Second English line"),
        )
        val srt = LatAmMexicanSubtitleNaturalizer.serializeSrt(
            cues = cues,
            translatedTexts = arrayOf("Primera línea en español", null),
        )
        assertTrue(srt.contains("1\n00:00:01,250 --> 00:00:03,500\nPrimera línea en español"))
        assertTrue(srt.contains("2\n00:01:05,000 --> 00:01:08,050\nSecond English line"))
    }
}
