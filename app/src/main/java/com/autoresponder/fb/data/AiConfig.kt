package com.autoresponder.fb.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val DEFAULT_AI_FALLBACK =
    "Halo kak, untuk info itu nanti dibantu cek admin via WA ya kak, silakan konfirmasi via WA."

@Serializable
data class AiKey(val label: String, val key: String)

/** Free-text facts the AI is allowed to answer from — each field is optional. */
@Serializable
data class AiKnowledge(
    val namaToko: String = "",
    val alamat: String = "",
    val jamBuka: String = "",
    val pengirimanOngkir: String = "",
    val pembayaran: String = "",
    val infoProduk: String = "",
    val gayaBahasa: String = "Ramah, santai, sopan. Panggil pelanggan 'kak'. Singkat, 1-3 kalimat.",
    val aturanTambahan: String = ""
)

/**
 * Settings of the "answer from data, no AI" engine (see DataAnswerEngine). Templates use the placeholders
 * {nama} {kode} {harga} {daftar} {spesifikasi}. [dataFirst] true = tried before rules and AI; false = used
 * wherever the AI would otherwise be asked (so rules still go first in "rules first" mode).
 */
@Serializable
data class DataAnswerConfig(
    val enabled: Boolean = false,
    val dataFirst: Boolean = true,
    val readyText: String = "Halo kak, {nama} READY ya 😊 Silakan dilanjutkan ordernya.",
    val emptyText: String = "Mohon maaf kak, {nama} saat ini KOSONG. Boleh kami kabari kalau sudah tersedia lagi ya kak.",
    val mixedText: String = "Halo kak, ketersediaan {nama}:\n{daftar}",
    val priceText: String = "Harga {nama}: {harga}.",
    val specText: String = "Info {nama}:\n{spesifikasi}",
    // One line per store in the "different per store" answer. {label} = variant + store, {toko}, {varian}.
    val lineReadyText: String = "- {label}: ready",
    val lineEmptyText: String = "- {label}: kosong",
    // A store whose file does not list the product at all (the product is simply not sold there).
    val lineMissingText: String = "- {toko}: kosong",
    // Words that mean "this part cannot be answered here" (e.g. bundles): the rest is answered and this line added.
    val handoffWords: String = "paket, paketan, bundling, bundle, combo, custom",
    val handoffText: String = "Untuk {topik}, silakan konfirmasi via WA ya kak 🙏",
    // Catalogue search ("apakah ada kursi jaring?"): intro + one line per product.
    val searchText: String = "Untuk {pencarian}, pilihan yang kami punya kak:\n{daftar}\nDetail tiap produk bisa ditanyakan dengan kode produknya ya 😊",
    val searchLineText: String = "- {kode} {nama}: {harga} ({status})"
)

@Serializable
data class AiConfig(
    val enabled: Boolean = false,
    // Platform enum names the AI may answer on; Facebook only by default (the case being fixed).
    val platforms: List<String> = listOf("FACEBOOK"),
    val keys: List<AiKey> = emptyList(),
    val model: String = "gemini-flash-lite-latest",
    val knowledge: AiKnowledge = AiKnowledge(),
    val fallbackText: String = DEFAULT_AI_FALLBACK,
    // One URL per line: raw JSON files uploaded by the cashier app (see stock file contract).
    val stockUrls: String = "",
    // Only needed when the stock files are encrypted (prefix "ACF1.").
    val stockPassphrase: String = "",
    // Optional text file with "[KODE]" sections of long product info (same passphrase as stock).
    val infoUrl: String = "",
    // false = rules answer first and AI only fills the gaps; true = AI gets the first try (it can check
    // stock) and rules take over when the AI does not know or fails.
    val aiFirst: Boolean = false,
    // Answers straight from stock/info data without calling the AI. Off by default; independent of [enabled].
    val data: DataAnswerConfig = DataAnswerConfig(),
    // "Template cadangan": when nothing else answered (AI off / no key / rate-limited / failed / "don't know"),
    // send [fallbackText] instead of staying silent. Independent of [enabled]: both can be on together.
    val templateEnabled: Boolean = true,
    // "Pra-saring AI" (saves tokens): ask the AI only when it has something to work with (a recognised product
    // code, or a question about a filled-in form topic); otherwise go straight to the template.
    val aiGate: Boolean = true,
    // Platforms where the NON-AI replies (answer from data, template) may answer. null = same as [platforms]
    // (what older saved configs did), so nothing changes for existing users until this is set.
    val plainPlatforms: List<String>? = null
) {
    /** Platforms the data engine and the template may answer on. */
    fun plainPlatformList(): List<String> = plainPlatforms ?: platforms
}

/**
 * Applies only the "Balasan Tanpa AI" part of [o] (stock/info sources, answer-from-data, template, and the
 * platforms for those) and keeps everything AI-related (keys, model, form, order) of this config.
 */
fun AiConfig.withPlainRepliesFrom(o: AiConfig): AiConfig = copy(
    stockUrls = o.stockUrls, stockPassphrase = o.stockPassphrase, infoUrl = o.infoUrl,
    data = o.data, templateEnabled = o.templateEnabled, fallbackText = o.fallbackText,
    plainPlatforms = o.plainPlatforms ?: o.platforms
)

private val aiJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun AiConfig.toJson(): String = aiJson.encodeToString(this)

fun parseAiConfig(text: String): AiConfig? = runCatching { aiJson.decodeFromString<AiConfig>(text) }.getOrNull()

var SettingsPrefs.aiConfig: AiConfig
    get() = parseAiConfig(aiConfigJson) ?: AiConfig()
    set(value) {
        aiConfigJson = value.toJson()
    }
