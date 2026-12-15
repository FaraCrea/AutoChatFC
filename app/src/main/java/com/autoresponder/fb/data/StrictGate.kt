package com.autoresponder.fb.data

import java.util.Locale

/**
 * "Mode ketat" per platform: on a strict platform nothing answers (rules, data, AI, template) unless the
 * listing title or the message carries a product keyword — a product code found in the stock data, or one of
 * the extra keywords typed in Pengaturan Umum.
 */
object StrictGate {

    const val REASON = "Mode ketat: tidak ada kata kunci/kode produk di judul atau pesan, tidak dibalas"

    /** One keyword per line or comma-separated; blanks dropped, lower-cased, duplicates removed. */
    fun parseKeywords(raw: String): List<String> =
        raw.split('\n', ',', ';').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()

    fun parsePlatforms(csv: String): Set<String> =
        csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Case-insensitive "contains" so multi-word phrases ("kursi gaming") work too. */
    fun hasKeyword(keywords: List<String>, title: String?, message: String): Boolean {
        if (keywords.isEmpty()) return false
        val text = "${title.orEmpty()} $message".lowercase(Locale.ROOT)
        return keywords.any { text.contains(it) }
    }

    fun isStrict(strictPlatforms: Set<String>, platform: Platform): Boolean = platform.name in strictPlatforms

    /** Whether the message may be answered on [platform]. [hasStockCode] = a code from the stock data was found. */
    fun allows(
        strictPlatforms: Set<String>,
        platform: Platform,
        hasStockCode: Boolean,
        manualKeywords: List<String>,
        title: String?,
        message: String
    ): Boolean =
        !isStrict(strictPlatforms, platform) || hasStockCode || hasKeyword(manualKeywords, title, message)
}
