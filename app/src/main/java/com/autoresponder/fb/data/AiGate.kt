package com.autoresponder.fb.data

import java.util.Locale

/**
 * "Pra-saring AI": decides BEFORE spending tokens whether the AI could possibly answer this message.
 *
 * The AI only knows three things: the product matched by a code (stock + info), and the shop form
 * (address, hours, shipping, payment, general info). If a message carries no product code and does not
 * touch a form topic that is actually filled in, the AI would just reply with the fallback template
 * (~700 tokens for nothing) — so we send the template directly instead.
 */
object AiGate {

    data class Decision(val ask: Boolean, val reason: String)

    /** Question words -> the form field(s) that would let the AI answer. */
    private val TOPICS: List<Pair<Set<String>, (AiKnowledge) -> Boolean>> = listOf(
        setOf("alamat", "lokasi", "maps", "peta", "dimana", "dmn", "cabang", "toko", "store", "datang", "kunjung", "showroom", "gudang")
            to { k -> k.alamat.isNotBlank() },
        setOf("jam", "buka", "tutup", "operasional", "libur", "kapan")
            to { k -> k.jamBuka.isNotBlank() },
        setOf("ongkir", "ongkos", "kirim", "pengiriman", "ekspedisi", "resi", "cargo", "kargo", "antar", "jne", "jnt")
            to { k -> k.pengirimanOngkir.isNotBlank() },
        setOf("bayar", "pembayaran", "transfer", "cod", "cicil", "cicilan", "kredit", "dp", "rekening", "tunai", "qris")
            to { k -> k.pembayaran.isNotBlank() },
        setOf("harga", "promo", "diskon", "nego", "tawar", "garansi", "retur", "tukar", "bonus", "grosir", "reseller", "dropship")
            to { k -> k.infoProduk.isNotBlank() || k.aturanTambahan.isNotBlank() }
    )

    private fun words(message: String): Set<String> =
        message.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim().split(' ')
            .filter { it.isNotEmpty() }
            .map { if (it.length > 5 && it.endsWith("nya")) it.removeSuffix("nya") else it }
            .toSet()

    /**
     * Pure decision. [hasProductMatch] = a product code in the title/message was found in the stock data.
     */
    fun decide(config: AiConfig, message: String, hasProductMatch: Boolean): Decision {
        if (hasProductMatch) return Decision(true, "kode produk dikenali, data produk tersedia untuk AI")
        val w = words(message)
        val hit = TOPICS.firstOrNull { (keys, filled) -> w.any { it in keys } && filled(config.knowledge) }
        if (hit != null) return Decision(true, "pertanyaan menyentuh isi form toko yang terisi")
        return Decision(
            false,
            "tidak ada kode produk di judul/pesan dan pertanyaan tidak menyentuh isi form toko yang terisi " +
                "(alamat, jam buka, ongkir, pembayaran, info umum) — AI tidak punya bahan jawaban"
        )
    }

    /** Blocking (cached stock lookup). */
    fun decide(config: AiConfig, title: String?, message: String): Decision {
        val product = StockSource.matchItems(config, title, message)?.items?.isNotEmpty() == true
        return decide(config, message, product)
    }
}
