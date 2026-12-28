package com.example.jarvisroamie

import java.util.Calendar
import java.util.Locale
import kotlin.math.pow

/** A reminder parsed without touching Android, which keeps the parser unit-testable. */
data class ReminderRequest(
    val task: String,
    val remindAtMillis: Long
)

/**
 * Small, deterministic command helpers. These functions deliberately have no
 * Android dependencies so they can be exercised by plain JVM unit tests.
 */
object Commands {
    private val namePattern = Regex(
        "^(?:my name is|call me)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val preferencePattern = Regex(
        "^(?:remember that|remember|i like|i prefer)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val durationPattern = Regex(
        "(\\d+)\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?|days?)",
        RegexOption.IGNORE_CASE
    )

    private val clockPattern = Regex(
        "\\bat\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?",
        RegexOption.IGNORE_CASE
    )

    fun parseName(input: String): String? {
        val match = namePattern.find(input.trim()) ?: return null
        return match.groupValues[1].trim().take(40).ifBlank { null }
    }

    /** Returns a stable preference key and the complete fact to remember. */
    fun parsePreference(input: String): Pair<String, String>? {
        val match = preferencePattern.find(input.trim()) ?: return null
        val fact = match.groupValues[1].trim()
        if (fact.isBlank()) return null
        val key = fact
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .take(40)
        return (key.ifBlank { "preference" }) to fact
    }

    fun parseWebQuery(input: String): String? {
        val text = input.trim()
        val patterns = listOf(
            Regex("^(?:search the web for|search web for|google|wikipedia)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^what is (?:the )?(.+?)\\??$", RegexOption.IGNORE_CASE)
        )
        for (pattern in patterns) {
            val match = pattern.find(text) ?: continue
            val query = match.groupValues[1].trim().removeSuffix("?")
            if (query.isNotBlank()) return query
        }
        return null
    }

    fun parsePointTarget(input: String): String? {
        val match = Regex(
            "^(?:where is|point to|point at|find button|show me)\\s+(?:the\\s+)?(.+)$",
            RegexOption.IGNORE_CASE
        ).find(input.trim().trimEnd('?', '.', '!')) ?: return null
        return match.groupValues[1]
            .replace(Regex("\\s+button$", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { null }
    }

    fun parseClickTarget(input: String): String? {
        val match = Regex(
            "^(?:click|tap|press)\\s+(?:on\\s+)?(?:the\\s+)?(.+)$",
            RegexOption.IGNORE_CASE
        ).find(input.trim()) ?: return null
        return match.groupValues[1]
            .replace(Regex("\\s+button$", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { null }
    }

    fun parseOpenTarget(input: String): String? {
        val match = Regex(
            "^(?:open|launch)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(input.trim()) ?: return null
        return match.groupValues[1].trim().ifBlank { null }
    }

    /** Parse "remind me to … in 30 minutes" and "remind me … at 3 pm". */
    fun parseReminder(input: String, nowMillis: Long = System.currentTimeMillis()): ReminderRequest? {
        val text = input.trim()
        if (!Regex("^(?:remind me|reminder|remember to)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return null
        }
        var task = text.replace(
            Regex("^(?:remind me|reminder|remember to)\\s*(?:to\\s+)?", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        if (task.isBlank()) return null

        val duration = durationPattern.find(task)
        val delayMillis: Long?
        if (duration != null) {
            val amount = duration.groupValues[1].toLongOrNull() ?: return null
            val unit = duration.groupValues[2].lowercase(Locale.ROOT)
            delayMillis = when {
                unit.startsWith("sec") -> amount * 1_000L
                unit.startsWith("min") -> amount * 60_000L
                unit.startsWith("hour") || unit.startsWith("hr") -> amount * 3_600_000L
                unit.startsWith("day") -> amount * 86_400_000L
                else -> return null
            }
            task = task.removeRange(duration.range).trim()
            task = task.replace(Regex("\\b(?:in|for)\\s*$", RegexOption.IGNORE_CASE), "").trim()
        } else {
            delayMillis = null
        }

        val remindAt = if (delayMillis != null) {
            nowMillis + delayMillis.coerceAtLeast(1_000L)
        } else {
            val clock = clockPattern.find(task) ?: return null
            nextClockMillis(clock, nowMillis) ?: return null
        }
        task = task.replace(clockPattern, "").trim()
        task = task.replace(Regex("\\s+"), " ").trim()
        if (task.isBlank()) return null
        return ReminderRequest(task, remindAt)
    }

    private fun nextClockMillis(match: MatchResult, nowMillis: Long): Long? {
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].ifBlank { "0" }.toIntOrNull() ?: return null
        val meridiem = match.groupValues[3].lowercase(Locale.ROOT)
        if (minute !in 0..59 || hour !in 0..23 && meridiem.isBlank()) return null
        if (meridiem.isNotBlank()) {
            if (hour !in 1..12) return null
            if (meridiem == "pm" && hour != 12) hour += 12
            if (meridiem == "am" && hour == 12) hour = 0
        }
        val calendar = Calendar.getInstance().apply { timeInMillis = nowMillis }
        calendar.set(Calendar.HOUR_OF_DAY, hour)
        calendar.set(Calendar.MINUTE, minute)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        if (calendar.timeInMillis <= nowMillis) calendar.add(Calendar.DAY_OF_YEAR, 1)
        return calendar.timeInMillis
    }

    /**
     * Evaluate a small arithmetic expression without eval/script execution.
     * Supports + - * / %, parentheses, decimals and ^. Returns null on bad input.
     */
    fun evaluateMathExpression(expression: String): Double? {
        val parser = MathParser(expression)
        val value = parser.parse() ?: return null
        return if (value.isFinite()) value else null
    }

    private class MathParser(private val input: String) {
        private var index = 0

        fun parse(): Double? {
            if (input.isBlank() || input.length > 200) return null
            val value = parseExpression() ?: return null
            skipSpaces()
            return if (index == input.length) value else null
        }

        private fun parseExpression(): Double? {
            var value = parseTerm() ?: return null
            while (true) {
                skipSpaces()
                val operator = peek() ?: return value
                if (operator != '+' && operator != '-') return value
                index++
                val right = parseTerm() ?: return null
                value = if (operator == '+') value + right else value - right
            }
        }

        private fun parseTerm(): Double? {
            var value = parsePower() ?: return null
            while (true) {
                skipSpaces()
                val operator = peek() ?: return value
                if (operator != '*' && operator != '/' && operator != '%') return value
                index++
                val right = parsePower() ?: return null
                value = when (operator) {
                    '*' -> value * right
                    '/' -> if (right == 0.0) return null else value / right
                    else -> if (right == 0.0) return null else value % right
                }
            }
        }

        private fun parsePower(): Double? {
            var value = parseUnary() ?: return null
            skipSpaces()
            if (peek() == '^') {
                index++
                val exponent = parsePower() ?: return null
                value = value.pow(exponent)
            }
            return value
        }

        private fun parseUnary(): Double? {
            skipSpaces()
            return when (peek()) {
                '+' -> { index++; parseUnary() }
                '-' -> { index++; parseUnary()?.let { -it } }
                else -> parsePrimary()
            }
        }

        private fun parsePrimary(): Double? {
            skipSpaces()
            if (peek() == '(') {
                index++
                val value = parseExpression() ?: return null
                skipSpaces()
                if (peek() != ')') return null
                index++
                return value
            }
            val start = index
            var dots = 0
            while (index < input.length) {
                val char = input[index]
                if (char.isDigit()) index++
                else if (char == '.' && dots == 0) { dots++; index++ }
                else break
            }
            if (start == index) return null
            return input.substring(start, index).toDoubleOrNull()
        }

        private fun skipSpaces() {
            while (index < input.length && input[index].isWhitespace()) index++
        }

        private fun peek(): Char? = input.getOrNull(index)
    }
}

fun evaluateMathExpression(expression: String): Double? = Commands.evaluateMathExpression(expression)
fun parseReminder(input: String, nowMillis: Long = System.currentTimeMillis()): ReminderRequest? =
    Commands.parseReminder(input, nowMillis)
