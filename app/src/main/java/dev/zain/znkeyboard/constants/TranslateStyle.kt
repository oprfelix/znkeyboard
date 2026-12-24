package dev.zain.znkeyboard.constants

/**
 * How a translation to send should sound, as on iOS, Mac and Windows. What the user receives is
 * always translated faithfully.
 */
enum class TranslateStyle(val id: String, val chineseName: String, val englishName: String, private val instruction: String?) {
    /** As the text itself sounds: nothing is added to the prompt. */
    Auto("auto", "自动", "Auto", null),
    Casual(
        "casual", "日常", "Casual",
        "Casual. Write the way a native speaker texts a friend or family member: relaxed, warm, everyday words, contractions where the language has them. No business phrases or stiff courtesy, and no slang the user's text does not suggest.",
    ),
    Business(
        "business", "商务", "Business",
        "Business. Write the way an experienced professional writes to a client or partner: clear, courteous, correct terms, complete sentences. Not stiff, wordy, or old-fashioned.",
    ),
    Polite(
        "polite", "礼貌", "Polite",
        "Polite. Be considerate and tactful, softening requests, refusals, and apologies the way a courteous native speaker would, with the language's polite forms where it has them. Not servile or long-winded.",
    ),
    Concise(
        "concise", "简洁", "Concise",
        "Concise. Say it in as few words as sound natural: short, direct sentences, without filler or pleasantries. Keep every fact, number, question, and request.",
    ),
    ;

    /** What follows the translate prompt, which otherwise keeps the text's own tone; blank for [Auto]. */
    val prompt: String
        get() = instruction?.let {
            "Style chosen by the user: $it\n\n" +
                "This overrides any earlier instruction to keep the tone or level of formality, or to change as little as possible. " +
                "It changes only how the text sounds: keep the meaning and intent, and do not add facts, promises, greetings, or sign-offs " +
                "that are not in the user's text."
        }.orEmpty()

    companion object {
        fun fromId(id: String?): TranslateStyle = entries.firstOrNull { it.id == id } ?: Auto
    }
}
