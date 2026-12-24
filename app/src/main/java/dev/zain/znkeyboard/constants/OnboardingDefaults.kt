package dev.zain.znkeyboard.constants

object OnboardingDefaults {
    /** How often the guide asks the system what is still missing. */
    const val POLL_MS = 700L
    /** The system writes the picked keyboard a moment after its window closes. */
    const val SETTLE_MS = 600L
    /** Stop watching for the switch after this long in the system's settings. */
    const val SETTINGS_TRIP_MS = 180_000L
    const val SETTINGS_REQUEST = 71
    const val PICTURE_OFF_MS = 1_000L
    const val PICTURE_ON_MS = 2_500L

    /** The first one worth translating into the user's language is used. */
    val SAMPLES = listOf("Are you free this weekend?", "你这个周末有空吗？")
}
