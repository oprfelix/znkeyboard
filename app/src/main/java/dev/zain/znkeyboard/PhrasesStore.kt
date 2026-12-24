package dev.zain.znkeyboard

import android.content.Context
import org.json.JSONArray

/**
 * The user's phrases (常用语): addresses, payment details, set replies, typed from the keyboard's
 * phrases panel and edited in settings. Same rules as the iOS keyboard: newest first, no
 * duplicates, at most [MAX_PHRASES], and a set of everyday ones to start with.
 */
object PhrasesStore {
    const val MAX_PHRASES = 100
    const val MAX_LENGTH = 4000
    /** What a new user starts with; once the list is changed, it is theirs. */
    val DEFAULT_PHRASES = listOf(
        "马上到！",
        "我在忙，晚点回复。",
        "好的，收到。",
        "稍等一下，马上回你。",
        "我在路上了，大概十分钟到。",
        "不好意思，刚看到消息。",
        "现在方便通话吗？",
        "在开会，结束后联系你。",
        "到了告诉我一声。",
        "麻烦发一下定位。",
        "谢谢，辛苦了！",
        "没关系，不着急。",
        "我确认一下再回复你。",
        "没问题，就这么定了。",
        "不好意思，路上堵车，会晚一点到。",
        "快递放门口就好，谢谢。",
        "请问多少钱？",
        "有空一起吃饭！",
        "路上注意安全。",
        "早点休息，晚安。",
    )

    private const val PREFS_NAME = "zn_phrases"
    private const val KEY_PHRASES = "phrases"

    fun read(context: Context): List<String> {
        val stored = prefs(context).getString(KEY_PHRASES, null) ?: return DEFAULT_PHRASES
        return runCatching {
            val array = JSONArray(stored)
            List(array.length()) { array.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(DEFAULT_PHRASES)
    }

    fun write(context: Context, phrases: List<String>) {
        val array = JSONArray()
        phrases.map(String::trim).filter(String::isNotEmpty).distinct().take(MAX_PHRASES).forEach(array::put)
        prefs(context).edit().putString(KEY_PHRASES, array.toString()).apply()
    }

    /** Adds [text] at the top; false when it is empty or already there. */
    fun add(context: Context, text: String): Boolean {
        val trimmed = text.trim().take(MAX_LENGTH)
        val phrases = read(context)
        if (trimmed.isEmpty() || trimmed in phrases) return false
        write(context, listOf(trimmed) + phrases)
        return true
    }

    fun remove(context: Context, text: String) {
        write(context, read(context).filter { it != text })
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
