package com.mingyan1.ntemodmanager.data.remote

import android.content.Context
import com.mingyan1.ntemodmanager.templateApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 从仓库根目录的 config.json 读取可以云端修改的配置。
 *
 * 先用本地缓存（没有就用内置默认值），进入关于页时再后台刷新。
 * 改群号只需要在 GitHub 网页上编辑 config.json，不用发版。
 */
object RemoteConfig {

    private const val PREFS_NAME = "remote_config"
    private const val KEY_QQ_GROUP = "qq_group"

    /** 仓库里读不到配置时用这个。 */
    const val DEFAULT_QQ_GROUP = "853789595"

    private const val REPO = "mingyan1/NTE-mod-Androidmanager"

    /** 依次尝试，任意一个成功即可；githubusercontent 在国内可能连不上。 */
    private val SOURCES = listOf(
        "https://raw.githubusercontent.com/$REPO/main/config.json",
        "https://api.github.com/repos/$REPO/contents/config.json",
        "https://cdn.jsdelivr.net/gh/$REPO@main/config.json",
    )

    private val groupPattern = Regex("^\\d{5,12}$")

    private val prefs by lazy {
        templateApp.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val client by lazy {
        templateApp.okhttpClient.newBuilder()
            .cache(null)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    /** 当前可用的群号：本地缓存的云端值，没有就用内置默认值。 */
    fun cachedQqGroup(): String =
        prefs.getString(KEY_QQ_GROUP, null)?.takeIf(::isValidGroup) ?: DEFAULT_QQ_GROUP

    /**
     * 联网拉取最新配置并写入缓存。
     * 返回新的群号；全部来源都失败时返回 null，调用方继续用本地值。
     */
    suspend fun refreshQqGroup(): String? = withContext(Dispatchers.IO) {
        for (url in SOURCES) {
            val group = runCatching { fetchQqGroup(url) }.getOrNull() ?: continue
            if (group != prefs.getString(KEY_QQ_GROUP, null)) {
                prefs.edit().putString(KEY_QQ_GROUP, group).apply()
            }
            return@withContext group
        }
        null
    }

    private fun fetchQqGroup(url: String): String? {
        // GitHub 的 contents 接口要 raw 媒体类型才直接返回文件内容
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
            val group = JSONObject(response.body.string()).optString("qq_group").trim()
            return group.takeIf(::isValidGroup)
        }
    }

    private fun isValidGroup(group: String): Boolean = groupPattern.matches(group)
}
