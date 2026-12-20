package com.example.comeback.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ShrinkSource { LLM, FALLBACK, MEDICAL_BYPASS }

data class ShrunkGoal(
    val twoMin: String,
    val thirtySec: String,
    val source: ShrinkSource,
)

@Serializable
private data class ShrinkResponse(
    @SerialName("two_min") val twoMin: String? = null,
    @SerialName("thirty_sec") val thirtySec: String? = null,
    val fallback: Boolean? = null,
)

private val strictJson = Json {
    ignoreUnknownKeys = true
    isLenient = false
}

private class KeywordRule(
    val pattern: Regex,
    val twoMin: String,
    val thirtySec: String,
)

object GoalShrinker {

    val MEDICAL_REGEX = Regex(
        """\b(pill|pills|medicine|medication|meds|tablet|tablets|capsule|dose|dosage|insulin|inhaler|syrup|injection|prescription)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val BANNED_REGEX = Regex(
        """\b(streak|missed|sorry|catch up|try to|remember|yesterday|don't forget)\b|\bjust\s+""",
        RegexOption.IGNORE_CASE,
    )

    private val INTEGER_REGEX = Regex("""\d+""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val NON_WORD_REGEX = Regex("""[^\p{L}\p{N}]+""")

    private const val MAX_CHARS = 52
    private const val MAX_WORDS = 8

    private val KEYWORD_RULES = listOf(
        KeywordRule(
            Regex("""\b(study|read|book|exam|revise|notes|pdf|padh\w*)\b""", RegexOption.IGNORE_CASE),
            "Open notes and read 1 paragraph",
            "Place your book open on the desk",
        ),
        KeywordRule(
            Regex("""\b(code|coding|build|write|draft|blog|design)\b""", RegexOption.IGNORE_CASE),
            "Open the file and type 2 lines",
            "Open the project window on screen",
        ),
        KeywordRule(
            Regex("""\b(run|walk|gym|workout|yoga|stretch|exercise)\b""", RegexOption.IGNORE_CASE),
            "Step outside and walk for 2 minutes",
            "Put your shoes next to the door",
        ),
        KeywordRule(
            Regex("""\b(meditate|breathe|journal|sleep|pray)\b""", RegexOption.IGNORE_CASE),
            "Sit quietly for 5 slow breaths",
            "Sit upright and put phone face down",
        ),
        KeywordRule(
            Regex("""\b(clean|room|desk|laundry|dishes)\b""", RegexOption.IGNORE_CASE),
            "Clear 3 items off one surface",
            "Pick up 1 item and put it away",
        ),
        KeywordRule(
            Regex("""\b(water|cook|eat|diet|sugar|meal)\b""", RegexOption.IGNORE_CASE),
            "Pour and drink 1 glass of water",
            "Set a filled glass on the counter",
        ),
    )

    private const val CATCH_ALL_TWO_MIN = "Spend 2 minutes on the first step"
    private const val CATCH_ALL_THIRTY_SEC = "Set out 1 item needed to start"

    /**
     * Shrinks a goal once, at save time. The result is meant to be cached in Room.
     * [callModel] talks to a backend proxy (temperature 0.2); it is never given an API key by the app.
     */
    suspend fun shrinkGoalOnce(
        goalText: String,
        timeoutMs: Long = 2_500L,
        callModel: (suspend (String) -> String)? = null,
    ): ShrunkGoal {
        val cleanedGoal = goalText.trim()

        if (MEDICAL_REGEX.containsMatchIn(cleanedGoal)) {
            return ShrunkGoal(cleanedGoal, cleanedGoal, ShrinkSource.MEDICAL_BYPASS)
        }
        if (callModel == null || cleanedGoal.isEmpty()) {
            return fallbackShrink(cleanedGoal)
        }

        val raw: String? = try {
            withTimeoutOrNull(timeoutMs) { callModel(buildShrinkPrompt(cleanedGoal)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fallbackShrink(cleanedGoal)
        }
        if (raw == null) return fallbackShrink(cleanedGoal)

        return parseAndValidate(raw) ?: fallbackShrink(cleanedGoal)
    }

    fun buildShrinkPrompt(goal: String): String = """
        You shrink a habit goal into a tiny restart step for someone returning after a gap.
        Write in the same language and script as the goal (if it is Hinglish in Roman Hindi, answer in Hinglish in Roman Hindi).
        Reply with JSON only, no markdown, exactly these keys:
        {"two_min": "...", "thirty_sec": "..."}
        Rules:
        - two_min: a concrete action that takes about 2 minutes.
        - thirty_sec: a smaller physical setup action that takes about 30 seconds and differs from two_min.
        - Each value: at most 8 words and at most 52 characters.
        - Use no number larger than 2.
        - Never mention streaks, missed days, guilt, apologies, or catching up. Do not use the words "just", "try to", "remember" or "yesterday".
        - If you cannot do this safely, reply {"fallback": true}.
        Goal: $goal
    """.trimIndent()

    fun fallbackShrink(goal: String): ShrunkGoal {
        val cleaned = goal.trim()
        for (rule in KEYWORD_RULES) {
            if (rule.pattern.containsMatchIn(cleaned)) {
                return ShrunkGoal(rule.twoMin, rule.thirtySec, ShrinkSource.FALLBACK)
            }
        }
        return ShrunkGoal(CATCH_ALL_TWO_MIN, CATCH_ALL_THIRTY_SEC, ShrinkSource.FALLBACK)
    }

    internal fun parseAndValidate(raw: String): ShrunkGoal? {
        val parsed = try {
            strictJson.decodeFromString<ShrinkResponse>(raw.trim())
        } catch (e: Exception) {
            return null
        }
        if (!isValidShrink(parsed.twoMin, parsed.thirtySec, parsed.fallback)) return null
        return ShrunkGoal(parsed.twoMin!!.trim(), parsed.thirtySec!!.trim(), ShrinkSource.LLM)
    }

    internal fun isValidShrink(twoMin: String?, thirtySec: String?, fallback: Boolean?): Boolean {
        if (fallback == true) return false
        val a = twoMin?.trim().orEmpty()
        val b = thirtySec?.trim().orEmpty()
        if (a.isEmpty() || b.isEmpty()) return false

        for (s in listOf(a, b)) {
            if (s.length > MAX_CHARS) return false
            if (s.split(WHITESPACE_REGEX).size > MAX_WORDS) return false
            if (BANNED_REGEX.containsMatchIn(s)) return false
            val hasBigNumber = INTEGER_REGEX.findAll(s).any { match ->
                val n = match.value.toLongOrNull()
                n == null || n > 2L
            }
            if (hasBigNumber) return false
        }
        return normalize(a) != normalize(b)
    }

    private fun normalize(s: String): String =
        s.lowercase().replace(NON_WORD_REGEX, " ").trim()
}
