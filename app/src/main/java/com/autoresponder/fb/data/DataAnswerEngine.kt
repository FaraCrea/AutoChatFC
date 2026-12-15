package com.autoresponder.fb.data

import java.text.NumberFormat
import java.util.Locale

/** What the data engine produced: the text to send and a one-line trace for the simulator/activity log. */
data class DataAnswer(val text: String, val trace: String)

/**
 * Answers common product questions straight from the stock file and the product-info file, with NO AI:
 * the product is found by the code in the listing title (e.g. "Kursi K111", "K111 Kursi" or
 * "Kursi Gaming K111 Hitam" — the code may stand ANYWHERE in the title), then the question is recognised
 * and answered from templates filled with the real data.
 *
 * It is deliberately conservative: it answers only when it is sure, and otherwise returns null so the
 * rules / AI handle the message exactly as before. In particular:
 *  - a spec question is answered with ONLY the matching parts of the description (never a blind dump);
 *    if nothing in the description matches the question, the AI gets it;
 *  - "is there a mesh chair?"-style questions search the whole catalogue instead of one product;
 *  - parts it cannot answer (bundles, ...) get a configurable "confirm via WA" line next to the part it can;
 *  - shipping / haggling / COD / address style questions go straight to the rules / AI.
 */
object DataAnswerEngine {

    enum class Need { AVAILABILITY, PRICE, SPEC }

    data class Search(val category: String?, val attributes: List<String>, val phrase: String)

    data class Detected(
        val needs: Set<Need>,
        val specTopics: Set<String>,
        /** Meaningful words of the question; used to pick relevant description clauses when no topic matched. */
        val contentWords: List<String> = emptyList(),
        /** Words that trigger the "confirm via WA" hand-off line (e.g. "paketan"). */
        val handoff: List<String> = emptyList(),
        val search: Search? = null,
        /** Topics asked with a GENERIC word ("bahan", "ukuran", "fitur") -> all clauses of that topic. */
        val genericTopics: Set<String> = emptySet(),
        /** Specific words asked ("footrest", "beban", "lumbar") -> only clauses mentioning THAT; none = AI. */
        val specificWords: List<String> = emptyList()
    )

    // Whole message goes to the rules / AI (they can answer these from the shop form).
    private val PASS_THROUGH = setOf(
        "ongkir", "ongkos", "kirim", "pengiriman", "ekspedisi", "resi", "cod", "cicil", "cicilan", "kredit", "dp",
        "bayar", "pembayaran", "transfer", "nego", "tawar", "kurang", "diskon", "potongan", "promo", "bonus",
        "lokasi", "alamat", "maps", "jam", "buka", "tutup", "retur", "tukar", "komplain", "rusak", "cacat",
        "bandingkan", "beda", "bedanya", "rekomendasi", "pilih"
    )

    private val AVAILABILITY_WORDS = setOf("ready", "readi", "stok", "stock", "tersedia", "kosong", "available", "masih")
    private val AVAILABILITY_PHRASES = listOf("ada ga", "ada gak", "ada nggak", "ada ngga", "ada tidak", "ada kah", "ada ya")
    private val PRICE_WORDS = setOf("harga", "harganya", "hrg", "hrgnya", "price")
    private val PRICE_WEAK = setOf("berapa", "brp") // "berapa" alone = price, unless a spec topic is asked ("berapa beratnya")

    private val THIS_PRODUCT = setOf("ini", "itu", "tersebut", "masih")
    private val SEARCH_VERBS = setOf("ada", "cari", "mencari", "punya", "jual", "menjual", "lainnya", "lain")
    private val CATEGORIES = setOf("kursi", "meja", "rak", "nakas", "lemari")
    private val STOP = setOf(
        "apakah", "apa", "ada", "ini", "itu", "bisa", "dapat", "kah", "ya", "yah", "kak", "kakak", "gan", "min", "admin",
        "dengan", "yang", "untuk", "dan", "atau", "di", "ke", "dari", "tidak", "ga", "gak", "nggak", "sudah", "udah", "mau",
        "tanya", "nanya", "boleh", "sama", "aja", "saja", "dong", "deh", "nih", "kalo", "kalau", "jika", "pakai", "pake",
        "bagaimana", "gimana", "kenapa", "mengapa", "dilengkapi", "punya", "memiliki", "tersebut", "produk", "barang",
        "model", "tipe", "seri", "jenis", "halo", "hai", "selamat", "pagi", "siang", "sore", "malam", "permisi", "mohon",
        "info", "infonya", "tanyakan"
    )

    /** Spec topic -> words the CUSTOMER uses to ask about it. */
    private val ASK_WORDS = mapOf(
        "bahan" to setOf("bahan", "material", "terbuat", "kain", "kulit", "jaring", "mesh"),
        "ukuran" to setOf("ukuran", "dimensi", "panjang", "lebar", "tinggi", "kedalaman", "diameter", "muat"),
        "berat" to setOf("berat", "beban"),
        "warna" to setOf("warna", "hitam", "putih", "merah", "pink", "abu"),
        "garansi" to setOf("garansi"),
        "rebah" to setOf("miring", "dimiringkan", "miringkan", "rebah", "direbahkan", "merebah", "ayun", "goyang", "tilting", "bersandar"),
        "fitur" to setOf("fitur", "fungsi", "hidrolik", "sandaran", "armrest", "footrest", "headrest", "roda", "putar", "lumbar", "laci", "rak", "kabel"),
        "umum" to setOf("spesifikasi", "spek", "detail", "deskripsi", "keterangan")
    )

    /** Spec topic -> words that mark a CLAUSE of the description as being about that topic. */
    private val CLAUSE_WORDS = mapOf(
        "bahan" to setOf("bahan", "material", "kulit", "jaring", "mesh", "kain", "fabric", "mdf", "besi", "plastik", "nilon", "busa", "rangka", "akrilik", "polyester", "particle", "metal", "baja", "chrome", "leather"),
        "ukuran" to setOf("ukuran", "dimensi", "cm", "tinggi", "lebar", "panjang", "kedalaman", "diameter", "kemasan"),
        "berat" to setOf("berat", "beban", "kg"),
        "warna" to setOf("warna", "hitam", "putih", "merah", "pink", "abu"),
        "garansi" to setOf("garansi"),
        "rebah" to setOf("rebah", "direbahkan", "miring", "dimiringkan", "ayun", "tilting", "butterfly", "derajat"),
        "fitur" to setOf("hidrolik", "sandaran", "armrest", "footrest", "headrest", "putar", "roda", "lumbar", "rebah", "ayun", "tilting", "butterfly", "gantungan", "laci", "rak", "kompartemen", "kabel", "lubang", "gaslift")
    )

    /** Catalogue-search attributes -> words that must appear in a product's description. */
    private val ATTRS: Map<String, List<String>> = mapOf(
        "jaring" to listOf("jaring", "mesh"), "mesh" to listOf("jaring", "mesh"),
        "kulit" to listOf("kulit", "leather"), "gaming" to listOf("gaming"), "ergonomis" to listOf("ergonomis"),
        "hidrolik" to listOf("hidrolik", "gaslift"), "headrest" to listOf("headrest", "sandaran kepala"),
        "footrest" to listOf("footrest", "sandaran kaki", "pijakan kaki"), "armrest" to listOf("armrest", "sandaran tangan"),
        "roda" to listOf("roda"), "laci" to listOf("laci"), "kabel" to listOf("lubang kabel", "kabel"),
        "minimalis" to listOf("minimalis"), "putih" to listOf("putih"), "hitam" to listOf("hitam"), "pink" to listOf("pink"),
        "merah" to listOf("merah"), "abu" to listOf("abu"), "komputer" to listOf("komputer", " pc"), "belajar" to listOf("belajar"),
        "kantor" to listOf("kantor"), "butterfly" to listOf("butterfly", "tilting"), "lipat" to listOf("lipat")
    )

    /** Words that name a whole topic. Any OTHER word that triggered a topic is "specific" (e.g. footrest, beban). */
    private val GENERIC_ASK = setOf(
        "bahan", "material", "terbuat", "ukuran", "dimensi", "muat", "warna", "garansi", "fitur", "fungsi",
        "spesifikasi", "spek", "detail", "deskripsi", "keterangan"
    )

    /** A specific question word -> the words that count as mentioning it inside the description. */
    private val SPECIFIC_SYN: Map<String, Set<String>> = run {
        val rebah = setOf("rebah", "direbahkan", "miring", "dimiringkan", "ayun", "tilting", "butterfly", "derajat")
        mapOf(
            "miring" to rebah, "dimiringkan" to rebah, "miringkan" to rebah, "rebah" to rebah, "direbahkan" to rebah,
            "merebah" to rebah, "ayun" to rebah, "goyang" to rebah, "tilting" to rebah, "bersandar" to rebah,
            "kulit" to setOf("kulit", "leather", "pu"), "jaring" to setOf("jaring", "mesh"), "mesh" to setOf("jaring", "mesh"),
            "kain" to setOf("kain", "fabric")
        )
    }

    private const val MAX_SEARCH_RESULTS = 5

    private val FILLER_WORDS = setOf("apakah", "masih", "admin", "kakak", "sister", "gane", "agan", "mbak", "pakai", "tolong", "minta", "mohon", "dong", "deh", "nih")

    private fun tokens(message: String): List<String> =
        message.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim().split(' ')
            .filter { it.isNotEmpty() }
            // "bahannya" / "harganya" / "ukurannya" -> the stem the keyword lists use
            .map { if (it.length > 5 && it.endsWith("nya")) it.removeSuffix("nya") else it }

    private fun handoffSet(cfg: DataAnswerConfig): Set<String> =
        cfg.handoffWords.lowercase(Locale.ROOT).split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Recognises what is being asked. Null = nothing answerable, or something the rules/AI must handle. */
    fun detect(message: String, cfg: DataAnswerConfig = DataAnswerConfig()): Detected? {
        val words = tokens(message)
        if (words.isEmpty()) return null
        if (words.any { it in PASS_THROUGH }) return null
        val handoffWords = handoffSet(cfg)
        val handoff = words.filter { it in handoffWords }.distinct()
        val plain = words.joinToString(" ")

        // "Is there a mesh chair?" asks about the CATALOGUE, not about the product in the title.
        val category = words.firstOrNull { it in CATEGORIES }
        val attrs = words.filter { it in ATTRS.keys }.distinct()
        if (category != null && attrs.isNotEmpty() && handoff.isEmpty() &&
            words.none { it in THIS_PRODUCT } && words.any { it in SEARCH_VERBS }
        ) {
            return Detected(emptySet(), emptySet(), search = Search(category, attrs, (listOf(category) + attrs).joinToString(" ")))
        }

        val topics = ASK_WORDS.filter { (_, ask) -> words.any { it in ask } }.keys.toMutableSet()
        val askedWords = words.filter { w -> ASK_WORDS.values.any { w in it } }.distinct()
        val genericTopics = ASK_WORDS.filter { (_, ask) -> words.any { it in ask && it in GENERIC_ASK } }.keys
        val specificWords = askedWords.filter { it !in GENERIC_ASK }
        val needs = mutableSetOf<Need>()
        val saysAda = "ada" in words

        val known = AVAILABILITY_WORDS + PRICE_WORDS + PRICE_WEAK + handoffWords + STOP + CATEGORIES
        // A product code ("K120") or a polite filler ("kak", "apakah") is not a topic word: "K120 ada?" is a stock question.
        val codeWords = StockSource.codeLikeTokens(message).map { it.lowercase(Locale.ROOT) }.toSet()
        val content = words.filter { it.length >= 4 && it !in known && it !in codeWords && it !in FILLER_WORDS && it.any { c -> c.isLetter() } }.distinct()
        // "ada?" / "kursi ada?" asks about stock, but "ada footrest?" / "ada garansi?" asks about a feature.
        val bareAda = saysAda && words.size <= 3 && topics.isEmpty() && content.isEmpty()
        if (words.any { it in AVAILABILITY_WORDS } || AVAILABILITY_PHRASES.any { plain.contains(it) } ||
            bareAda || (saysAda && handoff.isNotEmpty() && topics.isEmpty() && content.isEmpty())
        ) needs += Need.AVAILABILITY
        // "berapa?" alone means price; "kuat berapa kg?" / "berapa lama?" do not.
        if (words.any { it in PRICE_WORDS } || (topics.isEmpty() && content.isEmpty() && words.any { it in PRICE_WEAK })) needs += Need.PRICE
        if (topics.isNotEmpty()) needs += Need.SPEC
        // A question about some attribute we have no keyword for ("apakah ada headrest?"): let the description
        // itself decide whether it is answerable.
        val looksLikeQuestion = message.contains('?') || words.any { it in setOf("apakah", "apa", "bisa", "dapat", "ada", "gimana", "bagaimana") }
        if (needs.isEmpty() && content.isNotEmpty() && looksLikeQuestion) needs += Need.SPEC
        if (needs.isEmpty()) return null
        return Detected(needs, topics, content, handoff, null, genericTopics.toSet(), specificWords)
    }

    /**
     * Blocking (network via the cached stock/info sources). Null = this engine will not answer.
     */
    fun answerFor(
        config: AiConfig,
        platform: Platform,
        isGroup: Boolean,
        title: String?,
        message: String
    ): DataAnswer? {
        val cfg = config.data
        if (!cfg.enabled || isGroup) return null
        if (platform.name !in config.plainPlatformList()) return null
        if (AiReplier.isTrivial(message)) return null
        val detected = detect(message, cfg) ?: return null
        detected.search?.let { return searchCatalog(config, it, cfg) }
        val match = StockSource.matchItems(config, title, message) ?: return null
        if (match.items.isEmpty()) return null
        val infoBodies = if (Need.SPEC in detected.needs) match.codes.associateWith { InfoSource.bodyFor(config, it) } else emptyMap()
        return compose(match.items, infoBodies, detected, cfg, match.branches)
    }

    internal fun compose(
        items: List<StockSource.Item>,
        infoByCode: Map<String, String?>,
        detected: Detected,
        cfg: DataAnswerConfig,
        allBranches: List<String> = emptyList()
    ): DataAnswer? {
        val products = items.groupBy { it.nama }
        val blocks = mutableListOf<String>()
        for ((nama, group) in products) {
            val code = group.firstNotNullOfOrNull { it.kode?.let(StockSource::normalizeKode) }.orEmpty()
            val display = displayName(nama, code)
            val parts = mutableListOf<String>()
            if (Need.AVAILABILITY in detected.needs) parts += availability(display, code, group, cfg, allBranches) ?: return null
            if (Need.PRICE in detected.needs) parts += price(display, code, group, cfg, allBranches) ?: return null
            if (Need.SPEC in detected.needs) {
                val body = infoByCode[code]?.takeIf { it.isNotBlank() } ?: return null
                parts += spec(display, code, body, detected, cfg) ?: return null // nothing relevant -> AI decides
            }
            blocks += parts.joinToString("\n\n")
        }
        if (blocks.isEmpty()) return null
        if (detected.handoff.isNotEmpty()) {
            blocks += fill(cfg.handoffText, "", "", mapOf("topik" to detected.handoff.joinToString(" & ")))
        }
        val codes = items.mapNotNull { it.kode?.let(StockSource::normalizeKode) }.distinct()
        val trace = "kode ${codes.joinToString("/")} · maksud: " + detected.needs.joinToString(", ") {
            when (it) {
                Need.AVAILABILITY -> "ketersediaan"
                Need.PRICE -> "harga"
                Need.SPEC -> when {
                    detected.specTopics.isNotEmpty() -> "spesifikasi (${detected.specTopics.joinToString("/")})"
                    else -> "spesifikasi (sesuai kata: ${detected.contentWords.take(3).joinToString(", ")})"
                }
            }
        } + if (detected.handoff.isNotEmpty()) " · serah-terima WA: ${detected.handoff.joinToString(", ")}" else ""
        return DataAnswer(blocks.joinToString("\n\n"), trace)
    }

    // ---------- catalogue search ("apakah ada kursi jaring?") ----------

    private fun searchCatalog(config: AiConfig, q: Search, cfg: DataAnswerConfig): DataAnswer? {
        val snapshots = StockSource.loadAll(config) ?: return null
        val infos = InfoSource.allSections(config) ?: return null
        return searchIn(snapshots, infos, q, cfg)
    }

    internal fun searchIn(snapshots: List<StockSource.Snapshot>, infos: Map<String, String>, q: Search, cfg: DataAnswerConfig): DataAnswer? {
        val byCode = snapshots.flatMap { it.items }.filter { it.kode != null }.groupBy { StockSource.normalizeKode(it.kode!!) }
        val hits = infos.filter { (code, body) ->
            val text = " " + body.lowercase(Locale.ROOT)
            q.attributes.all { a -> ATTRS[a].orEmpty().any { text.contains(it) } }
        }.keys.mapNotNull { code ->
            val group = byCode[code] ?: return@mapNotNull null
            val name = displayName(group.first().nama, code)
            if (q.category != null && !name.lowercase(Locale.ROOT).contains(q.category)) return@mapNotNull null
            if (group.any { it.ready == null }) return@mapNotNull null
            Triple(code, name, group)
        }
        if (hits.isEmpty()) return null
        val ordered = hits.sortedWith(compareBy({ !it.third.any { i -> i.ready == true } }, { it.first })).take(MAX_SEARCH_RESULTS)
        val lines = ordered.joinToString("\n") { (code, name, group) ->
            val status = if (group.any { it.ready == true }) "ready" else "kosong"
            fillLine(cfg.searchLineText, mapOf("kode" to code, "nama" to name, "harga" to rupiah(group.minOf { it.harga }), "status" to status))
        }
        val text = fill(cfg.searchText, "", "", mapOf("pencarian" to q.phrase, "daftar" to lines))
        return DataAnswer(text, "pencarian produk: ${q.phrase} · ${hits.size} cocok, ${ordered.size} ditampilkan")
    }

    // ---------- pieces ----------

    /** "K102 Kursi Standart Headrest" -> "Kursi Standart Headrest": the code is not part of the product name. */
    private fun displayName(nama: String, code: String): String {
        val first = nama.trim().substringBefore(' ')
        return if (code.isNotEmpty() && StockSource.normalizeKode(first) == code) nama.trim().substringAfter(' ', nama.trim()) else nama.trim()
    }

    private fun fill(template: String, nama: String, code: String, extra: Map<String, String> = emptyMap()): String {
        var out = template.replace("{nama}", nama).replace("{kode}", code)
        extra.forEach { (k, v) -> out = out.replace("{$k}", v) }
        return out.trim()
    }

    private fun fillLine(template: String, values: Map<String, String>): String {
        var out = template
        values.forEach { (k, v) -> out = out.replace("{$k}", v) }
        return out
    }

    private fun label(item: StockSource.Item, showBranch: Boolean): String {
        val v = item.varian?.takeIf { it.isNotBlank() }
        val b = item.branch.takeIf { showBranch }
        return listOfNotNull(v, b).joinToString(" · ").ifEmpty { "unit" }
    }

    /**
     * Availability across stores. A store whose file does not list the product at all counts as "kosong" THERE
     * (its line wording is the editable [DataAnswerConfig.lineMissingText]), so the customer hears "store A ready,
     * store B kosong" instead of a misleading blanket "ready".
     */
    private fun availability(
        nama: String, code: String, items: List<StockSource.Item>, cfg: DataAnswerConfig, allBranches: List<String>
    ): String? {
        if (items.any { it.ready == null }) return null // unknown stock is never guessed
        val multi = maxOf(allBranches.size, items.map { it.branch }.distinct().size) > 1
        val lines = mutableListOf<Pair<String, Boolean>>() // rendered line -> ready
        for (branch in (allBranches + items.map { it.branch }).distinct()) {
            val here = items.filter { it.branch == branch }
            if (here.isEmpty()) {
                lines += fillLine(cfg.lineMissingText, mapOf("toko" to branch, "label" to branch, "varian" to "")) to false
            } else here.forEach {
                val ready = it.ready == true
                lines += fillLine(
                    if (ready) cfg.lineReadyText else cfg.lineEmptyText,
                    mapOf("toko" to it.branch, "varian" to (it.varian ?: ""), "label" to label(it, multi))
                ) to ready
            }
        }
        return when {
            lines.all { it.second } -> fill(cfg.readyText, nama, code)
            lines.none { it.second } -> fill(cfg.emptyText, nama, code)
            else -> fill(cfg.mixedText, nama, code, mapOf("daftar" to lines.joinToString("\n") { it.first }))
        }
    }

    private fun rupiah(value: Double): String =
        "Rp" + NumberFormat.getInstance(Locale("id", "ID")).format(value.toLong())

    private fun price(
        nama: String, code: String, items: List<StockSource.Item>, cfg: DataAnswerConfig, allBranches: List<String>
    ): String? {
        if (items.any { it.harga <= 0.0 }) return null
        val multi = maxOf(allBranches.size, items.map { it.branch }.distinct().size) > 1
        val distinct = items.map { it.harga }.distinct()
        val harga = if (distinct.size == 1) rupiah(distinct.first())
        else "\n" + items.joinToString("\n") { "- ${label(it, multi)}: ${rupiah(it.harga)}" }
        return fill(cfg.priceText, nama, code, mapOf("harga" to harga))
    }

    /** A description is split into small clauses so only the part that was asked about is sent. */
    internal fun clauses(body: String): List<String> =
        body.split(Regex("(?<=[.!?;])\\s+|,\\s+")).map { it.trim().trimEnd('.', ';') }.filter { it.isNotEmpty() }

    private fun sameWord(question: String, clause: String): Boolean =
        question == clause || (question.length >= 5 && clause.length >= 5 && (clause.startsWith(question) || question.startsWith(clause)))

    /**
     * Null = the description cannot fully answer the question -> let the AI handle it. Every generic topic and
     * every specific word that was asked must find at least one matching clause; no half answers.
     */
    private fun spec(nama: String, code: String, body: String, detected: Detected, cfg: DataAnswerConfig): String? {
        if ("umum" in detected.genericTopics) return fill(cfg.specText, nama, code, mapOf("spesifikasi" to body.trim()))
        val all = clauses(body)
        val chosen = mutableSetOf<String>()
        for (topic in detected.genericTopics) {
            val keys = CLAUSE_WORDS[topic].orEmpty()
            val hit = all.filter { c -> tokens(c).any { it in keys } }
            if (hit.isEmpty()) return null
            chosen += hit
        }
        for (word in detected.specificWords) {
            val syn = SPECIFIC_SYN[word] ?: setOf(word)
            val hit = all.filter { c -> tokens(c).any { t -> t in syn || sameWord(word, t) } }
            if (hit.isEmpty()) return null
            chosen += hit
        }
        if (detected.genericTopics.isEmpty() && detected.specificWords.isEmpty()) {
            // No keyword known: relevance by the question's own meaningful words.
            for (word in detected.contentWords) {
                val hit = all.filter { c -> tokens(c).any { sameWord(word, it) } }
                if (hit.isEmpty()) return null
                chosen += hit
            }
            if (chosen.isEmpty()) return null
        }
        val text = all.filter { it in chosen }.joinToString(", ").replaceFirstChar { it.uppercase() } + "."
        return fill(cfg.specText, nama, code, mapOf("spesifikasi" to text))
    }
}
