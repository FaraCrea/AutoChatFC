package com.autoresponder.fb.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads stock/price snapshots uploaded by the cashier app to a public GitHub repo.
 *
 * File contract (plain JSON, or the same JSON encrypted with [AiCrypto] -> starts with "ACF1."):
 * {"version":1,"updatedAt":"2026-10-19T10:30:00+07:00","branch":"Sleman",
 *  "items":[{"kode":"K102","nama":"Kursi Hidrolik","varian":"Hitam","harga":450000,"ready":true}]}
 *
 * - "kode" = the product's barcode/product code. Listing titles carry that code (e.g. "... K102"),
 *   so a product is found by EXACT code match, not by guessing from words.
 * - Availability is a boolean "ready" (the AI is never shown stock counts). Legacy files that still
 *   carry numeric "stok" and no "ready" are accepted: stok null or > 0 -> ready, otherwise empty.
 */
object StockSource {

    private const val CACHE_MILLIS = 60_000L
    private const val MAX_NAME_INDEX = 150

    /** Forgets every downloaded file, so the next read goes to the network ("Tes baca stok"). */
    fun clearCache() { cache.clear(); failedAt.clear() }

    internal data class Snapshot(val branch: String, val updatedAt: String, val items: List<Item>)

    /** [ready] null = file said nothing about availability (the AI must not promise either way). */
    data class Item(
        val nama: String,
        val varian: String?,
        val harga: Double,
        val ready: Boolean?,
        val branch: String,
        val kode: String? = null
    )

    /** What the prompt gets: the stock text, plus the product codes that were matched (for info lookup). */
    data class Lookup(val text: String, val matchedCodes: List<String>)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Snapshot>>()
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val FAIL_CACHE_MILLIS = 30_000L

    /** Items of the product(s) whose code appears in the listing title / message, with those codes. */
    /** [branches] = every store whose file was loaded (a product may exist in only some of them). */
    data class Match(val items: List<Item>, val codes: List<String>, val branches: List<String> = emptyList())

    /**
     * Blocking. Null = no stock source configured or reachable. An empty [Match.items] = the title carries no
     * code that exists in the data (so the caller must not answer from data).
     */
    fun matchItems(config: AiConfig, title: String?, query: String): Match? {
        val urls = config.stockUrls.lines().map { it.trim() }.filter { it.startsWith("https://") }
        if (urls.isEmpty()) return null
        val snapshots = urls.mapNotNull { load(it, config.stockPassphrase) }
        if (snapshots.isEmpty()) return null
        return matchItemsIn(snapshots, "${title.orEmpty()} $query")
    }

    /** Blocking. Every loaded store file (for catalogue search), or null when none is reachable. */
    internal fun loadAll(config: AiConfig): List<Snapshot>? {
        val urls = config.stockUrls.lines().map { it.trim() }.filter { it.startsWith("https://") }
        if (urls.isEmpty()) return null
        return urls.mapNotNull { load(it, config.stockPassphrase) }.takeIf { it.isNotEmpty() }
    }

    /** Blocking. Every product of every store file as plain text (for "Tes baca stok"), or null when none is readable. */
    fun describeAll(config: AiConfig): String? {
        val snapshots = loadAll(config) ?: return null
        return describeSnapshots(snapshots)
    }

    internal fun describeSnapshots(snapshots: List<Snapshot>): String = snapshots.joinToString("\n\n") { s ->
        val ready = s.items.count { it.ready == true }
        val empty = s.items.count { it.ready == false }
        val header = "Cabang ${s.branch}: ${s.items.size} produk ($ready ready, $empty kosong) · diperbarui ${s.updatedAt}"
        header + "\n" + s.items.sortedBy { it.kode.orEmpty() }.joinToString("\n") { i ->
            val v = i.varian?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            "${i.kode ?: "-"} | ${i.nama}$v | Rp${java.text.NumberFormat.getIntegerInstance(java.util.Locale("id", "ID")).format(i.harga.toLong())} | ${availabilityLabel(i.ready)}"
        }
    }

    internal fun matchItemsIn(snapshots: List<Snapshot>, text: String): Match {
        val found = findByKode(snapshots.flatMap { it.items }, text)
        return Match(found, found.mapNotNull { it.kode?.let(::normalizeKode) }.distinct(), snapshots.map { it.branch }.distinct())
    }

    /** Blocking. Null when no stock source is configured / reachable. [title] is the listing title
     * (may carry the product code); [query] is the customer's message. */
    fun lookup(config: AiConfig, title: String?, query: String): Lookup? {
        val urls = config.stockUrls.lines().map { it.trim() }.filter { it.startsWith("https://") }
        if (urls.isEmpty()) return null
        val snapshots = urls.mapNotNull { load(it, config.stockPassphrase) }
        if (snapshots.isEmpty()) return null
        return buildLookup(snapshots, title.orEmpty(), query)
    }

    internal fun buildLookup(snapshots: List<Snapshot>, title: String, query: String): Lookup {
        // updatedAt is deliberately NOT shown: the cashier only rewrites the file when its content
        // changes, so it means "last changed", and presenting it as "checked at" would mislead.
        val header = "cabang ${snapshots.joinToString(", ") { it.branch }}"
        val all = snapshots.flatMap { it.items }
        val freshness = "Data bisa terlambat beberapa menit; ketersediaan bisa berubah sewaktu-waktu."

        // 1) Exact product code found in the listing title (or the message) -> only that product.
        val byCode = findByKode(all, "$title $query")
        if (byCode.isNotEmpty()) {
            val codes = byCode.mapNotNull { it.kode?.let(::normalizeKode) }.distinct()
            // The same code can exist in several branches (one file each). The chat does not say which
            // branch it belongs to, so never pick one silently: report each branch separately.
            val branches = byCode.map { it.branch }.distinct()
            val perBranchNote = if (branches.size > 1) {
                " Kode ini ada di ${branches.size} cabang (${branches.joinToString(", ")}): sebutkan ketersediaan/harga " +
                    "PER CABANG, jangan memilih atau menggabungkan sendiri."
            } else ""
            return Lookup(
                "Data produk iklan ini (kode ${codes.joinToString("/")}; $header). $freshness$perBranchNote\n" +
                    byCode.joinToString("\n") { line(it) },
                codes
            )
        }

        // 1b) The title carries a product-code-looking token (e.g. K102) that is NOT in any file:
        // a service/untracked product, or a stale file. Word matching could grab a DIFFERENT product
        // and answer for it, so skip it: availability is unknown -> hand over to the admin.
        val unknownCode = codeLikeTokens("$title $query").firstOrNull()
        if (unknownCode != null) {
            return Lookup(
                "Data stok ($header). Kode $unknownCode di judul iklan tidak ada di data stok: ketersediaan tidak " +
                    "diketahui. JANGAN menyebut ready/kosong dan jangan menebak harga; arahkan ke admin.",
                emptyList()
            )
        }

        // 2) No code: fall back to word matching on title+message.
        val tokens = "$title $query".lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()
        val scored = all
            .map { item ->
                val name = "${item.nama} ${item.varian.orEmpty()}".lowercase()
                item to tokens.count { name.contains(it) }
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(12)
            .map { it.first }
        if (scored.isNotEmpty()) {
            return Lookup(
                "Data stok ($header). Kode produk TIDAK ditemukan di judul iklan; ini produk yang mirip, " +
                    "pastikan cocok sebelum menjawab, kalau ragu arahkan ke admin:\n" + scored.joinToString("\n") { line(it) },
                emptyList()
            )
        }

        // 3) Nothing matched at all: names only (cheap) so the AI can at least say what exists.
        val names = all.map { it.nama }.distinct().take(MAX_NAME_INDEX)
        return Lookup(
            "Data stok ($header). Kode produk TIDAK ditemukan di judul iklan dan tidak ada produk yang cocok. " +
                "JANGAN menyebut harga atau ketersediaan; arahkan ke admin. Nama produk yang dijual: ${names.joinToString(", ")}",
            emptyList()
        )
    }

    private fun line(it: Item): String {
        val v = it.varian?.takeIf { s -> s.isNotBlank() }?.let { s -> " ($s)" } ?: ""
        return "- ${it.nama}$v | cabang ${it.branch} | harga Rp${it.harga.toLong()} | ${availabilityLabel(it.ready)}"
    }

    internal fun availabilityLabel(ready: Boolean?): String = when (ready) {
        true -> "ready"
        false -> "kosong"
        null -> "ketersediaan tidak diketahui"
    }

    /** Codes are compared ignoring case, spaces, '#' and '-' ("K-102", "#k102" == "K102"). */
    internal fun normalizeKode(raw: String): String = raw.uppercase().filter { it.isLetterOrDigit() }

    /**
     * Items whose code appears as a whole word in [text]. A product code must be at least 3 chars and
     * contain a digit, so an ordinary word in a title can never be mistaken for a code.
     */
    internal fun findByKode(items: List<Item>, text: String): List<Item> {
        val known = items.filter { isUsableKode(it.kode) }.groupBy { normalizeKode(it.kode!!) }
        if (known.isEmpty()) return emptyList()
        val words = text.split(Regex("[\\s,;:/|()\\[\\]{}]+")).map(::normalizeKode).filter { it.length >= 3 }.toSet()
        // Also look at "K 102"-style spaced codes is intentionally NOT supported: keep matching strict.
        return words.flatMap { known[it].orEmpty() }
    }

    private val CODE_SHAPE = Regex("^[A-Z]{1,3}[0-9]{2,4}[A-Z]?$")

    /** Words shaped like a product code (1-3 letters + 2-4 digits + optional letter, e.g. K102, R-401,
     * K103B), normalized. "K103" and "K103B" are different products and never match each other. */
    internal fun codeLikeTokens(text: String): List<String> =
        text.split(Regex("[\\s,;:/|()\\[\\]{}]+"))
            .map(::normalizeKode)
            .filter { CODE_SHAPE.matches(it) }
            .distinct()

    private fun isUsableKode(kode: String?): Boolean {
        val n = kode?.let(::normalizeKode) ?: return false
        return n.length >= 3 && n.any { it.isDigit() }
    }

    /** Pure parser (no network) so both file formats are unit-testable. */
    internal fun parseSnapshot(plainJson: String): Snapshot {
        val json = JSONObject(plainJson)
        val branch = json.optString("branch", "-")
        val arr = json.getJSONArray("items")
        val items = (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Item(
                nama = o.optString("nama"),
                varian = o.optString("varian", "").takeIf { s -> s.isNotBlank() && s != "null" },
                harga = o.optDouble("harga", 0.0),
                ready = readyFrom(o),
                branch = branch,
                // Explicit barcode first; many real files carry NO "kode" (empty barcode in the cashier)
                // and put the code at the front of the product name instead ("K102 Kursi Standart").
                kode = o.optString("kode", "").takeIf { s -> s.isNotBlank() && s != "null" }
                    ?: codeLikeTokens(o.optString("nama", "")).firstOrNull()
            )
        }
        return Snapshot(branch, json.optString("updatedAt", "?"), items)
    }

    private fun readyFrom(o: JSONObject): Boolean? {
        if (o.has("ready") && !o.isNull("ready")) return o.optBoolean("ready", false)
        // Legacy transition format: numeric "stok" (null = stock not tracked -> treated as ready).
        if (o.has("stok")) return if (o.isNull("stok")) true else o.optDouble("stok", 0.0) > 0
        return null
    }

    private fun load(url: String, passphrase: String): Snapshot? {
        val now = System.currentTimeMillis()
        cache[url]?.let { (at, snap) -> if (now - at < CACHE_MILLIS) return snap }
                // Failed downloads are remembered briefly too: with no network every incoming message used to
        // re-download each file (several times per message, 15 s timeouts each), draining battery.
        failedAt[url]?.let { if (now - it < FAIL_CACHE_MILLIS) return null }
        return runCatching {
            val plain = RemoteText.fetch(url, passphrase) ?: return@runCatching null
            parseSnapshot(plain).also { cache[url] = now to it; failedAt.remove(url) }
        }.getOrNull().also { if (it == null) failedAt[url] = now }
    }
}

/** Tiny shared "download a (possibly encrypted) text file" helper. */
internal object RemoteText {
    fun fetch(url: String, passphrase: String): String? {
        // raw.githubusercontent.com keeps a file for ~5 minutes on its CDN and ignores "no-cache"; a unique query
        // string makes it a different cache entry, so a just-uploaded stock file is read right away.
        val fresh = if (url.contains("raw.githubusercontent.com")) url + (if (url.contains('?')) "&" else "?") + "t=" + System.currentTimeMillis() else url
        val conn = (URL(fresh).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Cache-Control", "no-cache")
        }
        val text = try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
        return if (AiCrypto.isEncrypted(text)) AiCrypto.decrypt(text, passphrase) else text
    }
}
