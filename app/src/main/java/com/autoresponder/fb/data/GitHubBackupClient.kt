package com.autoresponder.fb.data

import android.util.Base64
import org.json.JSONObject
import java.io.BufferedReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal client for GitHub's Contents API — used as a bring-your-own-repo backup target so
 * rule data never passes through a server we operate. Each install supplies its own Personal
 * Access Token + private repo (entered in Settings), so there is no shared credential baked
 * into the app and no centrally-held customer data.
 */
object GitHubBackupClient {

    sealed class Result {
        // "content" carries different payloads depending on which call produced it: a short
        // human status message for backup(), or the raw restored file text for restore() —
        // named generically because Result is shared by both, not because it means the same thing.
        data class Success(val content: String) : Result()
        data class Failure(val message: String) : Result()
    }

    /** Uploads [content] to path in repo, creating or overwriting it (GitHub requires the
     * existing file's blob sha to overwrite, so this fetches it first when present). */
    fun backup(token: String, repo: String, path: String, content: String): Result {
        if (token.isBlank() || repo.isBlank()) {
            return Result.Failure("Token atau repo GitHub belum diisi")
        }
        return runCatching {
            val existingSha = fetchSha(token, repo, path)
            val url = URL("https://api.github.com/repos/$repo/contents/$path")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 15_000
            }
            val body = JSONObject().apply {
                put("message", "AutoChat FC backup")
                put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                if (existingSha != null) put("sha", existingSha)
            }
            try {
                connection.outputStream.use { out ->
                    OutputStreamWriter(out, Charsets.UTF_8).use { it.write(body.toString()) }
                }
                val code = connection.responseCode
                if (code in 200..299) {
                    // Drain the success response body too — left unread, it leaks the
                    // connection the same way an unread error stream does (see fetchSha()).
                    connection.inputStream?.use { it.bufferedReader().readText() }
                    Result.Success("Backup berhasil diunggah ke GitHub")
                } else {
                    val errorBody = connection.errorStream?.use { it.bufferedReader().readText() }
                    Result.Failure(describeError(code, errorBody))
                }
            } finally {
                connection.disconnect()
            }
        }.getOrElse { Result.Failure("Backup gagal: ${it.message ?: "kesalahan jaringan"}") }
    }

    /** Returns the decoded file content, or a Failure if it doesn't exist / can't be read. */
    fun restore(token: String, repo: String, path: String): Result {
        // Token is optional here: the backup repo is public, so reading needs no credential.
        if (repo.isBlank()) {
            return Result.Failure("Repo GitHub belum diisi")
        }
        return runCatching {
            val url = URL("https://api.github.com/repos/$repo/contents/$path")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                // Deliberately anonymous: a stale/invalid saved token would turn a public read into a 401.
                setRequestProperty("Accept", "application/vnd.github+json")
                connectTimeout = 15_000
                readTimeout = 15_000
            }
            try {
                val code = connection.responseCode
                if (code in 200..299) {
                    val responseText = connection.inputStream.bufferedReader().use(BufferedReader::readText)
                    val json = JSONObject(responseText)
                    val encoded = json.getString("content").replace("\n", "")
                    val decoded = String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
                    Result.Success(decoded)
                } else {
                    val errorBody = connection.errorStream?.use { it.bufferedReader().readText() }
                    Result.Failure(describeError(code, errorBody))
                }
            } finally {
                connection.disconnect()
            }
        }.getOrElse { Result.Failure("Restore gagal: ${it.message ?: "kesalahan jaringan"}") }
    }

    private fun fetchSha(token: String, repo: String, path: String): String? {
        val url = URL("https://api.github.com/repos/$repo/contents/$path")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        try {
            if (connection.responseCode !in 200..299) {
                // Drain+close the error stream even though we don't use its content here —
                // an unread error stream keeps the underlying connection from being reused/
                // released, leaking one connection per first-time backup (every repo starts
                // with no existing file, so this 404 path runs on every very first backup).
                connection.errorStream?.use { it.bufferedReader().readText() }
                return null
            }
            val responseText = connection.inputStream.bufferedReader().use(BufferedReader::readText)
            return JSONObject(responseText).getString("sha")
        } finally {
            connection.disconnect()
        }
    }

    private fun describeError(code: Int, errorBody: String?): String = when {
        code == 401 -> "Token GitHub tidak valid"
        code == 404 -> "Repo/file tidak ditemukan (cek nama repo & pastikan token punya akses)"
        // GitHub also returns 403 when rate-limited (no token/permission problem at all) —
        // surface its actual message instead of always pointing the user at their token.
        code == 403 && errorBody?.contains("rate limit", ignoreCase = true) == true ->
            "Terlalu banyak request ke GitHub, coba lagi beberapa saat lagi (rate limit)"
        code == 403 -> "Akses ditolak (cek permission token GitHub)"
        else -> "GitHub error $code: ${errorBody?.take(200) ?: "tidak diketahui"}"
    }
}
