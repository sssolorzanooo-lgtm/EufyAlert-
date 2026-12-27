package com.example.notifications

import com.example.data.AppIconKey
import com.example.data.AppRuleEntity
import com.example.data.CameraPriorityEntity
import com.example.data.CameraPriorityMatcher
import java.util.Locale

/**
 * Decides whether a real Eufy notification should be captured and bundled,
 * or left completely untouched for the Eufy app (not captured, saved, delayed,
 * changed, or dismissed).
 */
object EufyNotificationFilter {

    /**
     * Default editable trigger words for bundling real Eufy notifications.
     */
    val DEFAULT_TRIGGER_WORDS: List<String> = listOf(
        "human",
        "person",
        "someone",
        "stranger",
        "ringing",
        "spotted",
        "pet",
        "vehicle"
    )

    /**
     * Safety words and phrases (whole words/phrases, case-insensitive).
     * Checked first: if any appear in a notification's title or text, the
     * notification is NEVER bundled even if it matches a device and trigger word.
     */
    val SAFETY_BLOCKED_WORDS_AND_PHRASES: List<String> = listOf(
        "alarm",
        "alarms",
        "siren",
        "triggered",
        "tamper",
        "smoke",
        "carbon monoxide",
        "intruder",
        "emergency"
    )

    private val whitespaceRegex = Regex("\\s+")

    private val safetyPhraseRegexes: List<Regex> =
        SAFETY_BLOCKED_WORDS_AND_PHRASES.map(::compileWholePhraseRegex)

    fun isEufyRule(rule: AppRuleEntity, packageName: String): Boolean =
        rule.iconKey == AppIconKey.EUFY ||
            packageName.equals("com.oceanwing.battery.cam", ignoreCase = true) ||
            rule.id == "rule_eufy"

    fun normalizeTriggerWords(words: List<String>): List<String> {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<String>()
        for (raw in words) {
            val cleaned = normalizeWhitespace(raw)
            if (cleaned.isEmpty()) continue
            val key = cleaned.lowercase(Locale.ROOT)
            if (seen.add(key)) {
                result.add(cleaned)
            }
        }
        return result
    }

    fun shouldBundle(
        title: String,
        caption: String,
        searchText: String = "",
        orderedPriorities: List<CameraPriorityEntity>,
        triggerWords: List<String> = DEFAULT_TRIGGER_WORDS
    ): Boolean {
        val combined = normalizeWhitespace(
            listOf(title, caption, searchText)
                .filter { it.isNotBlank() }
                .joinToString(" ")
        )
        if (combined.isEmpty()) return false

        // Safety rule (checked FIRST): never bundle if any safety word/phrase appears.
        if (containsSafetyWordOrPhrase(combined)) {
            return false
        }

        // If the trigger list is empty, bundle nothing.
        val cleanedTriggers = normalizeTriggerWords(triggerWords)
        if (cleanedTriggers.isEmpty()) {
            return false
        }

        // Condition 1: title or text must include an enabled device name.
        val hasEnabledDeviceMatch = CameraPriorityMatcher.findMatch(
            notificationTitle = title,
            fullNotificationText = "$caption $searchText",
            orderedPriorities = orderedPriorities
        ) != null
        if (!hasEnabledDeviceMatch) {
            return false
        }

        // Condition 2: title or text must include at least one trigger word/phrase,
        // ignoring device names themselves when checking for trigger words.
        val textWithoutDeviceNames = stripDeviceNames(combined, orderedPriorities)
        return containsAnyWholePhrase(textWithoutDeviceNames, cleanedTriggers)
    }

    internal fun containsSafetyWordOrPhrase(text: String): Boolean {
        if (text.isBlank()) return false
        return safetyPhraseRegexes.any { regex -> regex.containsMatchIn(text) }
    }

    internal fun containsAnyWholePhrase(text: String, phrases: List<String>): Boolean {
        if (text.isBlank() || phrases.isEmpty()) return false
        return phrases.any { phrase ->
            compileWholePhraseRegex(phrase).containsMatchIn(text)
        }
    }

    internal fun stripDeviceNames(
        text: String,
        orderedPriorities: List<CameraPriorityEntity>
    ): String {
        if (text.isBlank()) return ""
        val names = orderedPriorities
            .map { normalizeWhitespace(it.title) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .sortedByDescending { it.length }
        if (names.isEmpty()) return text

        var cleaned = text
        names.forEach { name ->
            cleaned = compileWholePhraseRegex(name).replace(cleaned, " ")
        }
        return normalizeWhitespace(cleaned)
    }

    private fun compileWholePhraseRegex(phrase: String): Regex {
        val pattern = normalizeWhitespace(phrase)
            .split(whitespaceRegex)
            .joinToString("\\s+") { Regex.escape(it) }
        return Regex("(?<!\\p{L}|\\p{N})$pattern(?!\\p{L}|\\p{N})", RegexOption.IGNORE_CASE)
    }

    private fun normalizeWhitespace(value: String): String =
        value.trim().replace(whitespaceRegex, " ")
}
