package com.dox.ntemodmanager.data.remote

import android.content.Context
import com.dox.ntemodmanager.templateApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** 云端目录拉取、本地缓存与已下载版本记录。 */
object CloudMods {
    const val REPO = "dox9999/NTE-mods"
    const val TAG = "mods"

    private const val PREFS_NAME = "mod_cloud"
    private const val KEY_CATALOG_JSON = "catalog_json"
    private const val KEY_SHA_PREFIX = "installed_sha_"

    /** 依次尝试，任意一个成功即可；兼顾直连、API、CDN 与加速镜像。 */
    private val catalogSources = listOf(
        "https://raw.githubusercontent.com/$REPO/main/mods.json",
        "https://api.github.com/repos/$REPO/contents/mods.json",
        "https://fastly.jsdelivr.net/gh/$REPO@main/mods.json",
        "https://cdn.jsdelivr.net/gh/$REPO@main/mods.json",
        "https://gh-proxy.com/https://raw.githubusercontent.com/$REPO/main/mods.json",
    )

    private val prefs by lazy {
        templateApp.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val client by lazy {
        templateApp.okhttpClient.newBuilder()
            .cache(null)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    /** 上次成功拉取缓存的目录（离线或网络差时先展示，避免白屏）。 */
    fun cachedCatalog(): List<CloudMod> {
        val raw = prefs.getString(KEY_CATALOG_JSON, null) ?: return emptyList()
        return runCatching { parseCloudCatalog(raw, REPO, TAG).orEmpty() }.getOrDefault(emptyList())
    }

    /** 联网拉取最新目录并写入缓存；所有来源都失败时返回 null。 */
    suspend fun refreshCatalog(): List<CloudMod>? = withContext(Dispatchers.IO) {
        for (url in catalogSources) {
            val list = runCatching { fetchCatalog(url) }.getOrNull() ?: continue
            prefs.edit().putString(KEY_CATALOG_JSON, list.second).apply()
            return@withContext list.first
        }
        null
    }

    private fun fetchCatalog(url: String): Pair<List<CloudMod>, String>? {
        val accept = if (url.startsWith("https://api.github.com/")) {
            "application/vnd.github.raw"
        } else {
            "application/json"
        }
        val request = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", accept)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val text = response.body.string()
            if (text.length > 2 * 1024 * 1024) return null
            val list = parseCloudCatalog(text, REPO, TAG) ?: return null
            return list to text
        }
    }

    fun canonicalUrlOf(item: CloudMod): String = CloudDownload.canonicalZipUrl(REPO, TAG, item.file)

    internal fun specOf(item: CloudMod) = CloudDownload.Spec(
        id = item.id,
        file = item.file,
        size = item.size,
        sha256 = item.sha256,
        url = item.url,
    )

    fun downloadedSha(id: String): String? =
        prefs.getString(KEY_SHA_PREFIX + id, null)?.takeIf { it.isNotBlank() }

    /** 用来判断「已下载 / 有更新」的版本标识：优先用 sha256，没填 sha256 时退化为大小。 */
    fun versionKey(item: CloudMod): String = item.sha256.ifBlank { "size:${item.size}" }

    fun markDownloaded(item: CloudMod) {
        prefs.edit().putString(KEY_SHA_PREFIX + item.id, versionKey(item)).apply()
    }

    /** 查询所有条目的已下载哈希快照，供界面一次性映射。 */
    fun downloadedShaMap(items: List<CloudMod>): Map<String, String> =
        items.mapNotNull { item -> downloadedSha(item.id)?.let { item.id to it } }.toMap()
}
