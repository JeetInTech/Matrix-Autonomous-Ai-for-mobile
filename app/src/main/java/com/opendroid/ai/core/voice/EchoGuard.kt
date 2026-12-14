package com.opendroid.ai.core.voice

import kotlin.math.max
import kotlin.math.min

/**
 * Port of Sebastian's EchoGuard Layer 2 (text similarity self-transcription guard).
 *
 * Prevents Matrix from hearing and answering the tail of its own Kokoro voice output
 * when speakers bleed into the microphone.
 */
class EchoGuard(
    private val windowMs: Long = SELF_TRANSCRIPT_WINDOW_MS,
    private val threshold: Float = SELF_TRANSCRIPT_THRESHOLD
) {
    private val lock = Any()
    private var lastSpokenText: String = ""
    private var lastSpokenAtMs: Long = 0L

    fun recordSpoken(text: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            lastSpokenText = if (lastSpokenText.isNotEmpty() && (nowMs - lastSpokenAtMs) < 15_000L) {
                "$lastSpokenText $clean".takeLast(900)
            } else {
                clean
            }
            lastSpokenAtMs = nowMs
        }
    }

    fun isSelfTranscription(transcript: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val spokenSnapshot: String
        val spokenAge: Long
        synchronized(lock) {
            if (lastSpokenText.isEmpty()) return false
            spokenSnapshot = lastSpokenText
            spokenAge = nowMs - lastSpokenAtMs
        }
        if (spokenAge > windowMs) return false
        return textSimilarity(transcript, spokenSnapshot) >= threshold
    }

    fun reset() {
        synchronized(lock) {
            lastSpokenText = ""
            lastSpokenAtMs = 0L
        }
    }

    companion object {
        const val SELF_TRANSCRIPT_WINDOW_MS = 25_000L
        const val SELF_TRANSCRIPT_THRESHOLD = 0.72f

        private val PUNCT_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
        private val WS_REGEX = Regex("\\s+")

        private val STOPWORDS = setOf(
            "a", "am", "an", "and", "are", "as", "at", "be", "been", "but", "by",
            "can", "did", "do", "does", "for", "from", "had", "has", "have", "he",
            "her", "here", "him", "his", "i", "if", "in", "is", "it", "its", "just",
            "me", "my", "no", "not", "now", "of", "on", "or", "our", "out", "she",
            "sir", "so", "than", "that", "the", "their", "them", "then", "there",
            "these", "they", "this", "to", "too", "up", "us", "was", "we", "were",
            "what", "when", "where", "which", "who", "why", "will", "with", "would",
            "you", "your"
        )

        internal fun normalize(text: String): String =
            PUNCT_REGEX.subReplace(text.lowercase(), " ").replace(WS_REGEX, " ").trim()

        private fun Regex.subReplace(input: String, replacement: String): String =
            replace(input, replacement)

        fun textSimilarity(a: String, b: String): Float {
            val na = normalize(a)
            val nb = normalize(b)
            if (na.isEmpty() || nb.isEmpty()) return 0f
            if (na == nb) return 1f

            val seq = sequenceRatio(na, nb)
            val ta = na.split(' ').filter { it.isNotEmpty() }.toSet()
            val tb = nb.split(' ').filter { it.isNotEmpty() }.toSet()
            if (ta.isEmpty() || tb.isEmpty()) return seq

            // Never let a short 1-2 word reply swallow a longer distinct user query.
            if (tb.size <= 2 && ta.size > tb.size) return seq
            if (ta.size < 3 && tb.size > ta.size) return seq
            if (ta.size >= 3 && nb.contains(na)) return 1f

            val ca = ta - STOPWORDS
            val cb = tb - STOPWORDS
            if (ca.size < 2) return seq

            val containment = (ca intersect cb).size.toFloat() / ca.size.toFloat()
            if (tb.size >= 5) {
                if (na.contains(nb)) return maxOf(seq, containment, 0.95f)
                val spokenInTranscript = (ta intersect tb).size.toFloat() / tb.size.toFloat()
                if (spokenInTranscript >= 0.85f) return maxOf(seq, containment, spokenInTranscript)
                if (ca.size >= 3 && (ca intersect cb).size >= 3 && containment >= 0.50f) {
                    return maxOf(seq, containment, 0.80f)
                }
            }
            return max(seq, containment)
        }

        private fun sequenceRatio(a: String, b: String): Float {
            val maxLen = max(a.length, b.length)
            if (maxLen == 0) return 1f
            val dist = levenshtein(a, b)
            return (1f - dist.toFloat() / maxLen.toFloat()).coerceIn(0f, 1f)
        }

        private fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[b.length]
        }
    }
}
