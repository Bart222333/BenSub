package com.subpulse.android

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val version: String,
    val notes: String,
    val apkDownloadUrl: String?,
    val htmlUrl: String
)

object UpdateChecker {
    private const val TAG = "BenSubUpdate"
    private const val MANIFEST_URL = "https://raw.githubusercontent.com/Bart222333/app-updates/main/versions.json"
    private const val PUBLIC_UPDATES_REPO = "Bart222333/app-updates"
    private val FALLBACK_REPOS = listOf("Bart222333/BenSub", "Bart222333/SubPulse")

    fun currentVersionName(context: Context): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "1.7.0"
        } catch (_: Exception) {
            "1.7.0"
        }
    }

    private fun parseSemverParts(raw: String): List<Int> {
        val core = raw.trim().removePrefix("v").removePrefix("V").substringBefore("-")
        if (core.isBlank()) return emptyList()
        val parts = core.split(".")
        val nums = ArrayList<Int>(parts.size)
        for (p in parts) {
            val n = p.toIntOrNull() ?: return emptyList()
            nums.add(n)
        }
        return nums
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = parseSemverParts(remote)
        val lParts = parseSemverParts(local)
        if (rParts.isEmpty()) return false
        val count = maxOf(rParts.size, lParts.size)
        for (i in 0 until count) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    /**
     * 解析公开免鉴权清单 versions.json，优先读取 apps["BenSub"]，兼容回退 apps["SubPulse"]
     */
    fun parseManifest(jsonText: String): ReleaseInfo {
        val root = JSONObject(jsonText)
        val apps = root.optJSONObject("apps")
            ?: throw IllegalStateException("更新清单缺少 apps 字段")
        val entry = apps.optJSONObject("BenSub") ?: apps.optJSONObject("SubPulse")
            ?: throw IllegalStateException("更新清单中未找到 BenSub 条目")

        val rawVersion = entry.optString("version", "").trim()
        val version = rawVersion.removePrefix("v").removePrefix("V")
        if (parseSemverParts(version).isEmpty()) {
            throw IllegalStateException("更新清单版本号无效")
        }

        val rawNotes = entry.optString("notes", "").trim()
        val notes = rawNotes.ifBlank {
            "发现新版本 v$version，点击下方按钮即可下载更新。"
        }
        val directApkUrl = entry.optString("apk_url", "").trim()
        val genericDownloadUrl = entry.optString("download_url", "").trim()
        val defaultApkUrl = "https://github.com/$PUBLIC_UPDATES_REPO/releases/download/BenSub-v$version/BenSub.apk"
        val defaultPageUrl = "https://github.com/$PUBLIC_UPDATES_REPO/releases"

        val resolvedApkUrl = when {
            directApkUrl.isNotEmpty() -> directApkUrl
            genericDownloadUrl.endsWith(".apk", ignoreCase = true) -> genericDownloadUrl
            genericDownloadUrl.isEmpty() -> defaultApkUrl
            else -> defaultApkUrl
        }
        val resolvedHtmlUrl = genericDownloadUrl.ifEmpty { defaultPageUrl }

        return ReleaseInfo(
            version = version,
            notes = notes,
            apkDownloadUrl = resolvedApkUrl,
            htmlUrl = resolvedHtmlUrl
        )
    }

    suspend fun fetchLatestRelease(): Result<ReleaseInfo> = withContext(Dispatchers.IO) {
        // 1. 优先请求公开免鉴权清单 app-updates/versions.json
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(MANIFEST_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                useCaches = false
                connectTimeout = 12_000
                readTimeout = 12_000
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "Mozilla/5.0 BenSub-Android")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return@withContext Result.success(parseManifest(body))
            } else {
                Log.w(TAG, "versions.json 返回 HTTP $code，回退 GitHub Releases 检查")
            }
        } catch (e: Exception) {
            Log.w(TAG, "读取 versions.json 失败 (${e.message})，回退 GitHub Releases 检查")
        } finally {
            conn?.disconnect()
        }

        // 2. 回退 GitHub Releases（兼容 BenSub / SubPulse 新旧仓库与资产名）
        var lastError: Throwable? = null
        for (repo in FALLBACK_REPOS) {
            val fallback = fetchFromGitHubRelease(repo)
            if (fallback.isSuccess) return@withContext fallback
            lastError = fallback.exceptionOrNull()
        }
        Result.failure(lastError ?: IllegalStateException("检查更新失败，请检查网络连接"))
    }

    private fun fetchFromGitHubRelease(repo: String): Result<ReleaseInfo> {
        var apiConn: HttpURLConnection? = null
        try {
            apiConn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Mozilla/5.0 BenSub-Android")
            }
            if (apiConn.responseCode in 200..299) {
                val body = apiConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val obj = JSONObject(body)
                val rawTag = obj.optString("tag_name", "").trim()
                val version = rawTag.removePrefix("v").removePrefix("V")
                if (parseSemverParts(version).isNotEmpty()) {
                    val notes = obj.optString("body", "").trim().ifBlank {
                        "发现新版本 $rawTag，点击下方按钮即可应用内下载并覆盖安装。"
                    }
                    val htmlUrl = obj.optString("html_url", "https://github.com/$repo/releases/tag/$rawTag")
                    val assets = obj.optJSONArray("assets")
                    var apkUrl: String? = null
                    if (assets != null) {
                        val preferredNames = listOf("BenSub.apk", "SubPulse.apk")
                        for (targetName in preferredNames) {
                            for (i in 0 until assets.length()) {
                                val item = assets.optJSONObject(i) ?: continue
                                if (item.optString("name").equals(targetName, ignoreCase = true)) {
                                    apkUrl = item.optString("browser_download_url").takeIf { it.isNotBlank() }
                                    if (apkUrl != null) break
                                }
                            }
                            if (apkUrl != null) break
                        }
                    }
                    return Result.success(
                        ReleaseInfo(
                            version = version,
                            notes = notes,
                            apkDownloadUrl = apkUrl ?: "https://github.com/$repo/releases/download/$rawTag/BenSub.apk",
                            htmlUrl = htmlUrl
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "GitHub API 检查 $repo 失败: ${e.message}")
        } finally {
            apiConn?.disconnect()
        }

        return try {
            var currentUrl = "https://github.com/$repo/releases/latest"
            var resolvedTagUrl: String? = null
            var lastCode = 0

            for (hop in 0 until 5) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    instanceFollowRedirects = false
                    connectTimeout = 12_000
                    readTimeout = 12_000
                    setRequestProperty("User-Agent", "Mozilla/5.0 BenSub-Android")
                }
                try {
                    lastCode = conn.responseCode
                    val location = conn.getHeaderField("Location") ?: ""
                    if (lastCode in 300..399 && location.isNotBlank()) {
                        val nextUrl = URL(URL(currentUrl), location).toString()
                        if (nextUrl.contains("/releases/tag/")) {
                            resolvedTagUrl = nextUrl
                            break
                        }
                        currentUrl = nextUrl
                    } else {
                        break
                    }
                } finally {
                    conn.disconnect()
                }
            }

            val tagUrl = resolvedTagUrl
                ?: return Result.failure(IllegalStateException("暂无已发布的版本（HTTP $lastCode）"))

            val rawTag = tagUrl.substringAfter("/releases/tag/").substringBefore("?").trim()
            val version = rawTag.removePrefix("v").removePrefix("V")
            val assetName = if (repo.endsWith("SubPulse", ignoreCase = true)) "SubPulse.apk" else "BenSub.apk"
            val apkUrl = "https://github.com/$repo/releases/download/$rawTag/$assetName"
            val htmlUrl = "https://github.com/$repo/releases/tag/$rawTag"

            Result.success(
                ReleaseInfo(
                    version = version,
                    notes = "发现新版本 $rawTag，点击下方按钮即可应用内下载并覆盖安装。",
                    apkDownloadUrl = apkUrl,
                    htmlUrl = htmlUrl
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalStateException("网络异常：${e.message ?: "无法连接更新服务"}"))
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, "BenSub-update.apk")
            if (target.exists()) target.delete()

            conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "BenSub-Android")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("下载失败（HTTP $code）"))
            }
            val contentType = conn.contentType.orEmpty().lowercase()
            if (contentType.contains("text/html")) {
                return@withContext Result.failure(IllegalStateException("当前地址为网页发布页，请使用浏览器下载安装包"))
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastPct = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                withContext(Dispatchers.Main) { onProgress(pct) }
                            }
                        }
                    }
                }
            }
            Result.success(target)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("下载失败：${e.message ?: "网络中断"}"))
        } finally {
            conn?.disconnect()
        }
    }

    fun installApk(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
