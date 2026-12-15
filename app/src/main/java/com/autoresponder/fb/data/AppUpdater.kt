package com.autoresponder.fb.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.autoresponder.fb.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Self-update from a PUBLIC GitHub repo — no token ships in the app. The repo holds a small
 * `version.json` manifest plus the APK as a release asset. Safety does not rely on the manifest
 * alone: the APK URL must stay inside [ALLOWED_APK_PREFIXES], its SHA-256 must match the manifest,
 * and Android itself refuses to install over this app unless it is signed with the same key.
 */
object AppUpdater {

    private const val MANIFEST_URL =
        "https://raw.githubusercontent.com/${BuildConfig.RELEASE_REPO}/main/version.json"
    private val ALLOWED_APK_PREFIXES = listOf(BuildConfig.RELEASE_REPO, BuildConfig.LEGACY_RELEASE_REPO)
        .map { "https://github.com/$it/releases/download/" }
    private const val MAX_APK_BYTES = 80L * 1024 * 1024

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val sha256: String,
        val notes: String
    )

    sealed class CheckResult {
        data class Available(val info: UpdateInfo) : CheckResult()
        object UpToDate : CheckResult()
        data class Failure(val message: String) : CheckResult()
    }

    sealed class DownloadResult {
        data class Ready(val apk: File) : DownloadResult()
        data class Failure(val message: String) : DownloadResult()
    }

    /** Blocking — call from a background dispatcher. */
    fun check(currentVersionCode: Int): CheckResult = runCatching {
        val text = httpGetText(MANIFEST_URL)
        val json = JSONObject(text)
        val info = UpdateInfo(
            versionCode = json.getInt("versionCode"),
            versionName = json.getString("versionName"),
            apkUrl = json.getString("apkUrl"),
            sha256 = json.getString("sha256").lowercase(),
            notes = json.optString("notes", "")
        )
        if (info.versionCode > currentVersionCode) CheckResult.Available(info) else CheckResult.UpToDate
    }.getOrElse { CheckResult.Failure("Gagal cek update: ${it.message ?: "kesalahan jaringan"}") }

    /** Blocking — call from a background dispatcher. */
    fun download(context: Context, info: UpdateInfo, onProgress: (Int) -> Unit = {}): DownloadResult {
        if (ALLOWED_APK_PREFIXES.none { info.apkUrl.startsWith(it) }) {
            return DownloadResult.Failure("Alamat APK tidak diizinkan, update dibatalkan")
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "update-${info.versionCode}.apk")
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            try {
                if (connection.responseCode !in 200..299) {
                    return DownloadResult.Failure("Download gagal (HTTP ${connection.responseCode})")
                }
                val total = connection.contentLengthLong
                if (total > MAX_APK_BYTES) return DownloadResult.Failure("Ukuran file tidak wajar, dibatalkan")
                var downloaded = 0L
                var lastPercent = -1
                connection.inputStream.use { input ->
                    target.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                target.delete()
                                return DownloadResult.Failure("Ukuran file tidak wajar, dibatalkan")
                            }
                            digest.update(buffer, 0, read)
                            out.write(buffer, 0, read)
                            if (total > 0) {
                                val percent = (downloaded * 100 / total).toInt()
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    onProgress(percent)
                                }
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != info.sha256) {
                target.delete()
                return DownloadResult.Failure("Checksum file tidak cocok, update dibatalkan demi keamanan")
            }
            DownloadResult.Ready(target)
        }.getOrElse {
            target.delete()
            DownloadResult.Failure("Download gagal: ${it.message ?: "kesalahan jaringan"}")
        }
    }

    fun installIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun httpGetText(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            // Bypass stale CDN/HTTP caches so a fresh release is seen promptly.
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (connection.responseCode !in 200..299) {
                connection.errorStream?.use { it.readBytes() }
                error("HTTP ${connection.responseCode}")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
