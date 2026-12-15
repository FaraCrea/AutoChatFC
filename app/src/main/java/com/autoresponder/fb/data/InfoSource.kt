package com.autoresponder.fb.data

/**
 * Optional long product descriptions in one text file (plain or "ACF1." encrypted), keyed by product
 * code so only the matched product's section is ever sent to the AI (token cost stays constant no
 * matter how big the file is):
 *
 *   [K102]
 *   Bahan kulit sintetis, 60x60 cm, tinggi 45-55 cm, beban maks 120 kg, garansi 3 bulan.
 *
 *   [R401]
 *   ...
 */
object InfoSource {

    private const val CACHE_MILLIS = 60_000L
    private const val MAX_SECTION_CHARS = 1500

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Map<String, String>>>()
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val FAIL_CACHE_MILLIS = 30_000L

    fun clearCache() { cache.clear(); failedAt.clear() }

    /** Blocking. Null when no info file is configured/reachable or no section matches. */
    fun sectionsFor(config: AiConfig, codes: List<String>): String? {
        val url = config.infoUrl.trim()
        if (!url.startsWith("https://") || codes.isEmpty()) return null
        val sections = load(url, config.stockPassphrase) ?: return null
        val picked = codes.mapNotNull { code -> sections[code]?.let { "[$code] $it" } }
        return picked.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** Blocking. All descriptions (code -> text), for catalogue search; null when no info file is reachable. */
    fun allSections(config: AiConfig): Map<String, String>? {
        val url = config.infoUrl.trim()
        if (!url.startsWith("https://")) return null
        return load(url, config.stockPassphrase)
    }

    /** Blocking. The description of ONE product code (no "[CODE]" prefix), or null when unavailable. */
    fun bodyFor(config: AiConfig, code: String): String? {
        val url = config.infoUrl.trim()
        if (!url.startsWith("https://")) return null
        return load(url, config.stockPassphrase)?.get(StockSource.normalizeKode(code))
    }

    /** Pure parser: "[CODE]" header lines start a section; blank-line-separated prose stays inside it. */
    internal fun parseSections(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var current: String? = null
        val buffer = StringBuilder()
        fun flush() {
            current?.let { code ->
                val body = buffer.toString().trim().replace(Regex("\\s*\\n\\s*"), " ")
                if (body.isNotEmpty()) result[code] = body.take(MAX_SECTION_CHARS)
            }
            buffer.clear()
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            val header = Regex("^\\[([^\\]]+)]$").find(line)
            if (header != null) {
                flush()
                current = StockSource.normalizeKode(header.groupValues[1]).takeIf { it.isNotEmpty() }
            } else if (current != null) {
                buffer.append(line).append('\n')
            }
        }
        flush()
        return result
    }

    private fun load(url: String, passphrase: String): Map<String, String>? {
        val now = System.currentTimeMillis()
        cache[url]?.let { (at, map) -> if (now - at < CACHE_MILLIS) return map }
                // Failed downloads are remembered briefly too: with no network every incoming message used to
        // re-download each file (several times per message, 15 s timeouts each), draining battery.
        failedAt[url]?.let { if (now - it < FAIL_CACHE_MILLIS) return null }
        return runCatching {
            val plain = RemoteText.fetch(url, passphrase) ?: return@runCatching null
            parseSections(plain).also { cache[url] = now to it; failedAt.remove(url) }
        }.getOrNull().also { if (it == null) failedAt[url] = now }
    }
}
