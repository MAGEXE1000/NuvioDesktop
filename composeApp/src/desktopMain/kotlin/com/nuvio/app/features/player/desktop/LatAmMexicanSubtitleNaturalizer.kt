package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.SubtitleSyncCue
import java.util.Locale

internal object LatAmMexicanSubtitleNaturalizer {
    private val leadingHtmlTagRegex = Regex("""^(?:\s*<(?:i|b|u|em|strong|font\b[^>]*)>)+""", RegexOption.IGNORE_CASE)
    private val trailingHtmlTagRegex = Regex("""(?:</(?:i|b|u|em|strong|font)>\s*)+$""", RegexOption.IGNORE_CASE)
    private val assOverrideRegex = Regex("""\{[^}]*\}""")
    private val htmlTagRegex = Regex("""</?(?:i|b|u|em|strong|font\b[^>]*)>""", RegexOption.IGNORE_CASE)
    private val multiSpaceRegex = Regex("""[ \t]{2,}""")
    private val spaceBeforePunctRegex = Regex("""\s+([,.;:!?…])""")
    private val openQuestionSpaceRegex = Regex("""¿\s+""")
    private val openExclaimSpaceRegex = Regex("""¡\s+""")

    private data class WordRule(
        val pattern: Regex,
        val replacement: String,
    )

    private fun wordRule(rawPattern: String, replacement: String): WordRule =
        WordRule(
            pattern = Regex("""(?<![\p{L}\p{N}_])($rawPattern)(?![\p{L}\p{N}_])""", RegexOption.IGNORE_CASE),
            replacement = replacement,
        )

    private val castilianRules: List<WordRule> = listOf(
        // Vosotros verbs -> LatAm ustedes verbs
        wordRule("estáis", "están"),
        wordRule("tenéis", "tienen"),
        wordRule("habéis", "han"),
        wordRule("podéis", "pueden"),
        wordRule("queréis", "quieren"),
        wordRule("sabéis", "saben"),
        wordRule("decís", "dicen"),
        wordRule("hacéis", "hacen"),
        wordRule("venís", "vienen"),
        wordRule("sentís", "sienten"),
        wordRule("creéis", "creen"),
        wordRule("necesitáis", "necesitan"),
        wordRule("pensáis", "piensan"),
        wordRule("entendéis", "entienden"),
        wordRule("lleváis", "llevan"),
        wordRule("dejáis", "dejan"),
        wordRule("habláis", "hablan"),
        wordRule("miráis", "miran"),
        wordRule("esperáis", "esperan"),
        wordRule("encontráis", "encuentran"),
        wordRule("recordáis", "recuerdan"),
        wordRule("buscáis", "buscan"),
        wordRule("conocéis", "conocen"),
        wordRule("vais", "van"),
        wordRule("sois", "son"),
        wordRule("veis", "ven"),
        wordRule("dais", "dan"),
        // Vosotros pronouns & possessives -> ustedes
        wordRule("vosotros", "ustedes"),
        wordRule("vosotras", "ustedes"),
        wordRule("vuestros", "sus"),
        wordRule("vuestras", "sus"),
        wordRule("vuestro", "su"),
        wordRule("vuestra", "su"),
        wordRule("os digo", "les digo"),
        wordRule("os pido", "les pido"),
        wordRule("os doy", "les doy"),
        wordRule("os aseguro", "les aseguro"),
        wordRule("os juro", "les juro"),
        wordRule("os aviso", "les aviso"),
        wordRule("os prometo", "les prometo"),
        wordRule("os veo", "los veo"),
        wordRule("os ayudo", "les ayudo"),
        wordRule("os vais", "se van"),
        wordRule("os quedáis", "se quedan"),
        wordRule("os sentís", "se sienten"),
        wordRule("os encontráis", "se encuentran"),
        wordRule("decidme", "díganme"),
        wordRule("decidle", "díganle"),
        wordRule("mirad", "miren"),
        wordRule("escuchad", "escuchen"),
        wordRule("esperad", "esperen"),
        wordRule("venid", "vengan"),
        wordRule("callad", "cállense"),
        wordRule("marchaos", "váyanse"),
        // Everyday Mexican / LatAm vocabulary over Spain Spanish
        wordRule("ordenadores", "computadoras"),
        wordRule("ordenador", "computadora"),
        wordRule("móviles", "celulares"),
        wordRule("móvil", "celular"),
        wordRule("coches", "carros"),
        wordRule("coche", "carro"),
        wordRule("conducir", "manejar"),
        wordRule("conduciendo", "manejando"),
        wordRule("conduce", "maneja"),
        wordRule("conduzco", "manejo"),
        wordRule("conduces", "manejas"),
        wordRule("conducimos", "manejamos"),
        wordRule("conducen", "manejan"),
        wordRule("gafas", "lentes"),
        wordRule("patatas fritas", "papas fritas"),
        wordRule("patatas", "papas"),
        wordRule("patata", "papa"),
        wordRule("zumos", "jugos"),
        wordRule("zumo", "jugo"),
        wordRule("chaquetas", "chamarras"),
        wordRule("chaqueta", "chamarra"),
        wordRule("camisetas", "playeras"),
        wordRule("camiseta", "playera"),
        wordRule("compañero de piso", "roomie"),
        wordRule("compañera de piso", "roomie"),
        wordRule("coger el teléfono", "contestar el teléfono"),
        wordRule("coge el teléfono", "contesta el teléfono"),
        wordRule("coger un taxi", "agarrar un taxi"),
        wordRule("coge un taxi", "agarra un taxi"),
        wordRule("coger el autobús", "tomar el camión"),
        wordRule("coger el tren", "tomar el tren"),
        wordRule("coger el metro", "tomar el metro"),
        wordRule("autobuses", "camiones"),
        wordRule("autobús", "camión"),
        wordRule("aparcar", "estacionar"),
        wordRule("aparco", "estaciono"),
        wordRule("aparca", "estaciona"),
        wordRule("aparcamos", "estacionamos"),
        wordRule("aparcan", "estacionan"),
        wordRule("aparcamiento", "estacionamiento"),
        wordRule("gilipollas", "idiota"),
        wordRule("capullo", "imbécil"),
        wordRule("joder", "carajo"),
        wordRule("hostia", "demonios"),
        wordRule("flipando", "alucinando"),
        wordRule("flipar", "alucinar"),
        wordRule("currando", "chambeando"),
        wordRule("currar", "chambear"),
        wordRule("mola mucho", "está bien chido"),
        wordRule("mola", "está chido"),
        wordRule("guay", "chido"),
        wordRule("vale", "sale"),
        // Stiff dubbing / textbook phrasing -> natural spoken LatAm
        wordRule("por supuesto", "claro"),
        wordRule("de acuerdo", "está bien"),
        wordRule("me temo que", "creo que"),
        wordRule("no me cabe duda", "estoy seguro"),
        wordRule("qué infierno", "qué demonios"),
        wordRule("no me importa un comino", "no me importa nada"),
        wordRule("¿me estás tomando el pelo?", "¿me estás cotorreando?"),
    )

    private val spainTioFillerRegex = Regex("""(?<=,\s)tío(?=[.!?,]|$)|(?<=^¡?\s?)oye,\s*tío\b""", RegexOption.IGNORE_CASE)

    fun naturalize(sourceText: String, translatedEs: String): String {
        val raw = translatedEs.trim()
        if (raw.isEmpty()) return ""

        val leadingTags = leadingHtmlTagRegex.find(raw)?.value.orEmpty()
        val withoutLeading = raw.removePrefix(leadingTags)
        val trailingTags = trailingHtmlTagRegex.find(withoutLeading)?.value.orEmpty()
        val core = withoutLeading.removeSuffix(trailingTags).trim()

        val lines = core.split('\n')
        val srcLines = sourceText.trim().split('\n')
        val naturalizedLines = lines.mapIndexed { idx, line ->
            val srcLine = srcLines.getOrElse(idx) { srcLines.firstOrNull().orEmpty() }
            naturalizeSingleLine(srcLine, line)
        }

        val joined = if (naturalizedLines.size == 1) {
            wrapSubtitleLine(naturalizedLines.single())
        } else {
            naturalizedLines.joinToString("\n")
        }
        return "$leadingTags$joined$trailingTags".trim()
    }

    private fun naturalizeSingleLine(sourceLine: String, esLine: String): String {
        var text = esLine.trim()
        if (text.isEmpty()) return ""

        val hadDash = text.startsWith("- ") || text.startsWith("-")
        if (hadDash) {
            text = text.removePrefix("-").trimStart()
        }

        val srcClean = assOverrideRegex.replace(htmlTagRegex.replace(sourceLine, ""), "").trim().lowercase(Locale.ROOT)
        val esClean = assOverrideRegex.replace(htmlTagRegex.replace(text, ""), "").trim()

        val conversationalOverride = matchConversationalEnglishIdiom(srcClean, esClean)
        if (conversationalOverride != null) {
            text = conversationalOverride
        } else {
            for (rule in castilianRules) {
                text = rule.pattern.replace(text) { m ->
                    preserveCase(m.value, rule.replacement)
                }
            }
            text = spainTioFillerRegex.replace(text) { m ->
                if (m.value.contains("oye", ignoreCase = true)) {
                    preserveCase("oye", "oye")
                } else {
                    preserveCase(m.value, "amigo")
                }
            }
            text = normalizeStiffExclamations(srcClean, text)
        }

        text = multiSpaceRegex.replace(text, " ")
        text = spaceBeforePunctRegex.replace(text, "$1")
        text = openQuestionSpaceRegex.replace(text, "¿")
        text = openExclaimSpaceRegex.replace(text, "¡")
        text = text.trim()

        return if (hadDash) "- $text" else text
    }

    private fun matchConversationalEnglishIdiom(srcClean: String, esClean: String): String? {
        val strippedSrc = srcClean.trimEnd('.', '!', '?', ' ')
        return when (strippedSrc) {
            "no way" -> "¡No manches!"
            "are you kidding me", "are you serious", "you're kidding me" -> "¿Es neta?"
            "for real" -> "¿Neta?"
            "my bad" -> "Mala mía."
            "aw man", "oh man", "aw, man", "oh, man" -> "¡Chale!"
            "hang on", "hold on" -> "Aguanta."
            "whatever" -> "Como sea."
            "never mind", "nevermind" -> "Olvídalo."
            "come on" -> if (esClean.length <= 16) "¡Ándale!" else null
            "what the hell", "what the heck" -> "¿Qué demonios?"
            "what the fuck" -> "¿Qué chingados?"
            "holy shit", "holy crap" -> "¡No manches!"
            else -> null
        }
    }

    private fun normalizeStiffExclamations(srcClean: String, text: String): String {
        var out = text
        out = out.replace(Regex("""¡(?:Rayos|Diantres|Recórcholis|Córcholis|Cielos|Caramba)!""", RegexOption.IGNORE_CASE)) {
            if (srcClean.contains("fuck") || srcClean.contains("shit")) "¡Maldita sea!" else "¡No manches!"
        }
        out = out.replace(Regex("""\bDe ninguna manera(?=[.!]?$)""", RegexOption.IGNORE_CASE), "¡Ni de chiste")
        if (out.endsWith("¡Ni de chiste")) out += "!"
        return out
    }

    private fun preserveCase(sample: String, replacement: String): String {
        val letters = sample.filter(Char::isLetter)
        return when {
            letters.isNotEmpty() && letters.all(Char::isUpperCase) -> replacement.uppercase(Locale.ROOT)
            letters.firstOrNull()?.isUpperCase() == true ->
                replacement.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            else -> replacement
        }
    }

    internal fun wrapSubtitleLine(line: String, maxCharsPerLine: Int = 44): String {
        val trimmed = line.trim()
        if (trimmed.length <= maxCharsPerLine) return trimmed
        // Avoid wrapping across HTML tags or dialogue dashes awkwardly
        val plain = htmlTagRegex.replace(trimmed, "")
        if (plain.length <= maxCharsPerLine || trimmed.indexOf('<') >= 0) return trimmed

        val mid = trimmed.length / 2
        var bestSplit = -1
        var bestDist = Int.MAX_VALUE
        for (i in 1 until trimmed.lastIndex) {
            if (trimmed[i] == ' ') {
                val dist = kotlin.math.abs(i - mid)
                if (dist < bestDist) {
                    bestDist = dist
                    bestSplit = i
                }
            }
        }
        if (bestSplit <= 8 || trimmed.length - bestSplit <= 8) return trimmed
        return trimmed.substring(0, bestSplit).trimEnd() + "\n" + trimmed.substring(bestSplit + 1).trimStart()
    }

    fun formatSrtTimestampMs(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe % 3_600_000L) / 60_000L
        val seconds = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun serializeSrt(
        cues: List<SubtitleSyncCue>,
        translatedTexts: Array<String?>,
    ): String {
        val sb = StringBuilder(cues.size * 64)
        var cueNum = 1
        for (i in cues.indices) {
            val cue = cues[i]
            val start = cue.startTimeMs.coerceAtLeast(0L)
            val end = cue.endTimeMs.coerceAtLeast(start + 250L)
            val body = (translatedTexts.getOrNull(i)?.takeIf { it.isNotBlank() } ?: cue.text).trim()
            if (body.isEmpty()) continue
            sb.append(cueNum++)
                .append('\n')
                .append(formatSrtTimestampMs(start))
                .append(" --> ")
                .append(formatSrtTimestampMs(end))
                .append('\n')
                .append(body)
                .append("\n\n")
        }
        return sb.toString()
    }
}
