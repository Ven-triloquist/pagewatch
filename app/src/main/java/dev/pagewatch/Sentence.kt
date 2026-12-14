package dev.pagewatch

/**
 * Rule-based reading of a sentence like
 * "check voorbeeld.nl om de 15 minuten en vertel me wanneer 2 of meer beschikbaar zijn"
 * or "check example.com every 30 minutes and tell me when more than 3 are in stock".
 * No AI model: just patterns for English and Dutch.
 */
data class Parsed(val url: String?, val intervalMin: Int?, val op: Op?, val threshold: Int?)

object Sentence {
    private val numbers = mapOf(
        "een" to 1, "één" to 1, "eén" to 1, "twee" to 2, "drie" to 3, "vier" to 4, "vijf" to 5, "zes" to 6,
        "zeven" to 7, "acht" to 8, "negen" to 9, "tien" to 10,
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10,
    )
    private const val N = """\b(\d+|een|één|eén|twee|drie|vier|vijf|zes|zeven|acht|negen|tien|one|two|three|four|five|six|seven|eight|nine|ten)\b"""

    // Order matters: "niet meer dan" before "meer dan", "N of meer" before plain numbers.
    private val conditions: List<Pair<Regex, Op>> = listOf(
        Regex("""(niet meer dan|hoogstens|maximaal|maximum|at most|no more than|not more than)\s+$N""") to Op.LE,
        Regex("""$N\s+(of minder|or less|or fewer|en minder)""") to Op.LE,
        Regex("""(minstens|ten minste|tenminste|minimaal|minimum|at least)\s+$N""") to Op.GE,
        Regex("""$N\s+(of meer|or more|en meer|\+)""") to Op.GE,
        Regex("""(meer dan|more than|over|boven|greater than|above)\s+$N""") to Op.GT,
        Regex("""(minder dan|less than|fewer than|under|onder|below)\s+$N""") to Op.LT,
        Regex("""(precies|exact|exactly|gelijk aan|equal to)\s+$N""") to Op.EQ,
    )

    private val interval = Regex("""(om de|om het|elke|ieder[e]?|every|each)\s+(?:$N\s*)?(minuten|minuut|min|minutes|minute|uur|uren|hours|hour|kwartier|half uur|half hour)""")
    private val bareMinutes = Regex("""\b(\d+)\s*(minuten|minutes|min)\b""")
    private val url = Regex("""(https?://\S+)|\b((?:[a-z0-9-]+\.)+(?:nl|com|be|de|org|net|eu|io|uk|fr|es|it|info|shop|store|app|dev|[a-z]{2,6}))(/[^\s]*)?""")

    /** "... when the total changes" / "wanneer het aantal stijgt": compare with the previous check. */
    private fun changeOp(s: String): Op? = when {
        Regex("""\b(stijgt|toeneemt|omhoog gaat|hoger wordt|erbij komt|erbij komen|goes up|increases|rises)\b""").containsMatchIn(s) -> Op.RISES
        Regex("""\b(daalt|afneemt|omlaag gaat|lager wordt|eraf gaat|goes down|decreases|drops|falls)\b""").containsMatchIn(s) -> Op.FALLS
        Regex("""\b(verandert|veranderd|verandering|veranderingen|wijzigt|gewijzigd|wijziging|wijzigingen|changes?|changed)\b""").containsMatchIn(s) -> Op.CHANGES
        else -> null
    }

    private fun num(s: String?): Int? = s?.let { it.toIntOrNull() ?: numbers[it] }

    fun parse(sentence: String): Parsed {
        val s = sentence.lowercase().trim()
        if (s.isEmpty()) return Parsed(null, null, null, null)

        val u = url.find(s)?.let { m ->
            val full = m.groupValues[1].ifEmpty { "https://" + m.groupValues[2] + m.groupValues[3] }
            full.trimEnd('.', ',', ')', '!', '?')
        }

        var minutes: Int? = null
        interval.find(s)?.let { m ->
            val n = num(m.groupValues[2].ifEmpty { null })
            minutes = when (m.groupValues[3]) {
                "kwartier" -> 15 * (n ?: 1)
                "half uur", "half hour" -> 30
                "uur", "uren", "hour", "hours" -> 60 * (n ?: 1)
                else -> n ?: 15
            }
        }
        if (minutes == null) minutes = bareMinutes.find(s)?.groupValues?.get(1)?.toIntOrNull()

        var op: Op? = changeOp(s)
        var threshold: Int? = null
        if (op == null) for ((re, o) in conditions) {
            val m = re.find(s) ?: continue
            val n = m.groupValues.drop(1).firstNotNullOfOrNull { num(it) } ?: continue
            op = o; threshold = n
            break
        }
        // "... wanneer X weer beschikbaar is" / "when it is available" with no number: at least one.
        if (op == null && Regex("""\b(wanneer|zodra|when|as soon as|if)\b""").containsMatchIn(s)) {
            op = Op.GE; threshold = 1
        }
        return Parsed(u, minutes?.let(::snapInterval), op, threshold)
    }

    val intervals = listOf(15, 30, 60, 120, 240)

    /** Android runs periodic work at most every 15 minutes; snap to the choices the screen offers. */
    fun snapInterval(min: Int): Int = intervals.firstOrNull { it >= min } ?: intervals.last()

    /** Options whose label (or class name) appears in the sentence, e.g. "beschikbaar". */
    fun mentioned(sentence: String, options: List<Option>): List<Option> {
        val s = sentence.lowercase()
        if (s.isBlank()) return emptyList()
        return options.filter { o ->
            val words = listOf(o.label, o.key).map { it.lowercase().trim() }.filter { it.length >= 3 }
            words.any { w -> Regex("""(^|\W)${Regex.escape(w)}(\W|$)""").containsMatchIn(s) }
        }
    }
}
