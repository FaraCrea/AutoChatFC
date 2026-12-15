package com.autoresponder.fb.data

/**
 * Whether anything in the app is switched on for a platform. A platform with no enabled rule and no
 * AI / data / template reply is "not active": its notifications are ignored without a log line (they were never
 * meant to be answered), and the activity log says so instead of listing them.
 */
object PlatformActivity {

    fun isActive(platform: Platform, enabledRules: List<Rule>, ai: AiConfig): Boolean {
        val rulesOn = enabledRules.any { it.enabled && it.appliesToPlatform(platform) }
        val aiOn = platform.name in ai.platforms && ai.enabled && ai.keys.isNotEmpty()
        val plainOn = platform.name in ai.plainPlatformList() && (ai.templateEnabled || ai.data.enabled)
        val autoOn = aiOn || plainOn
        return rulesOn || autoOn
    }

    private val MARKETPLACE_TITLE = Regex(".+ · .+")

    /**
     * Messenger title of a Marketplace thread. Two layouts exist: "Buyer to Seller · Listing" and
     * "Buyer · Listing: Buyer name"; both carry " · " between the buyer and the listing.
     */
    fun isMarketplaceTitle(title: String?): Boolean = title != null && MARKETPLACE_TITLE.matches(title.trim())

    fun inactivePlatforms(enabledRules: List<Rule>, ai: AiConfig): Set<Platform> =
        Platform.values().filterNot { isActive(it, enabledRules, ai) }.toSet()

    const val INACTIVE_NOTE =
        "Rule tidak aktif di platform ini: tidak ada rule yang menyala untuk platform ini dan AI/template/data " +
            "tidak mencentangnya, jadi pesannya tidak diproses dan tidak dicatat."
}
