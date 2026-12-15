package com.autoresponder.fb.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal Gemini REST client with multi-key failover: keys that hit a quota limit (HTTP 429) or
 * are rejected are parked in a persisted cooldown map and skipped until it expires, so the next
 * request transparently uses the next key.
 */
class GeminiClient(private val settings: SettingsPrefs) {

    sealed class Result {
        data class Success(val text: String, val keyLabel: String) : Result()
        data class Failure(val message: String) : Result()
    }

    companion object {
        private const val TOTAL_BUDGET_MILLIS = 40_000L
        // Model ids that answered 404 this process lifetime -> go straight to the "-latest" alias.
        private val deadModels: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Google's moving aliases: always point at a currently-served model of that tier. */
        internal fun latestAliasFor(model: String): String? = when {
            model.endsWith("-latest") -> null
            model.contains("flash-lite") -> "gemini-flash-lite-latest"
            model.contains("flash") -> "gemini-flash-latest"
            model.contains("pro") -> "gemini-pro-latest"
            else -> null
        }

        private fun effectiveModel(model: String): String =
            if (model in deadModels) latestAliasFor(model) ?: model else model

        private val TEXT_MODEL = Regex("^gemini-(\\d+(\\.\\d+)?-)?(flash-lite|flash|pro)(-latest|-preview(-\\d{2}-\\d{4})?|-\\d{3})?$")
        private val EXCLUDED = listOf("image", "tts", "audio", "live", "embedding", "vision", "robotics", "computer", "customtools", "native", "thinking", "exp")

        /**
         * Reduces the raw model list to chat-capable text models, newest/most useful first, each with a
         * plain-language label: "id — Flash-Lite · hemat & cepat".
         */
        internal fun curateIds(raw: List<String>): List<String> {
            val usable = raw.filter { id -> TEXT_MODEL.matches(id) && EXCLUDED.none { id.contains(it) } }
            fun tier(id: String) = when {
                id.contains("flash-lite") -> 0
                id.contains("flash") -> 1
                else -> 2
            }
            fun version(id: String): Double =
                VER.find(id)?.groupValues?.get(1)?.toDoubleOrNull() ?: 99.0 // aliases first
            return usable.sortedWith(compareBy<String>({ tier(it) }, { -version(it) }, { it }))
        }

        private val VER = Regex("gemini-(\\d+(\\.\\d+)?)-")

        internal fun curate(raw: List<String>): List<String> =
            curateIds(raw).map { "$it — ${labelFor(it)}" }

        /** Short human name shown in the picker, e.g. "Flash-Lite 2.5 · hemat limit & cepat". */
        fun friendlyTitle(id: String): String {
            val tier = when {
                id.contains("flash-lite") -> "Flash-Lite"
                id.contains("flash") -> "Flash"
                id.contains("pro") -> "Pro"
                else -> return id
            }
            if (id.endsWith("-latest")) {
                return "$tier · terbaru otomatis" + if (tier == "Flash-Lite") " (disarankan)" else ""
            }
            val desc = when (tier) {
                "Flash-Lite" -> "hemat limit & cepat"
                "Flash" -> "lebih pintar"
                else -> "paling pintar, limit gratis kecil"
            }
            val version = VER.find(id)?.groupValues?.get(1)
            val preview = if (id.contains("preview")) " (pratinjau)" else ""
            return "$tier${version?.let { " $it" } ?: ""}$preview · $desc"
        }

        internal fun labelFor(id: String): String {
            val base = when {
                id.contains("flash-lite") -> "Flash-Lite · hemat limit & cepat"
                id.contains("flash") -> "Flash · lebih pintar"
                else -> "Pro · paling pintar, limit gratis kecil"
            }
            return if (id.endsWith("-latest")) "$base (otomatis versi terbaru)" else base
        }

        /** "gemini-x — label" -> "gemini-x" (also accepts a bare id). */
        fun idOf(display: String): String = display.substringBefore(" — ").trim()
    }

    /** Rotation state shown in the UI: label -> cooldown-until millis (0 = ready). */
    fun cooldownUntil(key: AiKey): Long = loadCooldowns().optLong(key.key, 0L)

    fun generate(config: AiConfig, systemPrompt: String, userMessage: String): Result {
        if (config.keys.isEmpty()) return Result.Failure("Belum ada API key")
        val now = System.currentTimeMillis()
        val ready = config.keys.filter { cooldownUntil(it) <= now }
        if (ready.isEmpty()) return Result.Failure("Semua API key sedang kena limit/istirahat")
        var lastError = "Gagal menghubungi Gemini"
        // Overall budget across keys: while one message waits here the contact's queue is blocked,
        // so later messages from that contact were being dropped on a slow network.
        val deadline = now + TOTAL_BUDGET_MILLIS
        for (key in ready) {
            if (System.currentTimeMillis() > deadline) {
                lastError = "AI terlalu lama merespons, dicoba lagi pada pesan berikutnya"
                break
            }
            var model = effectiveModel(config.model)
            var attempt = callProgressive(key, model, systemPrompt, userMessage)
            // The chosen model id is gone (retired / unavailable to this key): fall back to Google's
            // "-latest" alias once, and remember it so later replies don't pay a failing request first.
            if (attempt is Attempt.Transient && attempt.notFound) {
                val alias = latestAliasFor(model)
                if (alias != null && alias != model) {
                    deadModels.add(model)
                    model = alias
                    attempt = callProgressive(key, model, systemPrompt, userMessage)
                }
            }
            when (val r = attempt) {
                is Attempt.Ok -> return Result.Success(r.text, key.label)
                is Attempt.Limited -> {
                    park(key, r.untilMillis)
                    lastError = "Key ${key.label} kena limit"
                }
                is Attempt.Invalid -> {
                    park(key, System.currentTimeMillis() + 24 * 3_600_000L)
                    lastError = "Key ${key.label} ditolak (${r.reason})"
                }
                is Attempt.Transient -> {
                    lastError = r.reason
                    // A network failure will hit every key the same way — don't stack N x 45s waits.
                    if (r.network) return Result.Failure(lastError)
                }
            }
        }
        return Result.Failure(lastError)
    }

    /** Model ids that support generateContent — used to fill the model picker. */
    fun listModels(apiKey: String): List<String> = runCatching {
        val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
            .openConnection() as HttpURLConnection).apply {
            setRequestProperty("x-goog-api-key", apiKey)
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList<String>()
            val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("models")
                ?: return@runCatching emptyList<String>()
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val methods = m.optJSONArray("supportedGenerationMethods")
                val supports = (0 until (methods?.length() ?: 0)).any { methods!!.getString(it) == "generateContent" }
                val name = m.optString("name").removePrefix("models/")
                if (supports && name.startsWith("gemini") && !name.contains("embedding")) out.add(name)
            }
            out.sorted()
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(emptyList())

    /**
     * Different Gemini generations accept different generationConfig fields, and a rejected field only
     * surfaces as a vague HTTP 400 "invalid argument". Try the richest request first, then strip it down:
     * mode 0 = thinking off (flash models) + temperature + token cap, 1 = temperature + token cap,
     * 2 = bare request (no generationConfig, instructions inlined in the user turn).
     */
    private fun callProgressive(key: AiKey, model: String, systemPrompt: String, userMessage: String): Attempt {
        var attempt = callOnce(key, model, systemPrompt, userMessage, mode = 0)
        var mode = 1
        while (attempt is Attempt.Transient && attempt.retrySimpler && mode <= 2) {
            attempt = callOnce(key, model, systemPrompt, userMessage, mode = mode)
            mode++
        }
        return attempt
    }

    private sealed class Attempt {
        data class Ok(val text: String) : Attempt()
        data class Limited(val untilMillis: Long) : Attempt()
        data class Invalid(val reason: String) : Attempt()
        data class Transient(
            val reason: String,
            val network: Boolean = false,
            val retrySimpler: Boolean = false,
            val notFound: Boolean = false
        ) : Attempt()
    }

    private fun callOnce(key: AiKey, model: String, systemPrompt: String, userMessage: String, mode: Int): Attempt {
        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("x-goog-api-key", key.key)
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            val body = JSONObject().apply {
                // Bare mode (2) also folds the instructions into the user turn, for models/versions that
                // reject a separate systemInstruction field.
                val userText = if (mode >= 2) systemPrompt + "\n\n" + userMessage else userMessage
                if (mode < 2) {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                }
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userText)))
                    )
                )
                if (mode <= 1) {
                    val gen = JSONObject().put("temperature", 0.6).put("maxOutputTokens", 600)
                    // 2.5-family "thinking" tokens eat the output budget and can leave the visible
                    // answer empty; short chat replies don't need it.
                    if (mode == 0 && model.contains("flash")) gen.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    put("generationConfig", gen)
                }
            }
            try {
                conn.outputStream.use { OutputStreamWriter(it, Charsets.UTF_8).use { w -> w.write(body.toString()) } }
                val code = conn.responseCode
                if (code in 200..299) {
                    val resp = JSONObject(conn.inputStream.bufferedReader().readText())
                    val text = resp.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
                        ?.optString("text")?.trim().orEmpty()
                    if (text.isEmpty()) Attempt.Transient("Jawaban AI kosong (kemungkinan diblokir filter)") else Attempt.Ok(text)
                } else {
                    val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
                    val apiMsg = apiMessage(err)
                    when {
                        code == 429 -> {
                            // Per-day exhaustion needs a long rest; per-minute only a short one.
                            val long = err.contains("PerDay", ignoreCase = true)
                            Attempt.Limited(System.currentTimeMillis() + if (long) 6 * 3_600_000L else 2 * 60_000L)
                        }
                        code == 400 && err.contains("API key", ignoreCase = true) -> Attempt.Invalid("key tidak valid")
                        code == 401 || code == 403 -> Attempt.Invalid("akses ditolak${apiMsg?.let { ": $it" } ?: ""}")
                        code == 400 && mode < 2 ->
                            Attempt.Transient("Gemini error 400${apiMsg?.let { ": $it" } ?: ""}", retrySimpler = true)
                        code == 404 -> Attempt.Transient(
                            "Model \"$model\" tidak tersedia untuk key ini${apiMsg?.let { ": $it" } ?: ""}. Pilih model lain.",
                            notFound = true
                        )
                        else -> Attempt.Transient("Gemini error $code${apiMsg?.let { ": $it" } ?: ""}")
                    }
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Attempt.Transient("Jaringan: ${e.message ?: "gagal"}", network = true)
        }
    }

    private fun apiMessage(errBody: String): String? = runCatching {
        JSONObject(errBody).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }?.take(160)
    }.getOrNull()

    private fun loadCooldowns(): JSONObject = runCatching { JSONObject(settings.aiKeyCooldownsJson) }.getOrDefault(JSONObject())

    private fun park(key: AiKey, until: Long) {
        val map = loadCooldowns()
        map.put(key.key, until)
        settings.aiKeyCooldownsJson = map.toString()
    }
}
