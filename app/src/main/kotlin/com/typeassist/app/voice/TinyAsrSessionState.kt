package com.typeassist.app.voice

import com.google.gson.JsonArray
import com.google.gson.JsonParser

internal data class TinyWord(
    val text: String,
    val join: Boolean
)

/**
 * Accumulates TinyASR live session events (`commit`, `replace`, `partial`, `eou`)
 * and renders text according to tinyasr.h word-joining rules.
 */
internal class TinyAsrSessionState {
    private val committed = mutableListOf<TinyWord>()
    private var partial: List<TinyWord> = emptyList()

    fun applyEvents(eventsJson: String): Boolean {
        if (eventsJson.isBlank()) return false
        val array = JsonParser.parseString(eventsJson).asJsonArray
        var changed = false

        for (elem in array) {
            if (!elem.isJsonObject) continue
            val obj = elem.asJsonObject
            when (obj.get("type")?.asString) {
                "commit" -> {
                    val words = parseWords(obj.getAsJsonArray("words"))
                    committed.addAll(words)
                    partial = emptyList()
                    changed = true
                }
                "replace" -> {
                    val words = parseWords(obj.getAsJsonArray("words"))
                    committed.clear()
                    committed.addAll(words)
                    partial = emptyList()
                    changed = true
                }
                "partial" -> {
                    val open = parseWords(obj.getAsJsonArray("open"))
                    val tail = parseWords(obj.getAsJsonArray("tail"))
                    partial = open + tail
                    changed = true
                }
            }
        }
        return changed
    }

    fun committedText(): String = joinWords(committed)

    fun partialText(): String = joinWords(partial)

    fun renderText(): String {
        if (committed.isEmpty() && partial.isEmpty()) return ""
        val combined = ArrayList<TinyWord>(committed.size + partial.size)
        combined.addAll(committed)
        combined.addAll(partial)
        return joinWords(combined)
    }

    fun composeWithPrefix(prefix: String): String = composeDictation(prefix, renderText())

    companion object {
        fun composeDictation(prefix: String, dictated: String): String {
            if (prefix.isEmpty()) return dictated
            if (dictated.isEmpty()) return prefix
            return if (prefix.last().isWhitespace() || dictated.first().isWhitespace()) {
                prefix + dictated
            } else {
                "$prefix $dictated"
            }
        }

        fun joinWords(words: List<TinyWord>): String {
            val sb = StringBuilder()
            for (word in words) {
                if (word.text.isEmpty()) continue
                if (sb.isNotEmpty() && !word.join) {
                    sb.append(' ')
                }
                sb.append(word.text)
            }
            return sb.toString()
        }

        private fun parseWords(arr: JsonArray?): List<TinyWord> {
            if (arr == null || arr.size() == 0) return emptyList()
            val out = ArrayList<TinyWord>(arr.size())
            for (item in arr) {
                if (!item.isJsonObject) continue
                val obj = item.asJsonObject
                val text = obj.get("text")?.asString ?: continue
                val join = obj.get("join")?.asBoolean ?: false
                out.add(TinyWord(text = text, join = join))
            }
            return out
        }
    }
}
