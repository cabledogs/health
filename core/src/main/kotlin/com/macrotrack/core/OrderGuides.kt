package com.macrotrack.core

/** Pages on Cheat Day Design that say what to ask for at a chain to get more protein or fewer calories. */
object OrderGuides {
    const val SITE = "Cheat Day Design"
    private const val HOME = "https://cheatdaydesign.com/"
    /** Finds and compares items from 22 chains by calories and protein. */
    const val COMPARE = HOME + "fast-food-calculator/"
    /** Each chain's name with only its letters, and its page. */
    private val pages = listOf(
        "tacobell" to "taco-bell-nutrition-guide", "mcdonalds" to "mcdonalds-nutrition-guide", "chickfila" to "chick-fil-a-nutrition-guide", "chipotle" to "chipotle-nutrition-guide",
        "wendys" to "wendys-nutrition-guide", "burgerking" to "burger-king-nutrition-guide", "kfc" to "kfc-nutrition-guide", "kentuckyfried" to "kfc-nutrition-guide", "popeyes" to "popeyes-nutrition-guide",
        "subway" to "subway-menu-guide", "pandaexpress" to "panda-express-nutrition", "panera" to "panera-menu-guide", "fiveguys" to "five-guys-nutrition-guide", "sonic" to "sonic-nutrition-guide",
        "starbucks" to "starbucks-nutrition-guide", "dunkin" to "healthy-dunkin-drinks", "deltaco" to "del-taco-nutrition-guide", "whataburger" to "whataburger-menu-calories", "innout" to "in-n-out-nutrition",
        "cava" to "cava-menu-nutrition-breakdown", "moes" to "moes-nutrition-guide", "jollibee" to "jollibee-nutrition-guide", "smashburger" to "is-smash-burger-healthy-lets-explore-the-menu-to-find-out",
    )
    fun find(restaurant: String): String? {
        val typed = restaurant.lowercase().filter { it in 'a'..'z' }
        return pages.firstOrNull { typed.startsWith(it.first) && (it.first.length > 4 || typed.length <= it.first.length + 10) }?.let { HOME + it.second + "/" }
    }
}
