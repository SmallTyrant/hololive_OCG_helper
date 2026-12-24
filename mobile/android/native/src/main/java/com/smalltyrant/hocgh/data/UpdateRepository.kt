package com.smalltyrant.hocgh.data

import android.database.sqlite.SQLiteDatabase
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.time.Duration
import android.system.Os
import kotlin.concurrent.withLock
import java.security.MessageDigest

private const val GITHUB_REPO = "SmallTyrant/hololive_OCG_helper"
private const val DB_RELEASE_TAG = "DB"
private const val DB_RELEASE_API = "https://api.github.com/repos/$GITHUB_REPO/releases/tags/$DB_RELEASE_TAG"
private const val DB_DIRECT_URL = "https://github.com/$GITHUB_REPO/releases/download/$DB_RELEASE_TAG/hololive_ocg.sqlite"
private const val APP_RELEASE_TAG = "install_file1"
private const val APP_APK_ASSET_NAME = "app-release.apk"
private const val APP_APK_DIRECT_URL = "https://github.com/$GITHUB_REPO/releases/download/$APP_RELEASE_TAG/$APP_APK_ASSET_NAME"
private const val APP_VERSION_JSON_URL = "https://github.com/$GITHUB_REPO/releases/download/$APP_RELEASE_TAG/version.json"
private const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
private val ANDROID_TAG_REGEX = Regex("^android-v(\\d+\\.\\d+\\.\\d+)-build(\\d+)$")
private val DB_EXTENSIONS = listOf(".sqlite", ".sqlite3", ".db")

data class ReleaseDbInfo(
    val tag: String,
    val assetName: String,
    val assetUrl: String,
    val assetUpdatedAt: String,
    val assetDigest: String,
    val publishedAt: String,
    val createdAt: String,
) {
    val effectiveDateSource: String
        get() = assetUpdatedAt.ifBlank {
            publishedAt.ifBlank { createdAt }
        }

    val updateMarker: String?
        get() = assetDigest.ifBlank { assetUpdatedAt }.ifBlank { null }
}

data class ReleaseApkInfo(
    val tag: String,
    val assetName: String,
    val assetUrl: String,
    val assetUpdatedAt: String,
    val versionName: String,
    val versionCode: Long,
    val apkSha256: String = "",
)

class UpdateRepository {
    private val http = OkHttpClient.Builder()
        .callTimeout(Duration.ofSeconds(120))
        .build()

    fun getLatestReleaseDbInfo(): ReleaseDbInfo {
        val payload = fetchLatestReleasePayload()
        return releaseDbInfoFromPayload(payload)
    }

    fun fetchRemoteDbDate(): String? {
        return runCatching {
            val info = getLatestReleaseDbInfo()
            formatIsoDateOrNull(info.effectiveDateSource)
        }.getOrNull()
    }

    fun fetchLatestApkInfo(): ReleaseApkInfo {
        val versionJsonResult = runCatching { fetchVersionJsonApkInfo() }
        val latestReleaseResult = runCatching { fetchLatestGitHubReleaseApkInfo() }
        val candidates = listOfNotNull(versionJsonResult.getOrNull(), latestReleaseResult.getOrNull())
        if (candidates.isNotEmpty()) {
            return candidates.maxWithOrNull(
                compareBy<ReleaseApkInfo> { it.versionCode }
                    .thenBy { if (it.tag == APP_RELEASE_TAG) 1 else 0 },
            )!!
        }
        val cause = versionJsonResult.exceptionOrNull() ?: latestReleaseResult.exceptionOrNull()
        throw IOException("최신 앱 버전 정보를 확인하지 못했습니다.", cause)
    }

    fun downloadApk(
        apkInfo: ReleaseApkInfo,
        targetApkFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): File {
        val url = apkInfo.assetUrl.trim().ifBlank { APP_APK_DIRECT_URL }
        val parent = targetApkFile.parentFile ?: throw IOException("APK target directory is null")
        parent.mkdirs()
        val tempFile = File.createTempFile("hocg-apk-", ".download", parent)

        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "hOCG_H/1.1")
                .header("Accept", "application/octet-stream")
                .build()

            val digest = MessageDigest.getInstance("SHA-256")
            var downloadedBytes = 0L

            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("APK HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("APK 응답 본문이 비어 있습니다.")
                val totalBytes = body.contentLength()
                onProgress(0L, totalBytes)

                var lastReportedBytes = 0L
                tempFile.outputStream().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloadedBytes += read
                            if (downloadedBytes - lastReportedBytes >= 128 * 1024) {
                                lastReportedBytes = downloadedBytes
                                onProgress(downloadedBytes, totalBytes)
                            }
                        }
                    }
                    output.flush()
                }
                onProgress(downloadedBytes, totalBytes)
            }

            if (downloadedBytes <= 0L || tempFile.length() <= 4L) {
                throw IOException("다운로드된 APK 파일이 비어 있습니다.")
            }

            FileInputStream(tempFile).use { input ->
                val magic = ByteArray(4)
                val read = input.read(magic)
                val isZip = read == 4 &&
                    magic[0] == 0x50.toByte() &&
                    magic[1] == 0x4B.toByte() &&
                    magic[2] == 0x03.toByte() &&
                    magic[3] == 0x04.toByte()
                if (!isZip) {
                    throw IOException("유효한 APK 패키지가 아닙니다.")
                }
            }

            val expectedSha = normalizeHash(apkInfo.apkSha256)
            if (expectedSha.length == 64) {
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    throw IOException("APK 무결성(SHA-256) 검증에 실패했습니다.")
                }
            }

            java.io.RandomAccessFile(tempFile, "rw").use { it.fd.sync() }
            val renamed = runCatching {
                Os.rename(tempFile.absolutePath, targetApkFile.absolutePath)
                !tempFile.exists() && targetApkFile.exists()
            }.getOrDefault(false)
            if (!renamed) {
                tempFile.copyTo(targetApkFile, overwrite = true)
                tempFile.delete()
            }
            return targetApkFile
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    fun downloadLatestDb(targetDbFile: File): ReleaseDbInfo {
        val releaseInfo = runCatching { getLatestReleaseDbInfo() }.getOrElse {
            ReleaseDbInfo(
                tag = DB_RELEASE_TAG,
                assetName = "hololive_ocg.sqlite",
                assetUrl = DB_DIRECT_URL,
                assetUpdatedAt = "",
                assetDigest = "",
                publishedAt = "",
                createdAt = "",
            )
        }

        targetDbFile.parentFile?.mkdirs()
        val tempFile = File.createTempFile("hocg-db-", ".download", targetDbFile.parentFile)

        try {
            val request = Request.Builder()
                .url(releaseInfo.assetUrl)
                .header("User-Agent", "hOCG_H/1.1")
                .header("Accept", "application/octet-stream")
                .build()

            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("DB asset HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("DB asset body is empty")
                tempFile.outputStream().use { output ->
                    body.byteStream().use { input ->
                        input.copyTo(output)
                    }
                }
            }

            validateSqlite(tempFile)
            if (releaseInfo.assetDigest.isNotBlank()) {
                val digest = MessageDigest.getInstance("SHA-256")
                tempFile.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (actual != releaseInfo.assetDigest) throw IOException("DB SHA-256 mismatch")
            }
            writeReleaseMeta(tempFile, releaseInfo)
            replaceFile(tempFile, targetDbFile)
            return releaseInfo
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun fetchLatestReleasePayload(): JSONObject {
        return fetchReleasePayload(DB_RELEASE_API)
    }

    private fun fetchReleasePayload(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "hOCG_H/1.1")
            .header("Accept", "application/vnd.github+json")
            .build()

        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("GitHub API HTTP ${response.code}")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) {
                throw IOException("GitHub API response body is empty")
            }
            return JSONObject(body)
        }
    }

    private fun releaseDbInfoFromPayload(payload: JSONObject): ReleaseDbInfo {
        val tag = payload.optString("tag_name", "latest")
        val publishedAt = payload.optString("published_at", "")
        val createdAt = payload.optString("created_at", "")
        val assets = payload.optJSONArray("assets") ?: JSONArray()

        val picked = pickAsset(assets)
        val assetName = picked.first
        val assetUrl = picked.second

        var updatedAt = ""
        var digest = ""
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val name = item.optString("name", "")
            val url = item.optString("browser_download_url", "")
            if (name == assetName || url == assetUrl) {
                updatedAt = item.optString("updated_at", "")
                digest = normalizeHash(item.optString("digest", ""))
                break
            }
        }

        return ReleaseDbInfo(
            tag = tag,
            assetName = assetName,
            assetUrl = assetUrl,
            assetUpdatedAt = updatedAt,
            assetDigest = digest,
            publishedAt = publishedAt,
            createdAt = createdAt,
        )
    }

    private fun pickAsset(assets: JSONArray): Pair<String, String> {
        for (preferred in listOf("hololive_ocg.sqlite")) {
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                val name = item.optString("name", "")
                val url = item.optString("browser_download_url", "")
                if (name == preferred && url.isNotBlank()) {
                    return name to url
                }
            }
        }

        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val name = item.optString("name", "")
            val url = item.optString("browser_download_url", "")
            if (url.isNotBlank() && DB_EXTENSIONS.any { ext -> name.endsWith(ext) }) {
                return name to url
            }
        }

        throw IOException("no sqlite asset in release")
    }

    private fun fetchVersionJsonApkInfo(): ReleaseApkInfo {
        val request = Request.Builder()
            .url(APP_VERSION_JSON_URL)
            .header("User-Agent", "hOCG_H/1.1")
            .header("Accept", "application/json")
            .build()

        val payload = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Version JSON HTTP ${response.code}")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) {
                throw IOException("Version JSON body is empty")
            }
            JSONObject(body)
        }

        val versionName = payload.optString("versionName", "").ifBlank {
            payload.optString("version", "1.0")
        }
        val fallbackCode = versionCodeFromName(versionName)
        val versionCode = payload.optLong("versionCode", fallbackCode).takeIf { it > 0 } ?: fallbackCode
        val downloadUrl = payload.optString("apkUrl", "").ifBlank {
            payload.optString("downloadUrl", APP_APK_DIRECT_URL)
        }

        return ReleaseApkInfo(
            tag = payload.optString("tag", APP_RELEASE_TAG),
            assetName = APP_APK_ASSET_NAME,
            assetUrl = downloadUrl,
            assetUpdatedAt = payload.optString("updatedAt", ""),
            versionName = versionName,
            versionCode = versionCode,
            apkSha256 = normalizeHash(payload.optString("apkSha256", "")),
        )
    }

    private fun fetchLatestGitHubReleaseApkInfo(): ReleaseApkInfo {
        val payload = fetchReleasePayload(LATEST_RELEASE_API)
        val tag = payload.optString("tag_name", "").trim()
        val assets = payload.optJSONArray("assets") ?: JSONArray()

        var apkName = ""
        var apkUrl = ""
        var apkUpdatedAt = ""
        var apkDigest = ""

        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val name = item.optString("name", "")
            val url = item.optString("browser_download_url", "")
            if (url.isNotBlank() && (name == APP_APK_ASSET_NAME || name.endsWith(".apk", ignoreCase = true))) {
                apkName = name
                apkUrl = url
                apkUpdatedAt = item.optString("updated_at", "")
                apkDigest = normalizeHash(item.optString("digest", ""))
                if (name == APP_APK_ASSET_NAME) break
            }
        }

        if (apkUrl.isBlank()) {
            throw IOException("No APK asset in latest release")
        }

        val tagMatch = ANDROID_TAG_REGEX.matchEntire(tag)
        val versionName = tagMatch?.groupValues?.getOrNull(1).orEmpty().ifBlank {
            tag.removePrefix("android-v").removePrefix("v").substringBefore("-").ifBlank { "1.0" }
        }
        val versionCode = tagMatch?.groupValues?.getOrNull(2)?.toLongOrNull()
            ?: versionCodeFromName(versionName)

        return ReleaseApkInfo(
            tag = tag.ifBlank { APP_RELEASE_TAG },
            assetName = apkName.ifBlank { APP_APK_ASSET_NAME },
            assetUrl = apkUrl,
            assetUpdatedAt = apkUpdatedAt,
            versionName = versionName,
            versionCode = versionCode,
            apkSha256 = apkDigest,
        )
    }

    private fun versionCodeFromName(versionName: String): Long {
        val parts = versionName.split('.')
            .mapNotNull { it.toIntOrNull() }
        if (parts.isEmpty()) {
            return 100
        }
        val major = parts.getOrElse(0) { 1 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        return major * 100L + minor * 10L + patch
    }

    private fun normalizeHash(raw: String?): String {
        val value = raw?.trim()?.lowercase().orEmpty()
        return if (value.startsWith("sha256:")) value.removePrefix("sha256:").trim() else value
    }

    private fun validateSqlite(dbFile: File) {
        if (!dbFile.exists() || !dbFile.isFile || dbFile.length() <= 0L) {
            throw IOException("downloaded DB file is missing or empty")
        }

        FileInputStream(dbFile).use { input ->
            val header = ByteArray(16)
            val read = input.read(header)
            if (read != 16 || !header.contentEquals("SQLite format 3\u0000".toByteArray())) {
                throw IOException("downloaded file is not a valid SQLite database")
            }
        }

        SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        ).useDb { db ->
            validateAppSchema(db)
            db.rawQuery("PRAGMA quick_check", null).useCursor { cursor ->
                if (!cursor.moveToFirst() || cursor.getString(0) != "ok") throw IOException("DB integrity check failed")
            }
            val hasPrints = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='prints'",
                null,
            ).useCursor { cursor -> cursor.moveToFirst() }
            if (!hasPrints) {
                throw IOException("downloaded DB is missing prints table")
            }
        }
    }

    private fun writeReleaseMeta(dbFile: File, info: ReleaseDbInfo) {
        runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE,
            ).useDb { db ->
                db.execSQL("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")

                val values = mapOf(
                    "release_tag" to info.tag,
                    "release_asset_name" to info.assetName,
                    "release_asset_updated_at" to info.assetUpdatedAt,
                    "release_asset_digest" to info.assetDigest,
                    "release_published_at" to info.publishedAt,
                    "release_created_at" to info.createdAt,
                )

                db.beginTransaction()
                try {
                    for ((key, value) in values) {
                        if (value.isBlank()) {
                            continue
                        }
                        db.execSQL(
                            """
                            INSERT INTO meta(key, value)
                            VALUES(?, ?)
                            ON CONFLICT(key) DO UPDATE SET value = excluded.value
                            """.trimIndent(),
                            arrayOf(key, value),
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }

    internal fun replaceFile(source: File, target: File) = databaseFileLock.withLock {
        if (!source.isFile || source.length() == 0L) throw IOException("Replacement DB is missing or empty")
        val sidecars = listOf("-wal", "-shm", "-journal").map { File(target.path + it) }
        if (target.exists() && sidecars.any { it.exists() }) {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READWRITE).useDb { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).useCursor { cursor ->
                    if (cursor.moveToFirst() && cursor.getInt(0) != 0) throw IOException("DB is busy")
                }
                db.rawQuery("PRAGMA journal_mode=DELETE", null).useCursor { cursor ->
                    if (!cursor.moveToFirst() || cursor.getString(0) != "delete") throw IOException("DB is busy")
                }
            }
        }
        if (sidecars.any { it.exists() }) throw IOException("DB has active journal files")
        java.io.RandomAccessFile(source, "rw").use { it.fd.sync() }
        // Same-directory rename replaces atomically; never delete the working DB first.
        val renamed = runCatching {
            Os.rename(source.absolutePath, target.absolutePath)
            !source.exists() && target.exists()
        }.getOrDefault(false)
        if (!renamed) {
            java.nio.file.Files.move(
                source.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        }
        target.setLastModified(System.currentTimeMillis())
    }
}
