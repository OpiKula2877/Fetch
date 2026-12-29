package com.fetch.core.model

/**
 * What somebody becomes with their longest run of photos of the day. Each looks better than the one before it, and
 * people pick which of theirs they show.
 */
enum class Rank(/** How long the run has to be. Also how the choice travels in a profile, so it never changes. */ val days: Int, val label: String, val line: String, /** Nobody is told its name before they have it. */ val secret: Boolean = false) {
    PHOTOGRAPHER(20, "Photographer", "Twenty days in, and it's no longer just a phone."),
    ARTIST(50, "Artist", "It isn't blurry. It's a style."),
    INSTRUCTOR(69, "Position Instructor", "Knows every position. For photos, of course.", secret = true),
    CENTURION(100, "Centurion", "A hundred days. Not one of them missing."),
    LIGHT_CHASER(150, "Light Chaser", "Up before the sun, just to catch it."),
    DARKROOM(200, "Keeper of the Darkroom", "Please knock. Something is developing."),
    SPARTAN(300, "Spartan", "Three hundred stood. So did you."),
    TIME_TRAVELLER(365, "Time Traveller", "Once around the sun, one picture at a time."),
    CLOUD_NINE(420, "Cloud Nine", "Nobody has ever been higher.", secret = true),
    VISIONARY(500, "Visionary", "Sees the photo before there is one."),
    DEVILS_PHOTOGRAPHER(666, "Devil's Photographer", "Didn't read the contract. Signed it anyway.", secret = true),
    JACKPOT(777, "Jackpot", "Luck has nothing to do with it.", secret = true),
    ETERNAL(1000, "Eternal", "A thousand days. The camera blinks first.");

    companion object {
        /** In [ProfileLook.rank]: whichever is the highest, also after the next one. */
        const val HIGHEST = 0
        const val HIDDEN = -1

        fun earned(most: Int): List<Rank> = entries.filter { it.days <= most }

        /** What to show for somebody whose longest run is [most]. Nobody gets more than that, whatever their profile says. */
        fun of(most: Int, chosen: Int): Rank? = if (chosen == HIDDEN) null else earned(most).let { all -> all.firstOrNull { it.days == chosen } ?: all.lastOrNull() }
    }
}
