package dev.zain.znkeyboard.pinyin

/**
 * Common English words offered in pinyin mode, so "email" or "invoice" needs no switch to English.
 * Letters that can't all be whole pinyin put the word first; letters that can ("change") keep the
 * best Chinese reading first, unless the word is written with capitals inside (iPhone) and no
 * Chinese reads that way. Otherwise a word picked by hand [PROMOTE_AT] times comes first. A word
 * with capitals (Anthropic) is followed by the letters as typed.
 */
class EnglishWords(words: List<String>) {
    private val displayed = HashMap<String, String>(words.size * 2)
    private val uses = LinkedHashMap<String, Int>()

    init {
        for (word in words) displayed.putIfAbsent(word.lowercase(java.util.Locale.ROOT), word)
    }

    /** [candidates] with the word [input] spells added at its place, or as they are when it spells none. */
    fun merge(
        input: String,
        candidates: List<PinyinEngine.Candidate>,
        dictionary: PinyinDictionary,
    ): List<PinyinEngine.Candidate> {
        if (input.length < MIN_LENGTH) return candidates
        val word = displayed[input] ?: return candidates
        val whole = PinyinEngine.isWholePinyin(input, dictionary)
        // Chinese that spells every letter as typed stays first, even after repeated English picks.
        val protectsPinyin = whole && candidates.any { candidate ->
            candidate.id != CANDIDATE_ID && candidate.consumed >= input.length &&
                candidate.spelling?.filter { it != ' ' && it != PinyinEngine.SEPARATOR } == input
        }
        val inner = word.drop(1)
        val hasInternalCapital = inner.any { it.isUpperCase() }
        val hasAcronymRun = inner.zipWithNext().any { (a, b) -> a.isUpperCase() && b.isUpperCase() }
        val trustedSpelling = hasInternalCapital && (!protectsPinyin || hasAcronymRun)
        val learned = (uses[input] ?: 0) >= PROMOTE_AT
        val yields = input in YIELDS_TO_CHINESE && !learned && candidates.isNotEmpty()
        val first = !yields && (trustedSpelling || (!protectsPinyin && (learned || !whole || candidates.isEmpty())))
        val at = if (first) 0 else minOf(1, candidates.size)
        return ArrayList<PinyinEngine.Candidate>(candidates.size + 2).apply {
            addAll(candidates)
            add(at, PinyinEngine.Candidate(word, input.length, emptyList(), id = CANDIDATE_ID))
            if (word != input) add(at + 1, PinyinEngine.Candidate(input, input.length, emptyList(), id = CANDIDATE_ID))
        }
    }

    fun picked(word: String) {
        val key = word.lowercase(java.util.Locale.ROOT)
        uses[key] = minOf((uses[key] ?: 0) + 1, PROMOTE_AT)
        // The oldest entry goes first, so a word used long ago makes way for a new one.
        val oldest = uses.keys.iterator()
        while (uses.size > MAX_REMEMBERED) {
            oldest.next()
            oldest.remove()
        }
    }

    fun forget(word: String): Boolean = uses.remove(word.lowercase(java.util.Locale.ROOT)) != null

    fun isLearned(word: String): Boolean = word.lowercase(java.util.Locale.ROOT) in uses

    fun forgetAll() = uses.clear()

    /** One "word=uses" per line, for [restore]. */
    fun saved(): String = uses.entries.joinToString("\n") { "${it.key}=${it.value}" }

    fun restore(saved: String) {
        uses.clear()
        for (line in saved.lineSequence()) {
            val word = line.substringBefore('=')
            val count = line.substringAfter('=', "").toIntOrNull() ?: continue
            if (word in displayed && count > 0) uses[word] = minOf(count, PROMOTE_AT)
        }
    }

    companion object {
        /** [PinyinEngine.Candidate.id] of a word from here; dictionary words use 0 and up, or -1. */
        const val CANDIDATE_ID = -2
        private const val MIN_LENGTH = 3
        /**
         * Also how everyday Chinese is typed short: 第一, 什么事, 来了吗, 听不懂, 不一定, 老师, 他把,
         * 我们是, 对你说, 告诉他, 他不会. The Chinese goes first until the English is picked.
         */
        private val YIELDS_TO_CHINESE = setOf("diy", "sms", "llm", "tbd", "byd", "laos", "tba", "wms", "dns", "gst", "tbh")
        private const val PROMOTE_AT = 2
        private const val MAX_REMEMBERED = 500
    }
}
