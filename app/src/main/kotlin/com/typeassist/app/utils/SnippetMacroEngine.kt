package com.typeassist.app.utils

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin macro resolver for text expander snippets.
 *
 * Supported placeholders:
 * - `#{date}` — current date using the configured `dateFormatPattern`.
 * - `#{time}` / `#{now}` — current date and time using the configured `timeFormatPattern`.
 * - `#{date:PATTERN}` / `#{dateTime:PATTERN}` — custom `SimpleDateFormat` pattern.
 * - `#{clipboard}` — inserts clipboard contents (uses direct read or falls back to `ACTION_PASTE`).
 * - `#{cursor}` — places the input caret at this exact position after expansion.
 */
object SnippetMacroEngine {

    const val CLIPBOARD_TOKEN = "#{clipboard}"
    const val CURSOR_TOKEN = "#{cursor}"
    const val DATE_DEFAULT_TOKEN = "#{date}"
    const val TIME_DEFAULT_TOKEN = "#{time}"
    const val NOW_DEFAULT_TOKEN = "#{now}"

    private const val FALLBACK_DATE_PATTERN = "yyyy-MM-dd"
    private val CUSTOM_DATE_REGEX = Regex("#\\{(?:date|dateTime):([^}]+)\\}")

    data class MacroPlan(
        val text: String,
        val needsActionPaste: Boolean,
        val clipInsertIndex: Int,
        val hasCursor: Boolean,
        val cursorIndex: Int,
        val cursorBeforeClip: Boolean
    )

    fun containsMacros(template: String): Boolean {
        return template.contains(CLIPBOARD_TOKEN) ||
            template.contains(CURSOR_TOKEN) ||
            template.contains(DATE_DEFAULT_TOKEN) ||
            template.contains(TIME_DEFAULT_TOKEN) ||
            template.contains(NOW_DEFAULT_TOKEN) ||
            CUSTOM_DATE_REGEX.containsMatchIn(template)
    }

    fun resolveSynchronousTokens(
        template: String,
        dateFormatPattern: String,
        timeFormatPattern: String,
        now: Date = Date(),
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val defaultDate = formatDateSafe(dateFormatPattern, FALLBACK_DATE_PATTERN, now, locale, timeZone)
        val defaultTime = formatDateSafe(timeFormatPattern, FALLBACK_DATE_PATTERN, now, locale, timeZone)

        val withDefaults = template
            .replace(DATE_DEFAULT_TOKEN, defaultDate)
            .replace(TIME_DEFAULT_TOKEN, defaultTime)
            .replace(NOW_DEFAULT_TOKEN, defaultTime)

        return CUSTOM_DATE_REGEX.replace(withDefaults) { match ->
            val pattern = match.groupValues[1].trim()
            formatDateSafe(pattern, dateFormatPattern, now, locale, timeZone)
        }
    }

    fun plan(
        prefix: String,
        template: String,
        suffix: String,
        directClipboard: String?,
        dateFormatPattern: String,
        timeFormatPattern: String,
        now: Date = Date(),
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): MacroPlan {
        val resolved = resolveSynchronousTokens(
            template = template,
            dateFormatPattern = dateFormatPattern,
            timeFormatPattern = timeFormatPattern,
            now = now,
            locale = locale,
            timeZone = timeZone
        )

        val clipIdx = resolved.indexOf(CLIPBOARD_TOKEN)
        val cursorIdx = resolved.indexOf(CURSOR_TOKEN)
        val hasClip = clipIdx != -1
        val hasCursor = cursorIdx != -1

        if (hasClip) {
            val cursorBeforeClip = hasCursor && cursorIdx < clipIdx
            val beforeClip = resolved.substring(0, clipIdx).replace(CURSOR_TOKEN, "")
            val afterClip = resolved.substring(clipIdx + CLIPBOARD_TOKEN.length).replace(CURSOR_TOKEN, "")
            val cursorOffsetAfterClip = if (hasCursor && !cursorBeforeClip) {
                cursorIdx - clipIdx - CLIPBOARD_TOKEN.length
            } else {
                0
            }

            if (directClipboard != null) {
                val finalText = prefix + beforeClip + directClipboard + afterClip + suffix
                val finalCursor = if (hasCursor) {
                    if (cursorBeforeClip) {
                        prefix.length + cursorIdx
                    } else {
                        prefix.length + beforeClip.length + directClipboard.length + cursorOffsetAfterClip
                    }
                } else {
                    -1
                }
                return MacroPlan(
                    text = finalText,
                    needsActionPaste = false,
                    clipInsertIndex = -1,
                    hasCursor = hasCursor,
                    cursorIndex = finalCursor,
                    cursorBeforeClip = cursorBeforeClip
                )
            }

            // Clipboard could not be read directly (e.g., Android 10+ background restriction).
            // Insert template without placeholders and let the service invoke ACTION_PASTE at clipInsertIndex.
            val baseText = prefix + beforeClip + afterClip + suffix
            val clipInsertPos = prefix.length + beforeClip.length
            val baseCursor = if (hasCursor) {
                if (cursorBeforeClip) {
                    prefix.length + cursorIdx
                } else {
                    prefix.length + beforeClip.length + cursorOffsetAfterClip
                }
            } else {
                -1
            }
            return MacroPlan(
                text = baseText,
                needsActionPaste = true,
                clipInsertIndex = clipInsertPos,
                hasCursor = hasCursor,
                cursorIndex = baseCursor,
                cursorBeforeClip = cursorBeforeClip
            )
        }

        if (hasCursor) {
            val cleaned = resolved.substring(0, cursorIdx) +
                resolved.substring(cursorIdx + CURSOR_TOKEN.length)
            return MacroPlan(
                text = prefix + cleaned + suffix,
                needsActionPaste = false,
                clipInsertIndex = -1,
                hasCursor = true,
                cursorIndex = prefix.length + cursorIdx,
                cursorBeforeClip = false
            )
        }

        return MacroPlan(
            text = prefix + resolved + suffix,
            needsActionPaste = false,
            clipInsertIndex = -1,
            hasCursor = false,
            cursorIndex = -1,
            cursorBeforeClip = false
        )
    }

    fun computeFinalCursor(plan: MacroPlan, pastedDelta: Int, totalLength: Int): Int {
        val raw = if (plan.cursorBeforeClip) {
            plan.cursorIndex
        } else {
            plan.cursorIndex + pastedDelta.coerceAtLeast(0)
        }
        return raw.coerceIn(0, totalLength.coerceAtLeast(0))
    }

    private fun formatDateSafe(
        pattern: String,
        fallbackPattern: String,
        now: Date,
        locale: Locale,
        timeZone: TimeZone
    ): String {
        return try {
            SimpleDateFormat(pattern, locale).apply { this.timeZone = timeZone }.format(now)
        } catch (_: Exception) {
            try {
                SimpleDateFormat(fallbackPattern, locale).apply { this.timeZone = timeZone }.format(now)
            } catch (_: Exception) {
                SimpleDateFormat(FALLBACK_DATE_PATTERN, Locale.US).apply { this.timeZone = timeZone }.format(now)
            }
        }
    }
}
