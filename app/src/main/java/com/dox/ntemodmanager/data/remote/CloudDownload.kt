package com.dox.ntemodmanager.data.remote

import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 纯 JVM + OkHttp 的模组下载与完整性校验（不依赖 Android 类，可单独做单元/网络测试）。 */
internal object CloudDownload {

    data class Spec(
        val id: String,
        val file: String,
        val size: Long,
        val sha256: String,
        val url: String,
    )

    /** 实测可用（2026-12）的 GitHub Release 镜像前缀；直连优先，失败后自动切换。 */
    private val mirrorPrefixes = listOf("https://gh-proxy.com/", "https://ghproxy.net/")

    /**
     * 生成候选下载地址：先尝试条目自带 url（通常是 GitHub 直连），
     * 再依次尝试加速镜像；若条目 url 被改坏，最后还会兜底尝试仓库标准地址及其镜像。
     */
    fun zipUrls(itemUrl: String, canonicalUrl: String): List<String> {
        val bases = linkedSetOf<String>()
        itemUrl.trim().takeIf { it.isNotBlank() }?.let { bases.add(it) }
        canonicalUrl.trim().takeIf { it.isNotBlank() }?.let { bases.add(it) }
        val result = linkedSetOf<String>()
        for (base in bases) {
            result.add(base)
            if (base.startsWith("https://github.com/")) {
                for (prefix in mirrorPrefixes) result.add(prefix + base)
            }
        }
        return result.toList()
    }

    fun canonicalZipUrl(repo: String, tag: String, file: String): String {
        val encoded = java.net.URLEncoder.encode(file, "UTF-8").replace("+", "%20")
        return "https://github.com/$repo/releases/download/$tag/$encoded"
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 依次尝试各线路下载到 destDir 下的临时文件，边下边算 SHA-256；
     * 只有大小与 sha256 全部吻合才改名为正式文件返回，全部失败返回 null 且不留下残文件。
     */
    fun downloadZip(
        baseClient: OkHttpClient,
        item: Spec,
        canonicalUrl: String,
        destDir: File,
        onStatus: (String) -> Unit,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File? {
        val urls = zipUrls(item.url, canonicalUrl)
        if (urls.isEmpty()) return null
        if (!destDir.isDirectory && !destDir.mkdirs()) return null

        val client = baseClient.newBuilder()
            .cache(null)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()

        val safeId = item.id.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
            .ifBlank { "mod" }
        val part = File(destDir, "cloud_${safeId}.part")
        val dest = File(destDir, "cloud_${safeId}.zip")

        for ((index, url) in urls.withIndex()) {
            part.delete()
            onStatus(if (index == 0) "正在连接下载源…" else "切换线路 ${index + 1}/${urls.size}…")
            try {
                val request = Request.Builder()
                    .url(url)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("Accept", "*/*")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val body = response.body
                    val expectedTotal = if (item.size > 0) item.size else body.contentLength().coerceAtLeast(0L)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var read = 0L
                    var lastCallbackAt = 0L
                    onProgress(0L, expectedTotal)
                    body.byteStream().use { input ->
                        part.outputStream().buffered().use { output ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                if (item.size > 0 && read + n > item.size) {
                                    throw IllegalStateException("响应大小超出预期")
                                }
                                output.write(buf, 0, n)
                                digest.update(buf, 0, n)
                                read += n
                                val now = System.currentTimeMillis()
                                if (now - lastCallbackAt >= 120L) {
                                    lastCallbackAt = now
                                    onStatus("下载中")
                                    onProgress(read, expectedTotal)
                                }
                            }
                        }
                    }
                    onProgress(read, if (item.size > 0) item.size else read)
                    val sizeOk = item.size <= 0 || read == item.size
                    val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
                    val shaOk = item.sha256.isBlank() || shaHex.equals(item.sha256.trim(), ignoreCase = true)
                    if (!sizeOk || !shaOk || read <= 0L) {
                        part.delete()
                        return@use
                    }
                    dest.delete()
                    if (part.renameTo(dest)) return dest
                    part.delete()
                }
            } catch (_: Exception) {
                part.delete()
            }
        }
        part.delete()
        return null
    }
}
